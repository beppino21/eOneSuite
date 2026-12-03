package it.eone.connector.s4public;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Il trasporto HTTP verso il tenant, separato perche' nei test (R24) si sostituisce con risposte salvate
 * ({@link RecordedTransport}). L'implementazione reale e' {@link HttpTransport}.
 *
 * Un IOException significa "non so cosa sia successo" (rete, timeout): per una scrittura l'esito e' INCERTO.
 */
@FunctionalInterface
public interface Transport {

    Response send(Request request) throws IOException;

    record Request(String method, String url, Map<String, String> headers, String body) {
        public Request {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }
    }

    record Response(int status, Map<String, List<String>> headers, String body) {
        public Response {
            headers = headers == null ? Map.of() : headers;
            body = body == null ? "" : body;
        }

        /** Intestazione senza distinzione tra maiuscole e minuscole. */
        public Optional<String> header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) {
                    return Optional.of(e.getValue().get(0));
                }
            }
            return Optional.empty();
        }
    }
}
