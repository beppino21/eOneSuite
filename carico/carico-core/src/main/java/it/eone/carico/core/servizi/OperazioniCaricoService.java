package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.Conduzione;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.MacchinaStati;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.Registro;
import it.eone.carico.core.persistenza.Registro.Origine;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.QuantitaPartita;
import it.eone.carico.core.porte.ConnettoreSap.RigaConsegna;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Casi d'uso del carico (stati 4-7).
 *
 * <p>Due conduzioni, una per volta (dal 9/12, continuita' operativa):</p>
 * <ul>
 *   <li><b>FCS</b>: il magazzino chiama le API (inizio, colli pesati, dati camion, chiusura, spedizione);</li>
 *   <li><b>MANUALE</b>: quando FCS non e' disponibile l'ufficio prende in mano il Viaggio dall'applicazione,
 *       conferma le righe (quantita', partita, peso dichiarato: proposto dalla stima), chiude e spedisce.
 *       Da quel momento le API rifiutano le scritture di FCS su quel Viaggio. Ogni passo va nel registro.</li>
 * </ul>
 *
 * <p>La spedizione crea le consegne (una per BPM) e si ferma li': l'uscita merci, fiscalmente rilevante, la
 * registra il backoffice con le transazioni standard quando consegna i documenti al trasportatore (9/12).
 * L'app la legge da SAP ({@link #allineaConSap}); la registrazione automatica e' un'opzione di configurazione
 * per chi non ha un backoffice. La spedizione e' ripetibile: ogni consegna creata si annota subito sul BPM, quindi
 * un nuovo tentativo riparte dal BPM non finito senza consegne doppie.</p>
 */
public class OperazioniCaricoService {

    /** Utente con cui si registrano le operazioni arrivate dalle API di FCS. */
    public static final String UTENTE_FCS = "FCS";

    private static final String PREFISSO_MANUALE = "MAN-";

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;
    private final Registro registro;
    private final boolean uscitaMerciAutomatica;
    private final AllineamentoSap allineamento;

    public OperazioniCaricoService(ViaggioRepository viaggi, ConnettoreSap sap) {
        this(viaggi, sap, Registro.NESSUNO, false);
    }

    public OperazioniCaricoService(ViaggioRepository viaggi, ConnettoreSap sap, Registro registro) {
        this(viaggi, sap, registro, false);
    }

    /**
     * @param uscitaMerciAutomatica true: la spedizione registra anche l'uscita merci (senza backoffice);
     *                              false (Lamplast): la registra l'ufficio in SAP
     */
    public OperazioniCaricoService(ViaggioRepository viaggi, ConnettoreSap sap, Registro registro,
                                   boolean uscitaMerciAutomatica) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
        this.registro = Objects.requireNonNull(registro);
        this.uscitaMerciAutomatica = uscitaMerciAutomatica;
        this.allineamento = new AllineamentoSap(viaggi, sap);
        this.ordiniTrasporto = new OrdineTrasportoService(viaggi, sap);
    }

    private final OrdineTrasportoService ordiniTrasporto;

    /** Ordine di trasporto (SAP TM) del Viaggio, dopo le consegne (15/12). */
    public OrdineTrasportoService ordiniTrasporto() {
        return ordiniTrasporto;
    }

    public boolean uscitaMerciAutomatica() {
        return uscitaMerciAutomatica;
    }

    // ===================================================================== FCS (API)

    /** Viaggi pronti (4) e gia' in carico (5) condotti da FCS: il terminale puo' riprendere un carico interrotto. */
    public List<Viaggio> viaggiCaricabili(String societa) {
        List<Viaggio> out = new ArrayList<>(viaggi.perStato(societa, StatoCarico.DISPONIBILE));
        out.addAll(viaggi.perStato(societa, StatoCarico.IN_CARICO));
        out.removeIf(v -> v.conduzione() == Conduzione.MANUALE);
        return out;
    }

    public Viaggio dettaglio(String societa, long idViaggio) {
        return carica(societa, idViaggio);
    }

    public Viaggio iniziaCarico(String societa, long idViaggio) {
        Viaggio v = caricaPerFcs(societa, idViaggio);
        allineamento.richiediAllineato(v, "iniziare il carico");
        MacchinaStati.iniziaCarico(v);
        viaggi.salva(v);
        annota(v, null, "CARICO_INIZIATO", null, UTENTE_FCS, Origine.WMS);
        return v;
    }

    /** Registra un collo pesato da FCS (idempotente sull'id collo). */
    public Viaggio registraCollo(String societa, long idViaggio, Collo collo) {
        Viaggio v = caricaPerFcs(societa, idViaggio);
        if (collo.idCollo().startsWith(PREFISSO_MANUALE)) {
            throw new TransizioneNonAmmessa("Gli id collo che iniziano con " + PREFISSO_MANUALE
                    + " sono riservati al carico manuale");
        }
        Collo pesato = new Collo(collo.idCollo(), collo.idBpm(), collo.riga(), collo.partita(), collo.quantita(),
                collo.pesoLordoKg(), collo.caricatoIl(), false);
        aggiungiCollo(v, pesato);
        viaggi.salva(v);
        return v;
    }

    public Viaggio registraDatiCamion(String societa, long idViaggio, DatiCamion dati) {
        Viaggio v = caricaPerFcs(societa, idViaggio);
        if (v.stato() != StatoCarico.IN_CARICO && v.stato() != StatoCarico.DISPONIBILE) {
            throw new TransizioneNonAmmessa("Dati camion modificabili solo prima della chiusura, stato " + v.stato());
        }
        v.impostaDatiCamion(dati);
        viaggi.salva(v);
        return v;
    }

    /** Stato 6: chiusura camion. I pesi effettivi dei colli andranno sulla consegna (stato 7). */
    public Viaggio chiudiCamion(String societa, long idViaggio) {
        Viaggio v = caricaPerFcs(societa, idViaggio);
        richiediCaricoNonOltreOrdine(v);
        MacchinaStati.chiudiCamion(v);
        viaggi.salva(v);
        annota(v, null, "CAMION_CHIUSO", v.colli().size() + " colli", UTENTE_FCS, Origine.WMS);
        return v;
    }

    // ===================================================================== carico manuale (UI)

    /**
     * L'ufficio prende in mano il carico perche' FCS non e' disponibile. Da DISPONIBILE il carico inizia qui;
     * da IN_CARICO (FCS si e' fermato a meta') i colli gia' comunicati da FCS restano e si completano a mano.
     */
    public Viaggio avviaCaricoManuale(String societa, long idViaggio, String utente) {
        Viaggio v = carica(societa, idViaggio);
        StatoCarico da = v.stato();
        if (v.conduzione() == Conduzione.MANUALE) {
            throw new TransizioneNonAmmessa("Il Viaggio " + idViaggio + " e' gia' in carico manuale");
        }
        allineamento.richiediAllineato(v, "avviare il carico manuale");
        if (da == StatoCarico.DISPONIBILE) {
            MacchinaStati.iniziaCarico(v);
        } else if (da != StatoCarico.IN_CARICO) {
            throw new TransizioneNonAmmessa("Carico manuale ammesso solo da DISPONIBILE o IN_CARICO, stato " + da);
        }
        v.impostaConduzione(Conduzione.MANUALE);
        viaggi.salva(v);
        annota(v, null, "CARICO_MANUALE_AVVIATO", "da " + da + (v.colli().isEmpty() ? ""
                : ", " + v.colli().size() + " colli gia' comunicati da FCS"), utente, Origine.UI);
        return v;
    }

    /**
     * Restituisce il Viaggio a FCS (che e' tornato disponibile). Solo se nessuna riga e' stata confermata a mano:
     * un carico misto, mezzo dichiarato e mezzo pesato, non si sa piu' chi l'ha fatto.
     */
    public Viaggio restituisciAFcs(String societa, long idViaggio, String utente) {
        Viaggio v = carica(societa, idViaggio);
        richiediManuale(v, StatoCarico.IN_CARICO, "restituzione a FCS");
        if (v.colli().stream().anyMatch(Collo::pesoDichiarato)) {
            throw new TransizioneNonAmmessa("Ci sono righe confermate a mano: annullarle prima di restituire a FCS");
        }
        v.impostaConduzione(Conduzione.FCS);
        viaggi.salva(v);
        annota(v, null, "RESTITUITO_A_FCS", null, utente, Origine.UI);
        return v;
    }

    /**
     * Righe da confermare nel carico manuale: per ogni riga BPM le partite proposte (dallo stock E) con il peso
     * lordo stimato ripartito sulla quantita'; le righe gia' caricate mostrano i colli registrati.
     */
    public static List<RigaManuale> righeManuali(Viaggio v) {
        List<RigaManuale> out = new ArrayList<>();
        for (Bpm b : v.bpm()) {
            long idBpm = b.id().orElse(-1L);
            for (RigaBpm r : b.righe()) {
                List<Collo> colli = v.colli().stream().filter(k -> k.idBpm() == idBpm && k.riga() == r.riga()).toList();
                Map<String, List<Collo>> perPartita = colli.stream().collect(Collectors.groupingBy(
                        k -> k.partita() == null ? "" : k.partita(), LinkedHashMap::new, Collectors.toList()));
                perPartita.forEach((partita, kk) -> out.add(new RigaManuale(idBpm, b.destinatario(), r.riga(),
                        r.schedulazione(), r.materiale(), r.descrizione(), r.unitaMisura(), partita,
                        somma(kk.stream().map(Collo::quantita).toList()),
                        somma(kk.stream().map(Collo::pesoLordoKg).toList()),
                        true, kk.stream().anyMatch(Collo::pesoDichiarato))));
                // proposte: le partite non ancora caricate (senza partite proposte, una sola riga finche' nulla e' caricato)
                BigDecimal lordoRiga = r.stima().flatMap(s -> s.pesoLordoKg()).orElse(null);
                List<PartitaBpm> partite = r.partite().isEmpty()
                        ? (colli.isEmpty() ? List.of(new PartitaBpm("", r.quantita(), false)) : List.of())
                        : r.partite().stream().filter(x -> !perPartita.containsKey(x.partita())).toList();
                for (PartitaBpm p : partite) {
                    BigDecimal peso = lordoRiga == null || r.quantita().signum() == 0 ? null
                            : lordoRiga.multiply(p.quantita()).divide(r.quantita(), 3, RoundingMode.HALF_UP);
                    out.add(new RigaManuale(idBpm, b.destinatario(), r.riga(), r.schedulazione(), r.materiale(),
                            r.descrizione(), r.unitaMisura(), p.partita(), p.quantita(), peso, false, false));
                }
            }
        }
        return out;
    }

    /**
     * Conferma una riga caricata a mano: quantita', partita e peso lordo dichiarato. Si puo' ripetere per correggere
     * (sostituisce la conferma precedente della stessa riga e partita).
     */
    public Viaggio confermaRigaManuale(String societa, long idViaggio, long idBpm, int riga, String partita,
                                       BigDecimal quantita, BigDecimal pesoLordoKg, String utente) {
        Viaggio v = carica(societa, idViaggio);
        richiediManuale(v, StatoCarico.IN_CARICO, "conferma riga");
        if (quantita == null || quantita.signum() <= 0) {
            throw new TransizioneNonAmmessa("Quantita' caricata mancante o non positiva");
        }
        if (pesoLordoKg == null || pesoLordoKg.signum() <= 0) {
            throw new TransizioneNonAmmessa("Peso lordo dichiarato mancante o non positivo: va sulla consegna");
        }
        RigaBpm r = trovaRiga(v, idBpm, riga);
        String p = partita == null ? "" : partita.trim();
        String id = idColloManuale(idBpm, riga, p);
        if (!p.isEmpty()) {
            verificaStockPartita(v, r, p, quantita, id);
        }
        boolean correzione = v.colli().stream().anyMatch(k -> k.idCollo().equals(id));
        aggiungiCollo(v, new Collo(id, idBpm, riga, p.isEmpty() ? null : p, quantita, pesoLordoKg,
                Instant.now(), true));
        viaggi.salva(v);
        annota(v, idBpm, correzione ? "RIGA_MANUALE_CORRETTA" : "RIGA_MANUALE_CONFERMATA",
                "riga " + riga + " " + r.schedulazione().ordine() + "/" + r.schedulazione().posizione()
                        + (p.isEmpty() ? "" : " partita " + p) + " qta " + quantita.toPlainString() + " "
                        + r.unitaMisura() + ", peso lordo dichiarato " + pesoLordoKg.toPlainString() + " kg",
                utente, Origine.UI);
        return v;
    }

    /** Toglie una conferma manuale (riga non caricata, o confermata per errore). */
    public Viaggio annullaRigaManuale(String societa, long idViaggio, long idBpm, int riga, String partita, String utente) {
        Viaggio v = carica(societa, idViaggio);
        richiediManuale(v, StatoCarico.IN_CARICO, "annullamento conferma");
        String id = idColloManuale(idBpm, riga, partita == null ? "" : partita.trim());
        if (!v.colli().removeIf(k -> k.idCollo().equals(id))) {
            throw new TransizioneNonAmmessa("Nessuna conferma manuale per la riga " + riga
                    + (partita == null || partita.isBlank() ? "" : " partita " + partita));
        }
        viaggi.salva(v);
        annota(v, idBpm, "RIGA_MANUALE_ANNULLATA", "riga " + riga + (partita == null ? "" : " partita " + partita),
                utente, Origine.UI);
        return v;
    }

    /**
     * Riapre un camion chiuso da FCS (17/12): torna "in carico" e FCS puo' correggere o aggiungere colli, oppure
     * l'ufficio lo prende in mano con il carico manuale. Non piu' dopo la creazione di una consegna.
     */
    public Viaggio riapriCamion(String societa, long idViaggio, String utente) {
        Viaggio v = carica(societa, idViaggio);
        if (v.conduzione() == Conduzione.MANUALE) {
            throw new TransizioneNonAmmessa("Il Viaggio " + idViaggio + " e' in carico manuale: si riapre dalla sua pagina");
        }
        MacchinaStati.riapriCamion(v);
        viaggi.salva(v);
        annota(v, null, "CAMION_RIAPERTO", "carico FCS", utente, Origine.UI);
        return v;
    }

    /** Riapre il camion chiuso per correggere una riga; non piu' dopo la creazione di una consegna. */
    public Viaggio riapriCamionManuale(String societa, long idViaggio, String utente) {
        Viaggio v = carica(societa, idViaggio);
        richiediManuale(v, StatoCarico.CHIUSO, "riapertura camion");
        MacchinaStati.riapriCamion(v);
        viaggi.salva(v);
        annota(v, null, "CAMION_RIAPERTO", null, utente, Origine.UI);
        return v;
    }

    /**
     * Non si carica piu' di quanto c'e': la quantita' di una partita, sommata a quella gia' confermata nel Viaggio
     * per la stessa posizione d'ordine e partita, non puo' superare lo stock E (letto adesso da SAP). Altrimenti
     * SAP rifiuterebbe la divisione della consegna (VL/198) dopo averla gia' creata.
     */
    private void verificaStockPartita(Viaggio v, RigaBpm r, String partita, BigDecimal quantita, String idCollo) {
        String ordine = r.schedulazione().ordine();
        String posizione = r.schedulazione().posizione();
        BigDecimal stock = sap.stockSuOrdine(ordine, posizione).stream()
                .filter(s -> partita.equals(s.partita()))
                .map(ConnettoreSap.StockPartita::quantita)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal giaConfermata = BigDecimal.ZERO;
        for (Collo k : v.colli()) {
            if (k.idCollo().equals(idCollo) || !partita.equals(k.partita())) {
                continue;
            }
            RigaBpm altra = trovaRiga(v, k.idBpm(), k.riga());
            if (altra.schedulazione().ordine().equals(ordine) && altra.schedulazione().posizione().equals(posizione)) {
                giaConfermata = giaConfermata.add(k.quantita());
            }
        }
        if (giaConfermata.add(quantita).compareTo(stock) > 0) {
            throw new TransizioneNonAmmessa("Partita " + partita + " sull'ordine " + ordine + "/" + posizione
                    + ": in stock E " + stock.stripTrailingZeros().toPlainString() + " " + r.unitaMisura()
                    + (giaConfermata.signum() > 0 ? ", gia' confermati " + giaConfermata.stripTrailingZeros().toPlainString() : "")
                    + ", non si possono caricare " + quantita.stripTrailingZeros().toPlainString());
        }
    }

    public Viaggio chiudiCamionManuale(String societa, long idViaggio, String utente) {
        Viaggio v = carica(societa, idViaggio);
        richiediManuale(v, StatoCarico.IN_CARICO, "chiusura camion");
        richiediCaricoNonOltreOrdine(v);
        MacchinaStati.chiudiCamion(v);
        viaggi.salva(v);
        long dichiarati = v.colli().stream().filter(Collo::pesoDichiarato).count();
        annota(v, null, "CAMION_CHIUSO", v.colli().size() + " colli, di cui " + dichiarati + " con peso dichiarato",
                utente, Origine.UI);
        return v;
    }

    /**
     * Posizioni del Viaggio caricate oltre quanto resta da consegnare in SAP (23/12), con il testo per l'operatore.
     * La consegna via API non va oltre l'aperto della posizione e lo taglia in silenzio (verificato il 23/12 sul
     * tenant di test): il DDT avrebbe meno merce del camion. Vuoto se tutto torna o se il connettore non sa leggere
     * l'aperto (allora decide SAP alla consegna).
     */
    public List<String> posizioniOltreOrdine(Viaggio v) {
        Map<RiferimentoSchedulazione, BigDecimal> caricato = new LinkedHashMap<>();
        for (Bpm b : v.bpm()) {
            if (b.consegna().isPresent()) continue;   // gia' consegnato: e' storia
            long idBpm = b.id().orElse(-1L);
            for (RigaBpm r : b.righe()) {
                BigDecimal q = somma(v.colli().stream().filter(k -> k.idBpm() == idBpm && k.riga() == r.riga())
                        .map(Collo::quantita).toList());
                if (q.signum() > 0) {
                    caricato.merge(RiferimentoSchedulazione.posizione(r.schedulazione().ordine(),
                            r.schedulazione().posizione()), q, BigDecimal::add);
                }
            }
        }
        if (caricato.isEmpty()) return List.of();
        Map<RiferimentoSchedulazione, BigDecimal> aperte;
        try {
            aperte = sap.quantitaAncoraAperte(caricato.keySet());
        } catch (RuntimeException e) {
            System.getLogger(OperazioniCaricoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Aperto delle posizioni non letto da SAP (" + e.getMessage() + "): controllo del carico non fatto");
            return List.of();
        }
        if (aperte == null) return List.of();
        List<String> out = new ArrayList<>();
        caricato.forEach((rif, q) -> {
            BigDecimal aperta = aperte.get(rif);
            if (aperta != null && q.compareTo(aperta) > 0) {
                out.add(rif + ": caricati " + q.stripTrailingZeros().toPlainString() + ", in ordine restano "
                        + aperta.stripTrailingZeros().toPlainString());
            }
        });
        return out;
    }

    /** La chiusura del camion si ferma se si carica piu' di quanto resta in ordine: prima si corregge l'ordine. */
    private void richiediCaricoNonOltreOrdine(Viaggio v) {
        List<String> oltre = posizioniOltreOrdine(v);
        if (!oltre.isEmpty()) {
            throw new TransizioneNonAmmessa("Camion non chiudibile: caricato piu' di quanto resta in ordine ("
                    + String.join("; ", oltre) + "). Adeguare in SAP la quantita' dell'ordine a quella caricata"
                    + " (o correggere il carico), poi ripetere la chiusura");
        }
    }

    // ===================================================================== spedizione (API e UI)

    /** Esito della spedizione: le consegne del Viaggio e cosa resta da fare (uscite merci non registrate). */
    public record EsitoSpedizione(List<String> consegne, List<String> avvisi) {
    }

    /**
     * Stato 7: una consegna per BPM con partite, magazzino e pesi dei colli. L'uscita merci solo se configurata
     * automatica; un suo errore non annulla la spedizione (le consegne ci sono) ma diventa un avviso.
     * Dalle API (FCS) solo sui Viaggi condotti da FCS; dall'applicazione su entrambi.
     */
    public EsitoSpedizione spedisci(String societa, long idViaggio, String utente, Origine origine) {
        Viaggio v = carica(societa, idViaggio);
        if (origine == Origine.WMS && v.conduzione() == Conduzione.MANUALE) {
            throw new TransizioneNonAmmessa("Il Viaggio " + idViaggio + " e' in carico manuale: lo spedisce l'ufficio");
        }
        if (v.stato() != StatoCarico.CHIUSO) {
            throw new TransizioneNonAmmessa("Spedizione ammessa solo a camion chiuso, stato " + v.stato());
        }
        allineamento.richiediAllineato(v, "creare le consegne");
        // il DDT si stampa dalla consegna: senza vettore uscirebbe senza (14/12)
        String vettore = v.vettore().map(String::trim).filter(s -> !s.isEmpty()).orElse(null);
        if (vettore == null && v.bpm().stream().anyMatch(b -> b.consegna().isEmpty())) {
            throw new TransizioneNonAmmessa("Indicare il vettore del Viaggio prima di creare le consegne: "
                    + "va sulla consegna e sul DDT");
        }
        // 19/12: il fido cambia nel tempo; prima di toccare SAP si controlla, con l'ordine bloccato nel messaggio
        richiediOrdiniLiberi(v.bpm().stream().filter(b -> b.consegna().isEmpty()).toList(), null);
        String targa = v.datiCamion().targa();
        ConnettoreSap.Trasporto trasporto = new ConnettoreSap.Trasporto(vettore,
                targa == null || targa.isBlank() ? null : targa.trim());
        List<String> consegne = new ArrayList<>();
        List<String> differenze = new ArrayList<>();
        for (Bpm b : v.bpm()) {
            long idBpm = b.id().orElseThrow();
            if (b.consegna().isEmpty()) {
                List<RigaConsegna> righe = righeConsegna(v, b);
                if (righe.isEmpty()) {
                    continue;   // BPM non caricato: niente consegna
                }
                String consegna;
                try {
                    consegna = sap.creaConsegna(righe, trasporto);
                } catch (RuntimeException e) {
                    // SAP dice "ordine bloccato" senza dire quale e lo riporta su tutte le righe del BPM: si rilegge
                    // il blocco (puo' essere scattato ora, alla scrittura del vettore sull'ordine) e lo si nomina
                    richiediOrdiniLiberi(List.of(b), e);
                    throw e;
                }
                b.registraConsegna(consegna);
                viaggi.salva(v);
                annota(v, idBpm, "CONSEGNA_CREATA", consegna, utente, origine);
                differenze.addAll(differenzeInConsegna(consegna, righe));
            }
            consegne.add(b.consegna().get());
        }
        MacchinaStati.segnaSpedito(v);
        viaggi.salva(v);
        annota(v, null, "SPEDITO", String.join(", ", consegne), utente, origine);

        List<String> avvisi = new ArrayList<>(differenze);
        if (uscitaMerciAutomatica) {
            for (Bpm b : v.bpm()) {
                if (b.consegna().isEmpty() || b.uscitaMerci()) {
                    continue;
                }
                try {
                    sap.registraUscitaMerci(b.consegna().get());
                    b.registraUscitaMerci();
                    viaggi.salva(v);
                    annota(v, b.id().orElse(null), "USCITA_MERCI", b.consegna().get(), utente, origine);
                } catch (RuntimeException e) {
                    avvisi.add("Uscita merci della consegna " + b.consegna().get() + " non registrata ("
                            + e.getMessage() + "): registrarla in SAP");
                }
            }
        }
        return new EsitoSpedizione(consegne, avvisi);
    }

    /**
     * Ordini delle tappe indicate bloccati in SAP (fido non approvato, blocco di consegna), per ordine (19/12). Vuoto
     * se nessuno o se SAP non risponde: in quel caso decide SAP alla creazione della consegna.
     */
    public Map<String, String> ordiniBloccati(List<Bpm> tappe) {
        java.util.Set<String> ordini = new java.util.TreeSet<>();
        tappe.forEach(b -> b.righe().forEach(r -> ordini.add(r.schedulazione().ordine())));
        if (ordini.isEmpty()) return Map.of();
        try {
            return new java.util.TreeMap<>(sap.blocchiOrdini(ordini));
        } catch (RuntimeException e) {
            System.getLogger(OperazioniCaricoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Blocchi degli ordini non letti da SAP (" + e.getMessage() + ")");
            return Map.of();
        }
    }

    /** Ferma la spedizione se un ordine e' bloccato, nominandolo; con {@code causa} il messaggio di SAP resta in coda. */
    private void richiediOrdiniLiberi(List<Bpm> tappe, RuntimeException causa) {
        Map<String, String> bloccati = ordiniBloccati(tappe);
        if (bloccati.isEmpty()) return;
        List<String> elenco = new ArrayList<>();
        bloccati.forEach((o, m) -> elenco.add(o + " (" + m + ")"));
        throw new TransizioneNonAmmessa("Consegne non create: ordini bloccati in SAP " + String.join(", ", elenco)
                + ". Sbloccare in SAP (fido: decisioni di credito documentate o limite del cliente) e ripetere"
                + (causa == null ? "" : ". Risposta di SAP: " + causa.getMessage()));
    }

    /**
     * Confronto tra quanto chiesto e quanto SAP ha messo nella consegna, per posizione (23/12): una rete di sicurezza
     * nel caso SAP tagli la quantita' (oltre l'aperto, quantita' non confermata). Vuoto se coincide o se il
     * connettore non sa leggere la consegna.
     */
    private List<String> differenzeInConsegna(String consegna, List<RigaConsegna> righe) {
        Map<String, BigDecimal> inConsegna;
        try {
            inConsegna = sap.quantitaInConsegna(consegna);
        } catch (RuntimeException e) {
            System.getLogger(OperazioniCaricoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Quantita' della consegna " + consegna + " non lette (" + e.getMessage() + ")");
            return List.of();
        }
        if (inConsegna == null || inConsegna.isEmpty()) return List.of();
        Map<String, BigDecimal> chiesto = new LinkedHashMap<>();
        for (RigaConsegna r : righe) {
            BigDecimal q = somma(r.partite().stream().map(QuantitaPartita::quantita).toList());
            chiesto.merge(r.riferimento().ordine() + "/" + r.riferimento().posizione(), q, BigDecimal::add);
        }
        List<String> out = new ArrayList<>();
        chiesto.forEach((pos, q) -> {
            BigDecimal c = inConsegna.getOrDefault(pos, BigDecimal.ZERO);
            if (c.compareTo(q) != 0) {
                out.add("Consegna " + consegna + ", posizione " + pos + ": SAP ha messo " + c.stripTrailingZeros()
                        .toPlainString() + " invece dei " + q.stripTrailingZeros().toPlainString()
                        + " caricati: verificare in SAP prima dell'uscita merci");
            }
        });
        return out;
    }

    /**
     * Allinea il Viaggio a SAP, dove il backoffice lavora con le transazioni standard: uscita merci registrata,
     * oppure consegna cancellata (il BPM torna senza consegna e il Viaggio spedito torna a camion chiuso, per
     * correggere e rispedire). Restituisce il Viaggio, salvato solo se e' cambiato qualcosa.
     */
    public Viaggio allineaConSap(String societa, long idViaggio, String utente) {
        Viaggio v = carica(societa, idViaggio);
        boolean cambiato = false;
        for (Bpm b : v.bpm()) {
            if (b.consegna().isEmpty() || b.uscitaMerci()) {
                continue;
            }
            String consegna = b.consegna().get();
            switch (sap.statoConsegna(consegna)) {
                case USCITA_MERCI_REGISTRATA -> {
                    b.registraUscitaMerci();
                    annota(v, b.id().orElse(null), "USCITA_MERCI_IN_SAP", consegna, utente, Origine.UI);
                    cambiato = true;
                }
                case INESISTENTE -> {
                    b.dimenticaConsegna();
                    annota(v, b.id().orElse(null), "CONSEGNA_CANCELLATA_IN_SAP", consegna, utente, Origine.UI);
                    cambiato = true;
                }
                case USCITA_MERCI_DA_REGISTRARE -> { }
            }
        }
        if (v.stato() == StatoCarico.SPEDITO && v.bpm().stream()
                .anyMatch(b -> b.consegna().isEmpty() && !righeConsegna(v, b).isEmpty())) {
            MacchinaStati.annullaSpedizione(v);
            annota(v, null, "SPEDIZIONE_ANNULLATA", "consegne cancellate in SAP: torna a camion chiuso", utente, Origine.UI);
            cambiato = true;
        }
        if (cambiato) {
            viaggi.salva(v);
        }
        return v;
    }

    private static List<RigaConsegna> righeConsegna(Viaggio v, Bpm b) {
        List<RigaConsegna> righe = new ArrayList<>();
        for (RigaBpm r : b.righe()) {
            List<Collo> colliRiga = v.colli().stream()
                    .filter(k -> k.idBpm() == b.id().orElseThrow() && k.riga() == r.riga())
                    .toList();
            Map<String, List<Collo>> perPartita = colliRiga.stream()
                    .collect(Collectors.groupingBy(k -> k.partita() == null ? "" : k.partita(),
                            LinkedHashMap::new, Collectors.toList()));
            List<QuantitaPartita> partite = perPartita.entrySet().stream()
                    .map(e -> new QuantitaPartita(e.getKey(),
                            somma(e.getValue().stream().map(Collo::quantita).toList()),
                            somma(e.getValue().stream().map(Collo::pesoLordoKg).toList())))
                    .toList();
            if (!partite.isEmpty()) {
                righe.add(new RigaConsegna(r.schedulazione(), partite));
            }
        }
        return righe;
    }

    // ===================================================================== supporto

    /** Riga da confermare (o confermata) nel carico manuale. */
    public record RigaManuale(long idBpm, String destinatario, int riga, RiferimentoSchedulazione schedulazione,
                              String materiale, String descrizione, String unitaMisura, String partita,
                              BigDecimal quantita, BigDecimal pesoLordoKg, boolean confermata,
                              boolean pesoDichiarato) {
    }

    private static String idColloManuale(long idBpm, int riga, String partita) {
        return PREFISSO_MANUALE + idBpm + "-" + riga + (partita.isEmpty() ? "" : "-" + partita);
    }

    private static RigaBpm trovaRiga(Viaggio v, long idBpm, int riga) {
        Bpm b = v.bpm().stream().filter(x -> x.id().orElse(-1L) == idBpm).findFirst()
                .orElseThrow(() -> new TransizioneNonAmmessa("Il BPM " + idBpm + " non appartiene al Viaggio "
                        + v.id().orElse(null)));
        return b.righe().stream().filter(r -> r.riga() == riga).findFirst()
                .orElseThrow(() -> new TransizioneNonAmmessa("Riga " + riga + " inesistente nel BPM " + idBpm));
    }

    private static void aggiungiCollo(Viaggio v, Collo collo) {
        if (v.stato() != StatoCarico.IN_CARICO) {
            throw new TransizioneNonAmmessa("Colli accettati solo con carico in corso, stato " + v.stato());
        }
        trovaRiga(v, collo.idBpm(), collo.riga());
        v.colli().removeIf(k -> k.idCollo().equals(collo.idCollo()));
        v.colli().add(collo);
    }

    private static BigDecimal somma(List<BigDecimal> valori) {
        return valori.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Viaggio carica(String societa, long idViaggio) {
        return viaggi.trova(societa, idViaggio)
                .orElseThrow(() -> new TransizioneNonAmmessa("Viaggio " + idViaggio + " inesistente"));
    }

    /** Le API di FCS non scrivono sui Viaggi presi in mano dall'ufficio. */
    private Viaggio caricaPerFcs(String societa, long idViaggio) {
        Viaggio v = carica(societa, idViaggio);
        if (v.conduzione() == Conduzione.MANUALE) {
            throw new TransizioneNonAmmessa("Il Viaggio " + idViaggio
                    + " e' in carico manuale dall'ufficio: FCS non puo' modificarlo");
        }
        return v;
    }

    private static void richiediManuale(Viaggio v, StatoCarico stato, String operazione) {
        if (v.conduzione() != Conduzione.MANUALE) {
            throw new TransizioneNonAmmessa(operazione + ": il Viaggio " + v.id().orElse(null)
                    + " non e' in carico manuale");
        }
        if (v.stato() != stato) {
            throw new TransizioneNonAmmessa(operazione + " ammessa solo in " + stato + ", stato " + v.stato());
        }
    }

    /** Il registro non deve far fallire un'operazione gia' fatta: un errore qui si segnala ma non si propaga. */
    private void annota(Viaggio v, Long idBpm, String operazione, String dettaglio, String utente, Origine origine) {
        try {
            registro.annota(v.societa(), v.id().orElse(null), idBpm, operazione, dettaglio, utente, origine);
        } catch (RuntimeException e) {
            System.getLogger(OperazioniCaricoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Registro non scritto: " + operazione + " Viaggio " + v.id().orElse(null), e);
        }
    }
}
