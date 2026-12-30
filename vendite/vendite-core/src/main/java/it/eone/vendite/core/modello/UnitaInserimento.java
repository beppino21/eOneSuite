package it.eone.vendite.core.modello;

/**
 * Unita' in cui l'utente scrive la quantita'. Si ordina sempre nell'unita' di base del materiale; colli e supporti
 * si convertono con la confezione (Vendite - Impostazione, cap. 5). Pezzi e altre unita' di settore stanno nel
 * verticale (S13).
 */
public enum UnitaInserimento {
    /** Unita' di base del materiale (kg, m2, metri lineari, pezzi...). */
    BASE,
    /** Collo: sacco, scatola, fusto... */
    COLLO,
    /** Supporto: bancale. */
    SUPPORTO
}
