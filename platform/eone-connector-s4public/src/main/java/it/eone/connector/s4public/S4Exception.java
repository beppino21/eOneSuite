package it.eone.connector.s4public;

/**
 * Errore di una LETTURA dal tenant. Le scritture non lanciano: restituiscono un {@link WriteResult}.
 */
public class S4Exception extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** 404: il documento non esiste (non e' un errore di collegamento). */
        NOT_FOUND,
        /** 401: utente o password di comunicazione errati. */
        UNAUTHORIZED,
        /** 403: manca l'autorizzazione (communication arrangement, scenario). */
        FORBIDDEN,
        /** altro 4xx: richiesta sbagliata (campo inesistente, filtro non valido...). */
        BAD_REQUEST,
        /** 5xx: errore del servizio. */
        SERVER_ERROR,
        /** rete, timeout. */
        UNREACHABLE,
        /** risposta non JSON. */
        INVALID_RESPONSE
    }

    private final Kind kind;
    private final int status;

    public S4Exception(Kind kind, int status, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.status = status;
    }

    public Kind kind() {
        return kind;
    }

    /** Stato HTTP, 0 se la risposta non e' arrivata. */
    public int status() {
        return status;
    }

    public boolean notFound() {
        return kind == Kind.NOT_FOUND;
    }
}
