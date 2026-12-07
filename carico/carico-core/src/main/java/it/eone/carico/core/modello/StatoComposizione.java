package it.eone.carico.core.modello;

/**
 * Stato di composizione del BPM (cruscotto 1 di R/3, ZFCS_BPM1), dal Manuale_cruscotti_BPM_V3.
 * In R/3 solo un BPM confermato (C) compare nel cruscotto 2; per cambiarne le righe si torna a B.
 */
public enum StatoComposizione {
    /** BPM nuovo, senza posizioni. */
    A,
    /** BPM aperto, con posizioni assegnate: le righe si possono aggiungere e togliere. */
    B,
    /** BPM confermato: righe bloccate, si procede con prelievo e carico. */
    C
}
