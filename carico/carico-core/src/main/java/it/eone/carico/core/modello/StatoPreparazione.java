package it.eone.carico.core.modello;

/**
 * Stato di preparazione del BPM (livello destinatario), stati 0-3 come in R/3.
 * Dallo stato 4 in poi lo stato appartiene al {@link Viaggio} ({@link StatoCarico}).
 */
public enum StatoPreparazione {

    /** Quantita' o partite non complete in stock su ordine cliente (stock E). Impostato dal sistema. */
    INCOMPLETO(0),
    /** Quantita' e partite complete in stock E. Impostato dal sistema. */
    COMPLETO(1),
    /** "BPM da preparare": l'ufficio spedizioni ha avviato il prelievo (in R/3 il bottone "2.Preparare il prelievo"). */
    DA_PREPARARE(2),
    /** "Prelievo terminato" (prima "Prelievo effettuato"): i pallet sono in zona uscita merci. Impostato dall'utente spedizioni. */
    PRELIEVO_PREPARATO(3);

    private final int codice;

    StatoPreparazione(int codice) {
        this.codice = codice;
    }

    public int codice() {
        return codice;
    }

    public static StatoPreparazione daCodice(int codice) {
        for (StatoPreparazione s : values()) {
            if (s.codice == codice) {
                return s;
            }
        }
        throw new IllegalArgumentException("Stato preparazione sconosciuto: " + codice);
    }
}
