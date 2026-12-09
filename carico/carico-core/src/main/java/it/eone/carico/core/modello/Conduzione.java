package it.eone.carico.core.modello;

/**
 * Chi conduce il carico di un Viaggio (dal 9/12, continuita' operativa).
 * <ul>
 *   <li>{@link #FCS}: il magazzino automatico/RFID comunica i colli dalle API (normale);</li>
 *   <li>{@link #MANUALE}: l'ufficio conferma le righe dall'applicazione, quando FCS non e' disponibile.
 *       Da quel momento le API rifiutano le scritture di FCS sul Viaggio: uno solo per volta conduce.</li>
 * </ul>
 */
public enum Conduzione {
    FCS, MANUALE
}
