package it.eone.connector.s4public;

import java.util.Map;

/**
 * Esito di una scrittura (POST, PATCH, azione), nella stessa forma degli handler eWF (OK / KO / UNKNOWN).
 *
 * <ul>
 *   <li>{@link Outcome#DONE}: SAP ha eseguito (2xx).</li>
 *   <li>{@link Outcome#REJECTED}: SAP ha risposto di no (4xx): niente e' cambiato, il messaggio spiega perche'.
 *       {@link #conflict()} e' vero per 412 (il documento e' cambiato dopo la lettura: rileggere e riprovare).</li>
 *   <li>{@link Outcome#UNCERTAIN}: nessuna risposta (rete, timeout) o errore del servizio (5xx): l'operazione
 *       potrebbe essere avvenuta. <b>Non va mai trattata come "non fatta"</b>: prima di ripetere si verifica
 *       in SAP (per esempio cercando per id esterno).</li>
 * </ul>
 */
public record WriteResult(Outcome outcome, int status, String message, Map<String, Object> data, String etag) {

    public enum Outcome { DONE, REJECTED, UNCERTAIN }

    public WriteResult {
        data = data == null ? Map.of() : data;
    }

    public boolean done() {
        return outcome == Outcome.DONE;
    }

    public boolean conflict() {
        return outcome == Outcome.REJECTED && status == 412;
    }

    static WriteResult done(int status, Map<String, Object> data, String etag) {
        return new WriteResult(Outcome.DONE, status, "", data, etag);
    }

    static WriteResult rejected(int status, String message) {
        return new WriteResult(Outcome.REJECTED, status, message, null, null);
    }

    static WriteResult uncertain(int status, String message) {
        return new WriteResult(Outcome.UNCERTAIN, status, message, null, null);
    }
}
