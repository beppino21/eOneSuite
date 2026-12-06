package it.eone.carico.core.regole;

/**
 * Esito della copertura di una schedulazione con lo stock E della sua posizione d'ordine.
 */
public enum EsitoCopertura {
    /** Una sola partita copre la schedulazione: e' la proposta. */
    COPERTA,
    /**
     * Nessuna partita da sola copre la schedulazione, ma piu' partite insieme si'.
     * Nessuna proposta automatica: l'operatore valuta (o si adattano le schedulazioni).
     */
    ATTENZIONE_PIU_PARTITE,
    /** Lo stock E disponibile non basta: schedulazione scoperta (in tutto o in parte). */
    SCOPERTA
}
