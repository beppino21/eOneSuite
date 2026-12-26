package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.AnagraficaVettore;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.MacchinaStati;
import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.regole.EsitoCopertura;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Gestione dei Viaggi dell'ufficio spedizioni: il cruscotto 2 di R/3 (ZFCS_BPM2) portato al livello Viaggio.
 * Elenco, dettaglio, testata del trasporto, togliere righe, annullare, avanzare e retrocedere gli stati dei BPM.
 *
 * <p>Ogni modifica rispetta lo stato: si compone solo un Viaggio in composizione e solo nei BPM non ancora in
 * preparazione (stati 0 e 1); la testata si modifica fino al carico in corso; dal camion chiuso si consulta.</p>
 */
public class GestioneViaggiService {

    /** Filtro dell'elenco: campi null = nessun filtro; stati vuoti = tutti tranne SPEDITO. */
    public record FiltroViaggi(String societa, LocalDate dataDa, LocalDate dataA, Set<StatoCarico> stati,
                               String vettore, String destinatario) {
        public FiltroViaggi {
            Objects.requireNonNull(societa, "societa");
            stati = stati == null || stati.isEmpty() ? EnumSet.complementOf(EnumSet.of(StatoCarico.SPEDITO))
                    : EnumSet.copyOf(stati);
        }

        public static FiltroViaggi aperti(String societa) {
            return new FiltroViaggi(societa, null, null, null, null, null);
        }
    }

    /** Dati del trasporto modificabili dall'ufficio spedizioni. */
    public record Testata(LocalDate dataCarico, String vettore, String vettore2, Mezzo mezzo, DatiCamion datiCamion,
                          java.time.LocalTime oraCarico, Integer oreFinestra, String noteTrasporto) {
        /** Senza i dati della richiesta di trasporto (note null): restano quelli che ha il Viaggio. */
        public Testata(LocalDate dataCarico, String vettore, String vettore2, Mezzo mezzo, DatiCamion datiCamion) {
            this(dataCarico, vettore, vettore2, mezzo, datiCamion, null, null, null);
        }
    }

    private final ViaggioRepository viaggi;
    private final PreparazioneCaricoService preparazione;

    public GestioneViaggiService(ViaggioRepository viaggi, PreparazioneCaricoService preparazione) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.preparazione = Objects.requireNonNull(preparazione);
    }

    // ------------------------------------------------------------------ consultazione

    /**
     * Programma spedizione (17/12): i Viaggi ancora da spedire con data di carico nel periodo, per data, ora di carico
     * e numero. I Viaggi gia' spediti non ci sono.
     */
    public it.eone.carico.core.stampe.DocumentiCarico.ProgrammaSpedizione programmaSpedizione(String societa,
                                                                                               LocalDate dal, LocalDate al) {
        if (dal == null || al == null || al.isBefore(dal)) {
            throw new TransizioneNonAmmessa("Periodo del programma: indicare dal e al, con al non prima di dal");
        }
        return documenti().programma(viaggiDelProgramma(societa, dal, al), dal, al, v -> avanzamento(v).testo(),
                this::finestraCarico);
    }

    /** Programma compatto (23/12): stessi Viaggi del programma, in una tabella sola. */
    public it.eone.carico.core.stampe.DocumentiCarico.ProgrammaCompatto programmaCompatto(String societa,
                                                                                          LocalDate dal, LocalDate al) {
        return documenti().programmaCompatto(viaggiDelProgramma(societa, dal, al), dal, al,
                this::oraCarico);
    }

    /**
     * I Viaggi del programma: data di carico nel periodo (estremi compresi), non spediti, per data, ora e numero.
     * I Viaggi senza data di carico non ci sono.
     */
    private List<Viaggio> viaggiDelProgramma(String societa, LocalDate dal, LocalDate al) {
        if (dal == null || al == null || al.isBefore(dal)) {
            throw new TransizioneNonAmmessa("Periodo del programma: indicare dal e al, con al non prima di dal");
        }
        List<Viaggio> viaggi = new ArrayList<>(elenco(new FiltroViaggi(societa, dal, al, null, null, null)).stream()
                .filter(v -> v.stato() != StatoCarico.SPEDITO).toList());
        java.time.LocalTime nessuna = java.time.LocalTime.MAX;
        viaggi.sort(Comparator.comparing((Viaggio v) -> v.dataCarico().orElse(LocalDate.MAX))
                .thenComparing(v -> { java.time.LocalTime o = oraCarico(v); return o == null ? nessuna : o; })
                .thenComparing(v -> v.id().orElse(Long.MAX_VALUE)));
        return viaggi;
    }

    /** Numeri dei Viaggi per stato e liste di lavoro del backoffice, per il riquadro del menu (17/12). */
    public ViaggioRepository.Riepilogo riepilogo(String societa) {
        return viaggi.riepilogo(societa);
    }

    /** Viaggi che rispondono al filtro, per data di carico e numero. */
    public List<Viaggio> elenco(FiltroViaggi f) {
        List<Viaggio> out = new ArrayList<>();
        for (StatoCarico s : f.stati()) {
            for (Viaggio v : viaggi.perStato(f.societa(), s)) {
                if (corrisponde(v, f)) {
                    out.add(v);
                }
            }
        }
        // Spediti con uscita merci ancora da registrare: restano nella lista finche' il backoffice non la registra
        if (!f.stati().contains(StatoCarico.SPEDITO)) {
            for (Viaggio v : viaggi.conUscitaMerciDaRegistrare(f.societa())) {
                if (corrisponde(v, f)) {
                    out.add(v);
                }
            }
        }
        out.sort(Comparator.comparing((Viaggio v) -> v.dataCarico().orElse(LocalDate.MAX))
                .thenComparing(v -> v.id().orElse(Long.MAX_VALUE)));
        return out;
    }

    /** Lista di lavoro del backoffice: Viaggi spediti con uscite merci da registrare, a qualunque data. */
    public List<Viaggio> conUscitaMerciDaRegistrare(String societa) {
        return viaggi.conUscitaMerciDaRegistrare(societa);
    }

    /** Lista di controllo (15/12): Viaggi con consegne e ordine di trasporto da creare o incompleto, a qualunque data. */
    public List<Viaggio> conOrdineTrasportoDaCreare(String societa) {
        return viaggi.conOrdineTrasportoDaCreare(societa);
    }

    private static boolean corrisponde(Viaggio v, FiltroViaggi f) {
        LocalDate d = v.dataCarico().orElse(null);
        if (f.dataDa() != null && (d == null || d.isBefore(f.dataDa()))) {
            return false;
        }
        if (f.dataA() != null && (d == null || d.isAfter(f.dataA()))) {
            return false;
        }
        if (f.vettore() != null && !f.vettore().equals(v.vettore().orElse(null))) {
            return false;
        }
        return f.destinatario() == null || v.bpm().stream().anyMatch(b -> f.destinatario().equals(b.destinatario()));
    }

    public Viaggio dettaglio(String societa, long idViaggio) {
        return viaggi.trova(societa, idViaggio)
                .orElseThrow(() -> new TransizioneNonAmmessa("Viaggio " + idViaggio + " non trovato"));
    }

    private volatile MezziService mezzi = MezziService.nessuno();

    /** Attiva l'anagrafica dei mezzi (all'avvio, con l'archivio della webapp). */
    public void usaMezzi(it.eone.carico.core.persistenza.MezziRepository archivio) {
        this.mezzi = new MezziService(archivio);
    }

    /** Condizioni di spedizione rilevanti per il trasporto (freight unit); vuoto = nessun controllo. */
    private volatile java.util.Set<String> condizioniTrasporto = java.util.Set.of();

    /** Imposta le condizioni di spedizione rilevanti per il trasporto (all'avvio, dalla configurazione del cliente). */
    public void usaCondizioniTrasporto(java.util.Set<String> condizioni) {
        this.condizioniTrasporto = condizioni == null ? java.util.Set.of() : java.util.Set.copyOf(condizioni);
    }

    /**
     * Tappe che non avranno la freight unit (15/12): ordini con una condizione di spedizione non rilevante per il
     * trasporto. Quelle consegne non potranno entrare nell'ordine di trasporto. Vuoto se il controllo non e'
     * configurato o se SAP non risponde (non si afferma cio' che non si sa).
     */
    public java.util.List<String> tappeSenzaTrasporto(Viaggio v) {
        java.util.Set<String> rilevanti = condizioniTrasporto;
        if (rilevanti.isEmpty() || v == null || v.bpm().isEmpty()) return java.util.List.of();
        java.util.Set<String> ordini = new java.util.LinkedHashSet<>();
        v.bpm().forEach(b -> b.righe().forEach(r -> ordini.add(r.schedulazione().ordine())));
        java.util.Map<String, String> condizioni;
        try {
            condizioni = preparazione.sap().condizioniSpedizione(ordini);
        } catch (RuntimeException e) {
            return java.util.List.of();
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        int n = 0;
        for (Bpm b : v.bpm()) {
            n++;
            java.util.Set<String> fuori = new java.util.TreeSet<>();
            for (var r : b.righe()) {
                String c = condizioni.get(r.schedulazione().ordine());
                if (c != null && !rilevanti.contains(c.trim())) {
                    fuori.add("ordine " + r.schedulazione().ordine() + " (condizione " + c.trim() + ")");
                }
            }
            if (!fuori.isEmpty()) {
                out.add("Tappa " + n + ", BPM " + b.id().map(String::valueOf).orElse("?") + ": "
                        + String.join(", ", fuori));
            }
        }
        return out;
    }

    /** Ordini ancora da consegnare bloccati in SAP (fido, blocco di consegna), per ordine con il motivo (19/12). */
    public java.util.Map<String, String> ordiniBloccati(Viaggio v) {
        return v == null ? java.util.Map.of() : preparazione.ordiniBloccati(v);
    }

    /** Dettaglio in sola lettura delle schedulazioni di una posizione (23/12). */
    public PreparazioneCaricoService.DettaglioPosizione dettaglioPosizione(it.eone.carico.core.modello.RiferimentoSchedulazione rif) {
        return preparazione.dettaglioPosizione(rif);
    }

    /** Tappe con ordini di condizioni di spedizione diverse: SAP farebbe piu' consegne (18/12). */
    public java.util.List<String> tappeConCondizioniDiverse(Viaggio v) {
        return v == null ? java.util.List.of() : preparazione.tappeConCondizioniDiverse(v);
    }

    private volatile VettoriService vettori;

    /** Attiva l'anagrafica dei vettori (all'avvio, con l'archivio della webapp). */
    public void usaVettori(it.eone.carico.core.persistenza.VettoriRepository archivio) {
        this.vettori = new VettoriService(archivio, preparazione.sap());
    }

    /** Vettori del carico: fornitori di SAP abilitati. */
    public VettoriService vettori() {
        VettoriService v = vettori;
        return v != null ? v : VettoriService.nessuno(preparazione.sap());
    }

    /** Dati delle stampe del Viaggio (buono di preparazione, etichette pallet). */
    public it.eone.carico.core.stampe.DocumentiCarico documenti() {
        return new it.eone.carico.core.stampe.DocumentiCarico(preparazione.sap(), societa -> vettori())
                .conMezzi((soc, cod) -> mezzi.trova(soc, cod).map(it.eone.carico.core.modello.AnagraficaMezzo::descrizione));
    }

    // ------------------------------------------------------------------ richiesta di trasporto (15/12)

    /** Ampiezza della finestra quando ne' il Viaggio ne' il file la indicano. */
    public static final int ORE_FINESTRA_DI_BASE = 2;

    private volatile java.time.LocalTime oraPredefinita;
    private volatile Integer orePredefinite;

    /** Ora di carico e ampiezza in ore usate quando il Viaggio non le indica (dal file di configurazione, 17/12). */
    public void usaFinestraCarico(java.time.LocalTime ora, Integer ore) {
        this.oraPredefinita = ora;
        this.orePredefinite = ore;
    }

    /** Giorni del programma spedizione proposto, a partire da domani (18/12): 1 = solo domani. */
    public static final int GIORNI_PROGRAMMA_DI_BASE = 7;
    private volatile int giorniProgramma = GIORNI_PROGRAMMA_DI_BASE;

    public void usaGiorniProgramma(Integer giorni) {
        this.giorniProgramma = giorni == null || giorni < 1 ? GIORNI_PROGRAMMA_DI_BASE : giorni;
    }

    /** Periodo proposto per il programma spedizione: da domani per i giorni del file. */
    public LocalDate[] periodoProgrammaProposto(LocalDate oggi) {
        LocalDate dal = oggi.plusDays(1);
        return new LocalDate[]{dal, dal.plusDays(giorniProgramma - 1L)};
    }

    public java.util.Optional<java.time.LocalTime> oraCaricoPredefinita() { return java.util.Optional.ofNullable(oraPredefinita); }
    public int oreFinestraPredefinite() { return orePredefinite == null ? ORE_FINESTRA_DI_BASE : orePredefinite; }

    /**
     * Ora di carico proposta per il Viaggio quando non ne indica una sua (26/12): quella del vettore, se l'anagrafica
     * la indica, altrimenti quella del file. Null se nessuno la indica.
     */
    public java.time.LocalTime oraCaricoProposta(Viaggio v) {
        return vettoreDi(v).map(AnagraficaVettore::oraCarico).orElse(oraPredefinita);
    }

    /** Ampiezza della finestra proposta: del vettore, poi del file, poi {@link #ORE_FINESTRA_DI_BASE} (26/12). */
    public int oreFinestraProposte(Viaggio v) {
        return vettoreDi(v).map(AnagraficaVettore::oreFinestra).orElse(oreFinestraPredefinite());
    }

    /** Il vettore principale del Viaggio, se e' nell'anagrafica; vuoto se non c'e' o non si legge. */
    private java.util.Optional<AnagraficaVettore> vettoreDi(Viaggio v) {
        return v.vettore().flatMap(c -> vettore(v.societa(), c));
    }

    private java.util.Optional<AnagraficaVettore> vettore(String societa, String codice) {
        VettoriService vs = vettori;
        if (vs == null || codice == null || codice.isBlank()) return java.util.Optional.empty();
        try {
            return vs.trova(societa, codice.trim());
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    /** Ora e ampiezza proposte da un vettore: le sue dove le indica, altrimenti quelle del file. */
    public record FinestraProposta(java.time.LocalTime ora, int ore) {
    }

    /** La finestra che il vettore indicato propone (26/12), per riempire la testata quando lo si sceglie. */
    public FinestraProposta finestraProposta(String societa, String codiceVettore) {
        var a = vettore(societa, codiceVettore);
        return new FinestraProposta(a.map(AnagraficaVettore::oraCarico).orElse(oraPredefinita),
                a.map(AnagraficaVettore::oreFinestra).orElse(oreFinestraPredefinite()));
    }

    /** Ora di carico del Viaggio: la sua, altrimenti quella proposta (vettore, file); null se nessuno la indica. */
    public java.time.LocalTime oraCarico(Viaggio v) {
        return v.oraCarico().orElseGet(() -> oraCaricoProposta(v));
    }

    /**
     * La finestra del Viaggio per il vettore: valori del Viaggio, altrimenti quelli proposti (vettore, poi file),
     * ciascuno per conto suo: "8:00-10:00"; vuota senza ora.
     */
    public String finestraCarico(Viaggio v) {
        return Viaggio.testoFinestra(oraCarico(v), v.oreFinestra().orElseGet(() -> oreFinestraProposte(v)));
    }

    /**
     * Emette la richiesta di trasporto: stessa revisione se i dati non sono cambiati dall'ultima (ristampa), altrimenti
     * la successiva; la registra sul Viaggio.
     */
    public it.eone.carico.core.stampe.DocumentiCarico.RichiestaTrasporto emettiRichiestaTrasporto(String societa,
                                                                                                   long idViaggio) {
        Viaggio v = dettaglio(societa, idViaggio);
        String impronta = it.eone.carico.core.stampe.DocumentiCarico.impronta(v, finestraCarico(v));
        Viaggio.RichiestaTrasportoEmessa prima = v.richiestaTrasporto().orElse(null);
        boolean uguale = prima != null && prima.impronta().equals(impronta);
        int revisione = prima == null ? 1 : uguale ? prima.revisione() : prima.revisione() + 1;
        java.time.LocalDateTime ora = uguale ? prima.emessaIl() : java.time.LocalDateTime.now().withNano(0);
        var richiesta = documenti().richiestaTrasporto(v, revisione, ora, finestraCarico(v));
        if (!uguale) {
            v.impostaRichiestaTrasporto(new Viaggio.RichiestaTrasportoEmessa(revisione, ora, impronta));
            viaggi.salva(v);
        }
        return richiesta;
    }

    /**
     * Il Viaggio e' cambiato dopo l'ultima richiesta di trasporto: "rev. 1 del 15/12 15:40", da rimandare al vettore.
     * Vuoto se non e' mai stata emessa o se i dati sono gli stessi.
     */
    public java.util.Optional<String> richiestaDaRimandare(Viaggio v) {
        return v.richiestaTrasporto()
                .filter(r -> !r.impronta().equals(it.eone.carico.core.stampe.DocumentiCarico.impronta(v, finestraCarico(v))))
                .map(r -> "rev. " + r.revisione() + " del "
                        + r.emessaIl().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));
    }

    /** Anagrafica dei mezzi, per la sua pagina e per la scelta del mezzo nel Viaggio. */
    public MezziService mezzi() {
        return mezzi;
    }

    /** Imballi (anche di eccezione), stime e composizione: per le schermate che li cambiano. */
    public PreparazioneCaricoService preparazione() {
        return preparazione;
    }

    /** Indirizzi dei destinatari del Viaggio (una lettura per tutto il Viaggio). */
    public Map<String, it.eone.carico.core.porte.ConnettoreSap.IndirizzoSpedizione> indirizzi(Viaggio v) {
        return preparazione.sap().indirizzi(v.bpm().stream().map(Bpm::destinatario).distinct().toList());
    }

    /** Righe del Viaggio non piu' allineate con SAP (lavorate fuori dal flusso): bloccano i passaggi in avanti. */
    public List<AllineamentoSap.Anomalia> anomalie(Viaggio v) {
        return preparazione.allineamento().verifica(v);
    }

    /** Rilegge lo stock E e riapplica la copertura alle righe modificabili; esito per riga. */
    public Map<RiferimentoSchedulazione, EsitoCopertura> aggiornaDaStock(Viaggio v) {
        return preparazione.aggiornaDaStock(v);
    }

    // ------------------------------------------------------------------ testata

    /** Dati del trasporto: modificabili fino al carico in corso (in carico li completa anche il magazzino). */
    public Viaggio aggiornaTestata(String societa, long idViaggio, Testata t) {
        Viaggio v = dettaglio(societa, idViaggio);
        if (v.stato() == StatoCarico.CHIUSO || v.stato() == StatoCarico.SPEDITO) {
            throw new TransizioneNonAmmessa("Viaggio " + idViaggio + " " + descrivi(v.stato())
                    + ": i dati del trasporto non si modificano piu'");
        }
        if (t.dataCarico() == null) {
            throw new TransizioneNonAmmessa("La data di carico e' obbligatoria");
        }
        v.impostaDataCarico(t.dataCarico());
        v.impostaVettori(vuotoANull(t.vettore()), vuotoANull(t.vettore2()));
        v.impostaMezzo(t.mezzo());
        v.impostaDatiCamion(t.datiCamion() == null ? DatiCamion.VUOTI : t.datiCamion());
        if (t.noteTrasporto() != null) {
            // testata completa (pagina del Viaggio): ora e ampiezza vuote = quelle predefinite
            v.impostaNoteTrasporto(t.noteTrasporto());
            v.impostaFinestraCarico(t.oraCarico(), t.oreFinestra());
        }
        viaggi.salva(v);
        return v;
    }

    // ------------------------------------------------------------------ composizione

    /**
     * Toglie una riga: la schedulazione torna nel cruscotto. Un BPM che resta vuoto si toglie dal Viaggio;
     * un Viaggio che resta vuoto resta (si annulla a parte, per non perdere la testata per sbaglio).
     */
    public Viaggio togliRiga(String societa, long idViaggio, long idBpm, int riga) {
        Viaggio v = dettaglio(societa, idViaggio);
        Bpm b = bpmModificabile(v, idBpm);
        boolean tolta = b.righe().removeIf(r -> r.riga() == riga);
        if (!tolta) {
            throw new TransizioneNonAmmessa("Riga " + riga + " non trovata nel BPM " + idBpm);
        }
        if (b.righe().isEmpty()) {
            v.bpm().remove(b);
        } else {
            MacchinaStati.aggiornaDaStock(b);
        }
        viaggi.salva(v);
        return v;
    }

    /** Annulla un Viaggio in composizione con i BPM non ancora in preparazione: tutte le righe tornano libere. */
    public void annulla(String societa, long idViaggio) {
        Viaggio v = dettaglio(societa, idViaggio);
        verificaInComposizione(v);
        for (Bpm b : v.bpm()) {
            if (b.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice()) {
                throw new TransizioneNonAmmessa("BPM " + b.id().orElse(null) + " gia' in preparazione (stato "
                        + b.statoPreparazione().codice() + "): retrocederlo prima di annullare il Viaggio");
            }
        }
        viaggi.elimina(societa, idViaggio);
    }

    // ------------------------------------------------------------------ stati dei BPM

    /** A/B/C: la conferma (C) blocca le righe; tornare a B le rende di nuovo modificabili. */
    public Viaggio impostaComposizione(String societa, long idViaggio, long idBpm, StatoComposizione stato) {
        Viaggio v = dettaglio(societa, idViaggio);
        verificaInComposizione(v);
        Bpm b = bpm(v, idBpm);
        if (stato == StatoComposizione.A && !b.righe().isEmpty()) {
            throw new TransizioneNonAmmessa("Lo stato A e' di un BPM senza righe");
        }
        if (b.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice()) {
            throw new TransizioneNonAmmessa("BPM " + idBpm + " in preparazione: retrocederlo prima");
        }
        b.impostaStatoComposizione(stato);
        viaggi.salva(v);
        return v;
    }

    /** 1 → 2 "BPM da preparare": parte il prelievo. */
    public Viaggio avviaPreparazione(String societa, long idViaggio, long idBpm) {
        Viaggio v = dettaglio(societa, idViaggio);
        verificaInComposizione(v);
        MacchinaStati.avviaPreparazione(bpm(v, idBpm));
        viaggi.salva(v);
        return v;
    }

    /** 2 → 3 "Prelievo terminato" (fino al 17/12 "Prelievo effettuato"). */
    public Viaggio prelievoEffettuato(String societa, long idViaggio, long idBpm) {
        Viaggio v = dettaglio(societa, idViaggio);
        verificaInComposizione(v);
        MacchinaStati.segnaPrelievoPreparato(bpm(v, idBpm));
        viaggi.salva(v);
        return v;
    }

    /** Da 2 o 3 si torna allo stato calcolato dallo stock (1 o 0), come "Mod. stato" di R/3. */
    public Viaggio retrocedi(String societa, long idViaggio, long idBpm) {
        Viaggio v = dettaglio(societa, idViaggio);
        verificaInComposizione(v);
        MacchinaStati.retrocedi(bpm(v, idBpm));
        viaggi.salva(v);
        return v;
    }

    // ------------------------------------------------------------------ sequenza delle tappe (12/12)

    /**
     * Sposta un BPM (una tappa: un destinatario, una consegna) di un posto nella sequenza del Viaggio:
     * {@code direzione} -1 verso la prima tappa, +1 verso l'ultima. La tappa 1 si scarica per prima, quindi si
     * carica per ultima. Si cambia finche' il Viaggio e' in composizione o disponibile per il carico.
     */
    public Viaggio spostaTappa(String societa, long idViaggio, long idBpm, int direzione) {
        Viaggio v = dettaglio(societa, idViaggio);
        if (!tappeModificabili(v)) {
            throw new TransizioneNonAmmessa("La sequenza delle tappe si cambia finche' il Viaggio e' in composizione"
                    + " o disponibile per il carico (stato " + v.stato() + ")");
        }
        Bpm b = bpm(v, idBpm);
        int da = v.bpm().indexOf(b);
        int a = da + Integer.signum(direzione);
        if (direzione == 0 || a < 0 || a >= v.bpm().size()) {
            return v;
        }
        java.util.Collections.swap(v.bpm(), da, a);
        viaggi.salva(v);
        return v;
    }

    /** Sequenza delle tappe modificabile: Viaggio in composizione o disponibile. */
    public static boolean tappeModificabili(Viaggio v) {
        return v.stato() == StatoCarico.IN_COMPOSIZIONE || v.stato() == StatoCarico.DISPONIBILE;
    }

    /** Numero della tappa del BPM (1 = prima a essere scaricata). */
    public static int tappa(Viaggio v, Bpm b) {
        return v.bpm().indexOf(b) + 1;
    }

    // ------------------------------------------------------------------ stati del Viaggio

    /** 4: tutti i BPM con il prelievo effettuato e senza errori. */
    public Viaggio rendiDisponibile(String societa, long idViaggio) {
        Viaggio v = dettaglio(societa, idViaggio);
        preparazione.rendiDisponibile(v);
        return v;
    }

    /** Da 4 torna in composizione (il carico non e' ancora iniziato). */
    public Viaggio riapri(String societa, long idViaggio) {
        Viaggio v = dettaglio(societa, idViaggio);
        preparazione.riapri(v);
        return v;
    }

    // ------------------------------------------------------------------ utilita'

    /** Testo dello stato del Viaggio per le schermate e i messaggi. */
    /** Il Viaggio ha consegne in SAP senza uscita merci registrata (lavoro del backoffice). */
    public static boolean uscitaMerciDaRegistrare(Viaggio v) {
        return v.bpm().stream().anyMatch(b -> b.consegna().isPresent() && !b.uscitaMerci());
    }

    /** "80000313 (UM da registrare), 80000314 (UM registrata)": le consegne del Viaggio con lo stato. */
    public static String consegne(Viaggio v) {
        return String.join(", ", v.bpm().stream().filter(b -> b.consegna().isPresent())
                .map(b -> b.consegna().get() + (b.uscitaMerci() ? " (UM registrata)" : " (UM da registrare)"))
                .toList());
    }

    public static String descrivi(StatoCarico s) {
        return switch (s) {
            case IN_COMPOSIZIONE -> "in composizione";
            case DISPONIBILE -> "4 disponibile per il carico";
            case IN_CARICO -> "5 carico in corso";
            case CHIUSO -> "6 camion chiuso";
            case SPEDITO -> "7 consegne create";
        };
    }

    /**
     * A che punto e' il Viaggio (17/12): una sola risposta. Fino al prelievo lo stato e' delle tappe (ognuna ha il suo
     * prelievo), quindi il Viaggio e' alla tappa piu' indietro, con il conto delle tappe prelevate; da "disponibile"
     * in poi e' del Viaggio (un solo camion).
     *
     * @param passo 0 composizione, 1 prelievo, 2 disponibile, 3 in carico, 4 camion chiuso, 5 consegne create
     */
    public record Avanzamento(int passo, String testo, int tappe, int tappePrelevate) implements java.io.Serializable {
    }

    public static Avanzamento avanzamento(Viaggio v) {
        List<Bpm> tappe = v.bpm().stream().filter(b -> !b.righe().isEmpty()).toList();
        int prelevate = (int) tappe.stream().filter(b -> b.statoPreparazione() == StatoPreparazione.PRELIEVO_PREPARATO).count();
        if (v.stato() == StatoCarico.IN_COMPOSIZIONE) {
            if (tappe.isEmpty()) {
                return new Avanzamento(0, "in composizione, senza righe", 0, 0);
            }
            StatoPreparazione minimo = tappe.stream().map(Bpm::statoPreparazione)
                    .min(Comparator.comparingInt(StatoPreparazione::codice)).orElseThrow();
            boolean inPrelievo = tappe.stream().anyMatch(b -> b.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice());
            String testo = descrivi(minimo) + (tappe.size() > 1 && inPrelievo
                    ? " · " + prelevate + " di " + tappe.size() + " tappe prelevate" : "");
            return new Avanzamento(inPrelievo ? 1 : 0, testo, tappe.size(), prelevate);
        }
        int passo = switch (v.stato()) {
            case DISPONIBILE -> 2;
            case IN_CARICO -> 3;
            case CHIUSO -> 4;
            default -> 5;
        };
        String testo = descrivi(v.stato());
        if (v.stato() == StatoCarico.SPEDITO) {
            boolean umDaFare = v.bpm().stream().anyMatch(b -> b.consegna().isPresent() && !b.uscitaMerci());
            testo += umDaFare ? " · UM da registrare" : " · UM registrata";
        }
        return new Avanzamento(passo, testo, tappe.size(), prelevate);
    }

    /** Testo dello stato di preparazione del BPM, come nel menu "Mod. stato" di R/3. */
    public static String descrivi(StatoPreparazione s) {
        return switch (s) {
            case INCOMPLETO -> "0 Quantita'/partite incomplete";
            case COMPLETO -> "1 Completo, preparazione possibile";
            case DA_PREPARARE -> "2 Prelievo iniziato";
            case PRELIEVO_PREPARATO -> "3 Prelievo terminato";
        };
    }

    public static String descrivi(StatoComposizione s) {
        return switch (s) {
            case A -> "A Nuovo, senza righe";
            case B -> "B Aperto, con righe";
            case C -> "C Confermato";
        };
    }

    private static Bpm bpm(Viaggio v, long idBpm) {
        return v.bpm().stream().filter(b -> b.id().map(id -> id == idBpm).orElse(false)).findFirst()
                .orElseThrow(() -> new TransizioneNonAmmessa("BPM " + idBpm + " non trovato nel Viaggio "
                        + v.id().orElse(null)));
    }

    private static Bpm bpmModificabile(Viaggio v, long idBpm) {
        verificaInComposizione(v);
        Bpm b = bpm(v, idBpm);
        if (b.statoComposizione() == StatoComposizione.C) {
            throw new TransizioneNonAmmessa("BPM " + idBpm + " confermato (C): riportarlo a B per cambiare le righe");
        }
        if (b.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice()) {
            throw new TransizioneNonAmmessa("BPM " + idBpm + " in preparazione (stato "
                    + b.statoPreparazione().codice() + "): retrocederlo allo stato 1 per cambiare le righe");
        }
        return b;
    }

    private static void verificaInComposizione(Viaggio v) {
        if (v.stato() != StatoCarico.IN_COMPOSIZIONE) {
            throw new TransizioneNonAmmessa("Viaggio " + v.id().orElse(null) + " " + descrivi(v.stato())
                    + ": riaprirlo prima di modificarlo");
        }
    }

    private static String vuotoANull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Somma delle righe del Viaggio, per elenco e dettaglio. */
    public static int righe(Viaggio v) {
        return v.bpm().stream().mapToInt(b -> b.righe().size()).sum();
    }

    /** Righe con almeno una partita proposta che copre la quantita'. */
    public static long righeCoperte(Viaggio v) {
        return v.bpm().stream().flatMap(b -> b.righe().stream()).filter(GestioneViaggiService::coperta).count();
    }

    public static boolean coperta(RigaBpm r) {
        return !r.partite().isEmpty() && r.quantitaInPartite().compareTo(r.quantita()) >= 0;
    }
}
