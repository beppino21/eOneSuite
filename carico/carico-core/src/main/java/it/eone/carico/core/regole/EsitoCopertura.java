package it.eone.carico.core.regole;

/**
 * Esito della copertura di una schedulazione con lo stock E della sua posizione d'ordine.
 */
public enum EsitoCopertura {
    /** La schedulazione e' coperta: da una partita o, se nessuna basta da sola, dal minor numero di partite (17/12). */
    COPERTA,
    /**
     * Nessuna partita da sola copre la schedulazione, ma piu' partite insieme si'.
     * Dal 17/12 il calcolo non lo produce piu' (propone la combinazione e dice COPERTA): resta per i dati esterni.
     */
    ATTENZIONE_PIU_PARTITE,
    /**
     * C'e' stock E per la posizione ma non basta: schedulazione coperta in parte.
     * Nessuna proposta: si aspetta un versamento o si adatta la quantita' (7/12, ordine 638: 190 kg su 200).
     */
    PARZIALE,
    /** Nessuno stock E disponibile per la posizione. */
    SCOPERTA
}
