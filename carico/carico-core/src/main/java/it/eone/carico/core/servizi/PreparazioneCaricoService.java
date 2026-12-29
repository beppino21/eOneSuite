package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.MacchinaStati;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.porte.ConnettoreSap.StockPartita;
import it.eone.carico.core.porte.RegoleCompatibilita;
import it.eone.carico.core.porte.RisolutoreImballi;
import it.eone.carico.core.regole.CalcoloCopertura;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.regole.EsitoCopertura;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Casi d'uso dell'ufficio spedizioni: comporre Viaggi e BPM, risolvere imballi, preparare il prelievo.
 * Usato dai cruscotti (UI). Non conosce SAP, FCS o il cliente: solo le interfacce degli adattatori.
 */
public class PreparazioneCaricoService {

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;
    private final RisolutoreImballi imballi;
    private final RegoleCompatibilita regole;
    private final CalcoloStima calcoloStima;
    private final CalcoloCopertura copertura = new CalcoloCopertura();
    private final AllineamentoSap allineamento;
    /** Imballi di eccezione per schedulazione (12/12); li attiva l'avvio della webapp. */
    private volatile it.eone.carico.core.persistenza.EccezioniImballo eccezioni =
            it.eone.carico.core.persistenza.EccezioniImballo.NESSUNA;

    public PreparazioneCaricoService(ViaggioRepository viaggi, ConnettoreSap sap, RisolutoreImballi imballi,
                                     RegoleCompatibilita regole, CalcoloStima calcoloStima) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
        this.allineamento = new AllineamentoSap(viaggi, sap);
        this.imballi = Objects.requireNonNull(imballi);
        this.regole = Objects.requireNonNull(regole);
        this.calcoloStima = Objects.requireNonNull(calcoloStima);
    }

    /** Crea un Viaggio con un primo BPM vuoto (caso piu' comune: un camion, un destinatario). */
    public Viaggio nuovoViaggio(String societa, LocalDate dataCarico, String committente, String destinatario) {
        Viaggio v = new Viaggio(societa, dataCarico);
        v.bpm().add(new Bpm(societa, committente, destinatario));
        viaggi.salva(v);
        return v;
    }

    /** Aggiunge un BPM per un altro destinatario allo stesso Viaggio (groupage). */
    public Bpm aggiungiBpm(Viaggio v, String committente, String destinatario) {
        verificaInComposizione(v);
        Bpm b = new Bpm(v.societa(), committente, destinatario);
        List<String> motivi = regole.verificaBpmNelViaggio(v, b);
        if (!motivi.isEmpty()) {
            throw new TransizioneNonAmmessa(String.join("; ", motivi));
        }
        v.bpm().add(b);
        viaggi.salva(v);
        return b;
    }

    /**
     * Aggiunge una schedulazione al BPM e risolve subito l'imballo.
     * Se l'imballo manca la riga viene aggiunta comunque ma resta in errore e blocca il Viaggio.
     */
    public RigaBpm aggiungiSchedulazione(Viaggio v, Bpm bpm, SchedulazioneAperta s) {
        verificaInComposizione(v);
        List<String> motivi = regole.verificaRigaNelBpm(bpm, s);
        if (!motivi.isEmpty()) {
            throw new TransizioneNonAmmessa(String.join("; ", motivi));
        }
        RigaBpm r = new RigaBpm(bpm.prossimaRiga(), s.riferimento(), s.materiale(), s.descrizione(),
                s.quantitaDaCaricare(), s.unitaMisura());
        risolviImballo(bpm, r);
        bpm.righe().add(r);
        viaggi.salva(v);
        return r;
    }

    /** Ricalcola imballi e stime di tutte le righe (es. dopo una correzione della tabella imballi). */
    public void ricalcolaImballi(Viaggio v) {
        for (Bpm b : v.bpm()) {
            for (RigaBpm r : b.righe()) {
                risolviImballo(b, r);
            }
        }
        viaggi.salva(v);
    }

    /**
     * Stima di imballi, pallet e pesi per una quantita' di materiale destinata a un cliente, senza BPM:
     * serve al cruscotto per mostrarla prima di comporre il Viaggio. Vuota se l'imballo non e' definito.
     */
    public Optional<StimaCarico> stima(String societa, String destinatario, String materiale, BigDecimal quantitaKg) {
        return stima(imballo(societa, destinatario, materiale), quantitaKg);
    }

    /** Prepara la risoluzione degli imballi di molte righe insieme (vedi {@link RisolutoreImballi#prepara}). */
    public void preparaImballi(java.util.Collection<String> materiali) {
        try {
            imballi.prepara(materiali);
        } catch (RuntimeException e) {
            // e' solo un'ottimizzazione: la risoluzione riga per riga resta valida
        }
    }

    /** Imballo per cliente e materiale (con la sua origine: specifico o generale); null senza materiale. */
    public EsitoImballo imballo(String societa, String destinatario, String materiale) {
        return materiale == null ? null : imballi.risolvi(societa, destinatario, materiale);
    }

    /** Stima con un imballo gia' risolto; vuota se l'imballo manca. */
    public Optional<StimaCarico> stima(EsitoImballo esito, BigDecimal quantitaKg) {
        if (esito instanceof EsitoImballo.Risolto ris && quantitaKg != null) {
            return Optional.of(calcoloStima.stima(ris.imballo(), quantitaKg));
        }
        if (esito instanceof EsitoImballo.Eccezione ecc) {
            // ogni parte con i suoi colli e i suoi pallet (pallet misti non si combinano: stima prudente)
            StimaCarico totale = null;
            for (EsitoImballo.Parte p : ecc.parti()) {
                StimaCarico s = calcoloStima.stima(p.imballo(), p.quantita());
                totale = totale == null ? s : totale.piu(s);
            }
            return Optional.of(totale);
        }
        return Optional.empty();
    }

    /** Imballo della riga: l'eccezione della schedulazione se c'e', altrimenti l'anagrafica. */
    private void risolviImballo(Bpm bpm, RigaBpm r) {
        EsitoImballo esito = eccezioni.trova(bpm.societa(), r.schedulazione())
                .map(e -> applicaEccezione(e, r.quantita()))
                .orElseGet(() -> imballi.risolvi(bpm.societa(), bpm.destinatario(), r.materiale()));
        esito = controllaUnita(esito, r.unitaMisura());
        r.impostaImballo(esito, stima(esito, r.quantita()).orElse(null));
    }

    // ------------------------------------------------------------------ unita' di misura (28/12)

    /** Unita' in cui la quantita' della riga e' gia' peso in kg (di base solo KG). */
    private java.util.Set<String> unitaPeso = java.util.Set.of("KG");

    /**
     * Unita' di misura accettate come kg di prodotto (voce {@code carico.unita.peso}). La stima del carico
     * (colli, pallet, lordo) usa la quantita' della riga come peso netto: con altre unita' non c'e' ancora una
     * conversione, e la riga risulta senza imballo invece di avere un peso sbagliato.
     */
    public void usaUnitaPeso(java.util.Collection<String> unita) {
        if (unita == null || unita.isEmpty()) return;
        this.unitaPeso = unita.stream().map(u -> u.trim().toUpperCase(java.util.Locale.ROOT))
                .filter(u -> !u.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public java.util.Set<String> unitaPeso() {
        return unitaPeso;
    }

    /**
     * Un imballo trovato vale solo se la quantita' e' in kg: altrimenti "Mancante" con il motivo, come per le
     * tare non note. Nessun peso inventato (500 PZ non sono 500 kg). Senza unita' (dato assente) si lascia com'e'.
     */
    public EsitoImballo controllaUnita(EsitoImballo esito, String unitaMisura) {
        if (esito == null || esito instanceof EsitoImballo.Mancante || unitaMisura == null || unitaMisura.isBlank()) {
            return esito;
        }
        String um = unitaMisura.trim().toUpperCase(java.util.Locale.ROOT);
        if (unitaPeso.contains(um)) return esito;
        return new EsitoImballo.Mancante("quantita' in " + um + ": peso non calcolabile, il carico stima in kg ("
                + String.join(", ", new java.util.TreeSet<>(unitaPeso)) + ")");
    }

    /**
     * Rilegge lo stock E e riapplica la regola di copertura (la stessa del cruscotto) alle righe dei BPM non ancora
     * in preparazione: per ogni riga la partita proposta, oppure nessuna se la riga non e' coperta da una sola
     * partita. Poi ricalcola lo stato 0/1 dei BPM. Lo stock e' al netto delle partite proposte negli altri Viaggi
     * aperti e nei BPM di questo Viaggio gia' in preparazione (stati 2 e 3, che non si toccano).
     *
     * <p>Fino al 7/12 qui finiva sulla riga tutto lo stock E della posizione, anche quello di altre schedulazioni.</p>
     *
     * @return l'esito di copertura di ogni riga ricalcolata, per mostrarlo all'operatore
     */
    public Map<RiferimentoSchedulazione, EsitoCopertura> aggiornaDaStock(Viaggio v) {
        Map<RiferimentoSchedulazione, EsitoCopertura> esiti = new HashMap<>();
        if (v.stato() != StatoCarico.IN_COMPOSIZIONE) {
            return esiti;
        }
        long idViaggio = v.id().orElse(-1L);
        Map<String, BigDecimal> impegnate = new HashMap<>();
        for (ViaggioRepository.Impegno i : viaggi.impegniAperti(v.societa())) {
            if (i.idViaggio() != idViaggio && i.partita() != null && i.quantita() != null) {
                impegnate.merge(chiave(i.schedulazione(), i.partita()), i.quantita(), BigDecimal::add);
            }
        }
        Map<String, List<RigaBpm>> perPosizione = new LinkedHashMap<>();
        for (Bpm b : v.bpm()) {
            boolean bloccato = b.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice();
            for (RigaBpm r : b.righe()) {
                if (bloccato) {
                    r.partite().forEach(p -> impegnate.merge(chiave(r.schedulazione(), p.partita()), p.quantita(),
                            BigDecimal::add));
                } else if (r.quantita().signum() > 0) {
                    perPosizione.computeIfAbsent(r.schedulazione().ordine() + "|" + r.schedulazione().posizione(),
                            k -> new ArrayList<>()).add(r);
                }
            }
        }
        for (List<RigaBpm> righe : perPosizione.values()) {
            RiferimentoSchedulazione pos = righe.get(0).schedulazione();
            List<CalcoloCopertura.PartitaStockE> stock = new ArrayList<>();
            for (StockPartita sp : sap.stockSuOrdine(pos.ordine(), pos.posizione())) {
                BigDecimal altrove = impegnate.getOrDefault(chiave(pos, sp.partita()), BigDecimal.ZERO);
                stock.add(new CalcoloCopertura.PartitaStockE(sp.partita(), sp.quantita().subtract(altrove)));
            }
            Map<RiferimentoSchedulazione, RigaBpm> perRif = new HashMap<>();
            List<CalcoloCopertura.Schedulazione> daCoprire = new ArrayList<>();
            for (RigaBpm r : righe) {
                perRif.put(r.schedulazione(), r);
                // la riga non conserva la data promessa: si copre per numero di schedulazione
                daCoprire.add(new CalcoloCopertura.Schedulazione(r.schedulazione(), LocalDate.EPOCH, r.quantita()));
            }
            for (CalcoloCopertura.Copertura c : copertura.copri(daCoprire, stock)) {
                RigaBpm r = perRif.get(c.schedulazione().riferimento());
                r.partite().clear();
                r.partite().addAll(c.proposte());
                esiti.put(r.schedulazione(), c.esito());
            }
        }
        for (Bpm b : v.bpm()) {
            MacchinaStati.aggiornaDaStock(b);
        }
        viaggi.salva(v);
        return esiti;
    }

    /** Una schedulazione nel dettaglio della posizione, con la sua copertura (null se gia' consegnata). */
    public record RigaDettaglio(String numero, LocalDate data, BigDecimal richiesta, BigDecimal consegnata,
                                BigDecimal aperta, EsitoCopertura copertura) {
    }

    /** Dettaglio in sola lettura di una posizione: le schedulazioni e lo stock E distribuito per data (23/12). */
    public record DettaglioPosizione(RiferimentoSchedulazione posizione, String materiale, String descrizione,
                                     String unitaMisura, List<RigaDettaglio> righe, BigDecimal stockE,
                                     BigDecimal confermataSap, String nota) {
    }

    /**
     * Le schedulazioni della posizione, con lo stock E della posizione distribuito per data come nella copertura
     * di prima (le piu' vicine prima): mostra quale parte e' pronta e quale arrivera'. Lo stock e' quello della
     * posizione, senza togliere gli impegni degli altri Viaggi: e' un'informazione, non una proposta di partite.
     */
    public DettaglioPosizione dettaglioPosizione(RiferimentoSchedulazione rif) {
        RiferimentoSchedulazione pos = RiferimentoSchedulazione.posizione(rif.ordine(), rif.posizione());
        var letta = sap.posizione(pos);
        if (letta.isEmpty()) {
            return new DettaglioPosizione(pos, null, null, null, List.of(), null, null,
                    "Posizione " + pos + " non trovata in SAP (o connettore senza dettaglio)");
        }
        ConnettoreSap.SchedulazioneAperta p = letta.get();
        List<CalcoloCopertura.PartitaStockE> stock = new ArrayList<>();
        BigDecimal totaleStock = BigDecimal.ZERO;
        String nota = null;
        try {
            for (StockPartita sp : sap.stockSuOrdine(pos.ordine(), pos.posizione())) {
                stock.add(new CalcoloCopertura.PartitaStockE(sp.partita(), sp.quantita()));
                totaleStock = totaleStock.add(sp.quantita());
            }
        } catch (RuntimeException e) {
            nota = "Stock E non letto da SAP: copertura per schedulazione non disponibile";
            stock = null;
        }
        Map<String, EsitoCopertura> esiti = new HashMap<>();
        List<CalcoloCopertura.Schedulazione> aperte = new ArrayList<>();
        for (var d : p.dettaglio()) {
            if (d.aperta() != null && d.aperta().signum() > 0) {
                aperte.add(new CalcoloCopertura.Schedulazione(new RiferimentoSchedulazione(pos.ordine(), pos.posizione(),
                        d.numero()), d.data() == null ? LocalDate.EPOCH : d.data(), d.aperta()));
            }
        }
        if (stock != null && !aperte.isEmpty()) {
            for (CalcoloCopertura.Copertura c : copertura.copri(aperte, stock)) {
                esiti.put(c.schedulazione().riferimento().schedulazione(), c.esito());
            }
        }
        List<RigaDettaglio> righe = new ArrayList<>();
        for (var d : p.dettaglio()) {
            righe.add(new RigaDettaglio(d.numero(), d.data(), d.richiesta(), d.consegnata(), d.aperta(),
                    esiti.get(new RiferimentoSchedulazione(pos.ordine(), pos.posizione(), d.numero()).schedulazione())));
        }
        return new DettaglioPosizione(pos, p.materiale(), p.descrizione(), p.unitaMisura(), righe,
                stock == null ? null : totaleStock, p.quantitaConfermataSap(), nota);
    }

    private static String chiave(RiferimentoSchedulazione r, String partita) {
        return r.ordine() + "|" + r.posizione() + "|" + partita;
    }

    public void segnaPrelievoPreparato(Viaggio v, Bpm bpm) {
        verificaInComposizione(v);
        MacchinaStati.segnaPrelievoPreparato(bpm);
        viaggi.salva(v);
    }

    /** Stato 4: il Viaggio e' pronto per il carico. */
    /** Il connettore verso SAP (letture di contorno per le pagine: indirizzi). */
    public ConnettoreSap sap() {
        return sap;
    }

    /** Attiva gli imballi di eccezione (all'avvio, con l'archivio della webapp). */
    public void usaEccezioni(it.eone.carico.core.persistenza.EccezioniImballo archivio) {
        this.eccezioni = Objects.requireNonNull(archivio);
    }

    public it.eone.carico.core.persistenza.EccezioniImballo eccezioni() {
        return eccezioni;
    }

    /** Colli e bancali selezionabili per un imballo di eccezione. */
    public List<String> colli() {
        return imballi.colli();
    }

    public List<String> bancali() {
        return imballi.bancali();
    }

    /**
     * L'eccezione applicata alla quantita' attuale della schedulazione: le parti con le tare delle anagrafiche.
     * Se in SAP la quantita' e' cambiata, o una parte non si compone piu' (tara tolta), l'imballo e' Mancante:
     * si vede e va rivisto, non si ricalcola in silenzio.
     */
    public EsitoImballo applicaEccezione(it.eone.carico.core.persistenza.EccezioniImballo.Eccezione e, BigDecimal quantitaAttuale) {
        if (quantitaAttuale != null && e.quantitaSchedulazione().compareTo(quantitaAttuale) != 0) {
            return new EsitoImballo.Mancante("Imballo di eccezione da rivedere: in SAP la quantita' e' passata da "
                    + e.quantitaSchedulazione().stripTrailingZeros().toPlainString() + " a "
                    + quantitaAttuale.stripTrailingZeros().toPlainString());
        }
        List<EsitoImballo.Parte> parti = new java.util.ArrayList<>();
        for (var p : e.parti()) {
            EsitoImballo c = imballi.componi(p.collo(), p.bancale(), p.quantitaPerCollo(), p.colliPerBancale());
            if (!(c instanceof EsitoImballo.Risolto r)) {
                return new EsitoImballo.Mancante("Imballo di eccezione non valido: "
                        + (c instanceof EsitoImballo.Mancante m ? m.motivo() : p.collo() + p.bancale()));
            }
            parti.add(new EsitoImballo.Parte(r.imballo(), p.quantita()));
        }
        return new EsitoImballo.Eccezione(parti);
    }

    /**
     * Cambia l'imballo di una schedulazione (una o piu' parti). Ogni parte deve comporsi con le tare delle
     * anagrafiche e la somma delle quantita' deve dare la quantita' della schedulazione. Le righe della
     * schedulazione nei Viaggi ancora in composizione si ricalcolano subito.
     */
    public EsitoImballo.Eccezione impostaEccezione(String societa, RiferimentoSchedulazione schedulazione,
                                                  BigDecimal quantitaSchedulazione,
                                                  List<it.eone.carico.core.persistenza.EccezioniImballo.Parte> parti,
                                                  String utente) {
        Objects.requireNonNull(schedulazione, "schedulazione");
        if (quantitaSchedulazione == null || quantitaSchedulazione.signum() <= 0) {
            throw new TransizioneNonAmmessa("Quantita' della posizione mancante");
        }
        if (parti == null || parti.isEmpty()) {
            throw new TransizioneNonAmmessa("Indicare almeno un imballo");
        }
        BigDecimal somma = BigDecimal.ZERO;
        int n = 0;
        for (var p : parti) {
            n++;
            if (p.collo().isBlank() || p.bancale().isBlank()) {
                throw new TransizioneNonAmmessa("Parte " + n + ": indicare collo e bancale");
            }
            if (p.quantitaPerCollo().signum() <= 0 || p.colliPerBancale() <= 0) {
                throw new TransizioneNonAmmessa("Parte " + n + ": quantita' per collo e colli per bancale devono essere maggiori di zero");
            }
            if (p.quantita().signum() <= 0) {
                throw new TransizioneNonAmmessa("Parte " + n + ": quantita' maggiore di zero");
            }
            somma = somma.add(p.quantita());
        }
        if (somma.compareTo(quantitaSchedulazione) != 0) {
            throw new TransizioneNonAmmessa("La somma delle parti (" + somma.stripTrailingZeros().toPlainString()
                    + ") deve essere uguale alla quantita' della posizione ("
                    + quantitaSchedulazione.stripTrailingZeros().toPlainString() + ")");
        }
        richiediNonTrasmessa(societa, schedulazione);
        var eccezione = new it.eone.carico.core.persistenza.EccezioniImballo.Eccezione(schedulazione,
                quantitaSchedulazione, parti, utente);
        EsitoImballo esito = applicaEccezione(eccezione, quantitaSchedulazione);
        if (esito instanceof EsitoImballo.Mancante m) {
            throw new TransizioneNonAmmessa(m.motivo());
        }
        eccezioni.salva(societa, eccezione);
        ricalcolaRigheInComposizione(societa, schedulazione);
        return (EsitoImballo.Eccezione) esito;
    }

    /** Torna all'imballo dell'anagrafica. */
    public void eliminaEccezione(String societa, RiferimentoSchedulazione schedulazione) {
        richiediNonTrasmessa(societa, schedulazione);
        eccezioni.elimina(societa, schedulazione);
        ricalcolaRigheInComposizione(societa, schedulazione);
    }

    /**
     * L'imballo si cambia finche' la riga non e' stata trasmessa al magazzino per il prelievo (15/12): BPM almeno
     * "da preparare" (stato 2) o Viaggio gia' oltre la composizione. Dopo, il magazzino lavora con l'imballo che ha.
     */
    public java.util.Optional<String> motivoImballoBloccato(String societa, RiferimentoSchedulazione schedulazione) {
        // i Viaggi spediti non contano: la stessa schedulazione puo' tornare in un nuovo Viaggio per il residuo
        for (StatoCarico s : List.of(StatoCarico.IN_COMPOSIZIONE, StatoCarico.DISPONIBILE, StatoCarico.IN_CARICO,
                StatoCarico.CHIUSO)) {
            for (Viaggio v : viaggi.perStato(societa, s)) {
                for (Bpm b : v.bpm()) {
                    boolean contiene = b.righe().stream().anyMatch(r -> r.schedulazione().equals(schedulazione));
                    if (contiene && (s != StatoCarico.IN_COMPOSIZIONE
                            || b.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice())) {
                        return java.util.Optional.of("riga gia' trasmessa al magazzino per il prelievo (Viaggio "
                                + v.id().map(String::valueOf).orElse("?") + ", BPM "
                                + b.id().map(String::valueOf).orElse("?") + "): l'imballo non si cambia piu'");
                    }
                }
            }
        }
        return java.util.Optional.empty();
    }

    private void richiediNonTrasmessa(String societa, RiferimentoSchedulazione schedulazione) {
        motivoImballoBloccato(societa, schedulazione).ifPresent(m -> {
            throw new TransizioneNonAmmessa("Imballo non modificabile: " + m);
        });
    }

    /** Le righe della schedulazione nei Viaggi in composizione prendono subito il nuovo imballo. */
    private void ricalcolaRigheInComposizione(String societa, RiferimentoSchedulazione schedulazione) {
        for (Viaggio v : viaggi.perStato(societa, StatoCarico.IN_COMPOSIZIONE)) {
            boolean cambiato = false;
            for (Bpm b : v.bpm()) {
                for (RigaBpm r : b.righe()) {
                    if (r.schedulazione().equals(schedulazione)) {
                        risolviImballo(b, r);
                        cambiato = true;
                    }
                }
            }
            if (cambiato) {
                viaggi.salva(v);
            }
        }
    }

    /** Controllo di allineamento del Viaggio con SAP (righe lavorate fuori dal flusso). */
    public AllineamentoSap allineamento() {
        return allineamento;
    }

    public void rendiDisponibile(Viaggio v) {
        allineamento.richiediAllineato(v, "renderlo disponibile per il carico");
        richiediOrdiniLiberi(v);
        richiediCondizioniUniformi(v);
        MacchinaStati.rendiDisponibile(v);
        viaggi.salva(v);
    }

    /**
     * Gli ordini del Viaggio non devono essere bloccati in SAP (blocco di consegna, credito). Al cruscotto si
     * controlla gia', ma il credito cambia nel tempo: si rilegge prima di caricare, perche' a camion chiuso SAP
     * rifiuterebbe la consegna (16/12). Se SAP non risponde si prosegue: l'ultima parola resta alla consegna.
     */
    void richiediOrdiniLiberi(Viaggio v) {
        Map<String, String> blocchi = ordiniBloccati(v);
        if (!blocchi.isEmpty()) {
            List<String> elenco = new ArrayList<>();
            new java.util.TreeMap<>(blocchi).forEach((o, m) -> elenco.add(o + " (" + m + ")"));
            throw new TransizioneNonAmmessa("Ordini bloccati in SAP, da sbloccare prima di caricare: "
                    + String.join(", ", elenco));
        }
    }

    /**
     * Ordini del Viaggio ancora senza consegna bloccati in SAP (fido non approvato, blocco di consegna), per ordine
     * (19/12). Vuoto se nessuno o se SAP non risponde (si prosegue: l'ultima parola resta alla consegna).
     */
    public Map<String, String> ordiniBloccati(Viaggio v) {
        java.util.Set<String> ordini = new java.util.TreeSet<>();
        v.bpm().stream().filter(b -> b.consegna().isEmpty())
                .forEach(b -> b.righe().forEach(r -> ordini.add(r.schedulazione().ordine())));
        if (ordini.isEmpty()) return Map.of();
        try {
            return new java.util.TreeMap<>(sap.blocchiOrdini(ordini));
        } catch (RuntimeException e) {
            System.getLogger(PreparazioneCaricoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Blocchi degli ordini non letti da SAP (" + e.getMessage() + "): si prosegue");
            return Map.of();
        }
    }

    /**
     * Tappe con ordini di condizioni di spedizione diverse (18/12). La condizione e' in testata dell'ordine e SAP
     * divide la consegna quando cambia: la tappa diventerebbe due consegne e la creazione si fermerebbe (caso 687/688
     * del 17/12). Vuoto se SAP non risponde (non si afferma cio' che non si sa). Le tappe si numerano come nel Viaggio.
     */
    public List<String> tappeConCondizioniDiverse(Viaggio v) {
        java.util.Set<String> ordini = new java.util.TreeSet<>();
        v.bpm().forEach(b -> b.righe().forEach(r -> ordini.add(r.schedulazione().ordine())));
        if (ordini.isEmpty()) return List.of();
        Map<String, String> condizioni;
        try {
            condizioni = sap.condizioniSpedizione(ordini);
        } catch (RuntimeException e) {
            System.getLogger(PreparazioneCaricoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Condizioni di spedizione non lette da SAP (" + e.getMessage() + "): controllo non fatto");
            return List.of();
        }
        List<String> out = new ArrayList<>();
        int n = 0;
        for (var b : v.bpm()) {
            n++;
            Map<String, java.util.Set<String>> perCondizione = new java.util.TreeMap<>();
            for (var r : b.righe()) {
                String c = condizioni.get(r.schedulazione().ordine());
                if (c == null) continue;
                perCondizione.computeIfAbsent(c.trim(), k -> new java.util.TreeSet<>()).add(r.schedulazione().ordine());
            }
            if (perCondizione.size() > 1) {
                List<String> parti = new ArrayList<>();
                perCondizione.forEach((c, o) -> parti.add("condizione " + (c.isEmpty() ? "vuota" : c) + ": ordini "
                        + String.join(", ", o)));
                out.add("Tappa " + n + ", BPM " + b.id().map(String::valueOf).orElse("?") + " – " + String.join("; ", parti));
            }
        }
        return out;
    }

    /** Ogni tappa deve diventare una sola consegna: niente condizioni di spedizione diverse nella stessa tappa. */
    void richiediCondizioniUniformi(Viaggio v) {
        List<String> diverse = tappeConCondizioniDiverse(v);
        if (!diverse.isEmpty()) {
            throw new TransizioneNonAmmessa("Condizioni di spedizione diverse nella stessa tappa: SAP farebbe piu'"
                    + " consegne e la spedizione si fermerebbe. Allineare la condizione sugli ordini in SAP"
                    + " (o togliere le righe dal Viaggio): " + String.join(" | ", diverse));
        }
    }

    public void riapri(Viaggio v) {
        MacchinaStati.riapri(v);
        viaggi.salva(v);
    }

    private static void verificaInComposizione(Viaggio v) {
        if (v.stato() != StatoCarico.IN_COMPOSIZIONE) {
            throw new TransizioneNonAmmessa("Viaggio " + v.id().orElse(null)
                    + " non modificabile nello stato " + v.stato() + ": riaprirlo prima");
        }
    }
}
