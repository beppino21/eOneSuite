package it.eone.carico.core.modello;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Buono di Prelievo Materiale: la parte del carico per un solo destinatario (ex ZFCS_BPMK).
 */
public class Bpm {

    private Long id;
    private final String societa;
    private final String committente;
    private final String destinatario;
    private Long idViaggio;
    private StatoComposizione statoComposizione = StatoComposizione.A;
    private StatoPreparazione statoPreparazione = StatoPreparazione.INCOMPLETO;
    private String nota1;
    private String nota2;
    private String consegna;
    private boolean uscitaMerci;
    private final List<RigaBpm> righe = new ArrayList<>();

    public Bpm(String societa, String committente, String destinatario) {
        this.societa = Objects.requireNonNull(societa, "societa");
        this.committente = Objects.requireNonNull(committente, "committente");
        this.destinatario = Objects.requireNonNull(destinatario, "destinatario");
    }

    public Optional<Long> id() { return Optional.ofNullable(id); }
    public void assegnaId(long id) {
        if (this.id != null) {
            throw new IllegalStateException("BPM gia' identificato: " + this.id);
        }
        this.id = id;
    }

    public String societa() { return societa; }
    public String committente() { return committente; }
    public String destinatario() { return destinatario; }
    public Optional<Long> idViaggio() { return Optional.ofNullable(idViaggio); }
    public StatoComposizione statoComposizione() { return statoComposizione; }
    public StatoPreparazione statoPreparazione() { return statoPreparazione; }
    public Optional<String> nota1() { return Optional.ofNullable(nota1); }
    public Optional<String> nota2() { return Optional.ofNullable(nota2); }
    public List<RigaBpm> righe() { return righe; }
    /** Consegna SAP creata alla spedizione (vuota prima). */
    public Optional<String> consegna() { return Optional.ofNullable(consegna); }
    /** Vero quando in SAP e' registrata l'uscita merci della consegna. */
    public boolean uscitaMerci() { return uscitaMerci; }

    /** Annota la consegna creata in SAP: se la spedizione si interrompe, non la si ricrea. */
    public void registraConsegna(String numero) {
        if (consegna != null && !consegna.equals(numero)) {
            throw new IllegalStateException("BPM " + id + " ha gia' la consegna " + consegna);
        }
        this.consegna = Objects.requireNonNull(numero, "consegna");
    }

    public void registraUscitaMerci() {
        if (consegna == null) {
            throw new IllegalStateException("Uscita merci senza consegna sul BPM " + id);
        }
        this.uscitaMerci = true;
    }

    /** La consegna e' stata cancellata in SAP: il BPM torna senza consegna. */
    public void dimenticaConsegna() {
        this.consegna = null;
        this.uscitaMerci = false;
    }

    /** Solo per la persistenza. */
    public void ripristinaConsegna(String consegna, boolean uscitaMerci) {
        this.consegna = consegna;
        this.uscitaMerci = uscitaMerci;
    }

    public void assegnaViaggio(Long idViaggio) { this.idViaggio = idViaggio; }
    public void impostaStatoComposizione(StatoComposizione stato) { this.statoComposizione = Objects.requireNonNull(stato); }
    public void impostaNote(String nota1, String nota2) { this.nota1 = nota1; this.nota2 = nota2; }

    /** Solo la macchina a stati deve chiamare questo metodo. */
    void impostaStatoPreparazione(StatoPreparazione stato) {
        this.statoPreparazione = Objects.requireNonNull(stato);
    }

    /** Solo per la persistenza: ricostruisce lo stato letto dal database, senza controlli di transizione. */
    public void ripristinaStatoPreparazione(StatoPreparazione stato) {
        this.statoPreparazione = Objects.requireNonNull(stato);
    }

    public int prossimaRiga() {
        return righe.stream().mapToInt(RigaBpm::riga).max().orElse(0) + 10;
    }

    /** Vero se almeno una riga e' in errore (es. imballo mancante). */
    public boolean inErrore() {
        return righe.stream().anyMatch(RigaBpm::inErrore);
    }

    /** Somma delle stime delle righe. */
    public StimaCarico stimaTotale() {
        return righe.stream()
                .map(r -> r.stima().orElse(null))
                .filter(Objects::nonNull)
                .reduce(StimaCarico.VUOTA, StimaCarico::piu);
    }
}
