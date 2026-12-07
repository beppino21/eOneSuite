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
    /**
     * C'e' stock E per la posizione ma non basta: schedulazione coperta in parte.
     * Nessuna proposta: si aspetta un versamento o si adatta la quantita' (7/12, ordine 638: 190 kg su 200).
     */
    PARZIALE,
    /** Nessuno stock E disponibile per la posizione. */
    SCOPERTA
}
