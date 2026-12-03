package it.eone.carico.core.persistenza;

/**
 * Errore di persistenza (incapsula SQLException).
 */
public class PersistenzaException extends RuntimeException {

    public PersistenzaException(String messaggio, Throwable causa) {
        super(messaggio, causa);
    }
}
