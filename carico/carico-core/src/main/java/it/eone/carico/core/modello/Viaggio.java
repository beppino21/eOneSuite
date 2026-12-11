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
