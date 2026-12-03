package it.eone.carico.core.modello;

/**
 * Stato del Viaggio (livello camion). Gli stati 4-7 riprendono quelli di R/3;
 * IN_COMPOSIZIONE e' lo stato iniziale del Viaggio mentre i suoi BPM si preparano.
 */
public enum StatoCarico {

    /** Viaggio in composizione: i BPM sono negli stati 0-3. */
    IN_COMPOSIZIONE(-1),
    /** Disponibile per il carico: tutti i BPM allo stato 3 e senza errori. */
    DISPONIBILE(4),
    /** Carico in corso (inizio carico dal magazzino). */
    IN_CARICO(5),
    /** Camion chiuso: colli e pesi effettivi registrati. */
    CHIUSO(6),
    /** Consegne create e uscita merci registrata. */
    SPEDITO(7);

    private final int codice;

    StatoCarico(int codice) {
        this.codice = codice;
    }

    public int codice() {
        return codice;
    }

    public static StatoCarico daCodice(int codice) {
        for (StatoCarico s : values()) {
            if (s.codice == codice) {
                return s;
            }
        }
        throw new IllegalArgumentException("Stato carico sconosciuto: " + codice);
    }
}
