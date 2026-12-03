package it.eone.carico.connector.s4public;

/**
 * Errore di una chiamata OData, con stato HTTP e corpo della risposta SAP (per il registro e la UI).
 */
public class ODataException extends RuntimeException {

    private final int stato;
    private final String corpo;

    public ODataException(int stato, String messaggio, String corpo) {
        super(messaggio + (corpo == null || corpo.isBlank() ? "" : " - " + abbrevia(corpo)));
        this.stato = stato;
        this.corpo = corpo;
    }

    public int stato() {
        return stato;
    }

    public String corpo() {
        return corpo;
    }

    /** 412: ETag superato (qualcuno ha modificato il documento nel frattempo). */
    public boolean conflittoConcorrenza() {
        return stato == 412;
    }

    private static String abbrevia(String s) {
        return s.length() > 500 ? s.substring(0, 500) + "..." : s;
    }
}
