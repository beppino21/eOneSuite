package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Viaggio: il camion, con uno o piu' BPM (uno per destinatario). Introdotto per il groupage.
 */
public class Viaggio {

    private Long id;
    private final String societa;
    private LocalDate dataCarico;
    private String vettore;
    private String vettore2;
    private Mezzo mezzo;
    private DatiCamion datiCamion = DatiCamion.VUOTI;
    private StatoCarico stato = StatoCarico.IN_COMPOSIZIONE;
    private Conduzione conduzione = Conduzione.FCS;
    private final List<Bpm> bpm = new ArrayList<>();
    private final List<Collo> colli = new ArrayList<>();

    public Viaggio(String societa, LocalDate dataCarico) {
        this.societa = Objects.requireNonNull(societa, "societa");
        this.dataCarico = dataCarico;
    }

    public Optional<Long> id() { return Optional.ofNullable(id); }
    public void assegnaId(long id) {
        if (this.id != null) {
            throw new IllegalStateException("Viaggio gia' identificato: " + this.id);
        }
        this.id = id;
    }

    public String societa() { return societa; }
    public Optional<LocalDate> dataCarico() { return Optional.ofNullable(dataCarico); }
    public Optional<String> vettore() { return Optional.ofNullable(vettore); }
    public Optional<String> vettore2() { return Optional.ofNullable(vettore2); }
    public Optional<Mezzo> mezzo() { return Optional.ofNullable(mezzo); }
    public DatiCamion datiCamion() { return datiCamion; }
    public StatoCarico stato() { return stato; }
    public Conduzione conduzione() { return conduzione; }
    public void impostaConduzione(Conduzione conduzione) { this.conduzione = Objects.requireNonNull(conduzione); }
    public List<Bpm> bpm() { return bpm; }
    public List<Collo> colli() { return colli; }

    public void impostaDataCarico(LocalDate data) { this.dataCarico = data; }
    public void impostaVettori(String vettore, String vettore2) { this.vettore = vettore; this.vettore2 = vettore2; }
    public void impostaMezzo(Mezzo mezzo) { this.mezzo = mezzo; }
    public void impostaDatiCamion(DatiCamion dati) { this.datiCamion = Objects.requireNonNull(dati); }

    /** Solo la macchina a stati deve chiamare questo metodo. */
    void impostaStato(StatoCarico stato) { this.stato = Objects.requireNonNull(stato); }

    /** Solo per la persistenza: ricostruisce lo stato letto dal database, senza controlli di transizione. */
    public void ripristinaStato(StatoCarico stato) { this.stato = Objects.requireNonNull(stato); }

    private LocalDate creatoIl;
    private OrdineTrasporto ordineTrasporto;
    private java.time.LocalTime oraCarico;
    private Integer oreFinestra;
    private String noteTrasporto;
    private RichiestaTrasportoEmessa richiestaTrasporto;

    /**
     * Ultima richiesta di trasporto emessa per il vettore (15/12): revisione, quando, e l'impronta dei dati del Viaggio
     * in quel momento (se i dati cambiano, la richiesta va rimandata con una revisione nuova).
     */
    public record RichiestaTrasportoEmessa(int revisione, java.time.LocalDateTime emessaIl, String impronta) {
        public RichiestaTrasportoEmessa {
            Objects.requireNonNull(emessaIl);
            Objects.requireNonNull(impronta);
        }
    }

    /**
     * Ora presunta di carico e ampiezza della finestra in ore (17/12, al posto del testo libero): sulla richiesta di
     * trasporto "8:00-10:00". Vuote = quelle predefinite del file.
     */
    public Optional<java.time.LocalTime> oraCarico() { return Optional.ofNullable(oraCarico); }
    public Optional<Integer> oreFinestra() { return Optional.ofNullable(oreFinestra); }
    public void impostaFinestraCarico(java.time.LocalTime ora, Integer ore) {
        if (ore != null && (ore < 1 || ore > 24)) {
            throw new TransizioneNonAmmessa("Ampiezza della finestra di carico: da 1 a 24 ore");
        }
        this.oraCarico = ora;
        this.oreFinestra = ore;
    }

    /** "8:00-10:00": la finestra che va al vettore; vuota senza ora. */
    public static String testoFinestra(java.time.LocalTime ora, int ore) {
        if (ora == null) return "";
        java.time.LocalTime fine = ora.plusHours(ore);
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("H:mm");
        return ora.format(f) + "-" + fine.format(f);
    }
    /** Note per il vettore: vanno solo sulla richiesta di trasporto. */
    public Optional<String> noteTrasporto() { return Optional.ofNullable(noteTrasporto); }
    public Optional<RichiestaTrasportoEmessa> richiestaTrasporto() { return Optional.ofNullable(richiestaTrasporto); }
    public void impostaNoteTrasporto(String v) { this.noteTrasporto = v == null || v.isBlank() ? null : v.strip(); }
    public void impostaRichiestaTrasporto(RichiestaTrasportoEmessa r) { this.richiestaTrasporto = r; }

    /** Ordine di trasporto in SAP (15/12); vuoto finche' non si crea. */
    public java.util.Optional<OrdineTrasporto> ordineTrasporto() { return java.util.Optional.ofNullable(ordineTrasporto); }
    public void impostaOrdineTrasporto(OrdineTrasporto ot) { this.ordineTrasporto = ot; }

    /**
     * Il Viaggio ha consegne e l'ordine di trasporto manca o e' rimasto a meta': va creato o completato (o, se nessuna
     * consegna ha l'unita' di trasporto, va dichiarato "non previsto" ripremendo il pulsante).
     */
    public boolean ordineTrasportoDaCreare() {
        boolean conConsegne = bpm.stream().anyMatch(b -> b.consegna().isPresent());
        return conConsegne && (ordineTrasporto == null || ordineTrasporto.esito() == OrdineTrasporto.Esito.IN_CORSO);
    }
    /** Giorno di creazione (dal database); vuoto per un Viaggio non ancora salvato. */
    public Optional<LocalDate> creatoIl() { return Optional.ofNullable(creatoIl); }
    public void ripristinaCreatoIl(LocalDate giorno) { this.creatoIl = giorno; }

    public StimaCarico stimaTotale() {
        return bpm.stream().map(Bpm::stimaTotale).reduce(StimaCarico.VUOTA, StimaCarico::piu);
    }

    /** Peso lordo effettivo: somma dei pesi dei colli comunicati dal magazzino. */
    public BigDecimal pesoEffettivoKg() {
        return colli.stream().map(Collo::pesoLordoKg).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
