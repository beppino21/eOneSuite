package it.eone.carico.core.modello;

/**
 * Transizione di stato non consentita dalle regole del carico.
 */
public class TransizioneNonAmmessa extends RuntimeException {

    public TransizioneNonAmmessa(String messaggio) {
        super(messaggio);
    }
}
