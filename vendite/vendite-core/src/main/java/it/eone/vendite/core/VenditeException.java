package it.eone.vendite.core;

/** Errore di regola del modulo Vendite, con un messaggio da mostrare all'utente. */
public class VenditeException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public VenditeException(String message) {
        super(message);
    }

    public VenditeException(String message, Throwable cause) {
        super(message, cause);
    }
}
