package it.eone.connector.s4public;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Trasporto finto per i test (R24): risponde con regole "metodo + pezzo di URL -> risposta",
 * tipicamente JSON reali salvati dal tenant di sviluppo, e registra le richieste ricevute.
 *
 * <pre>
 *   RecordedTransport t = new RecordedTransport()
 *       .on("GET", "PurchaseOrder('4500000190')", 200, RecordedTransport.resource("/po_4500000190_03.json"))
 *       .csrf("token-1");
 *   S4System s4 = new S4System("TEST", "https://x", t);
 * </pre>
 * Le regole si valutano nell'ordine di inserimento; la prima che corrisponde risponde.
 */
public final class RecordedTransport implements Transport {

    private record Rule(Predicate<Request> match, Response response, boolean networkError) {
    }

    private final List<Rule> rules = new ArrayList<>();
    private final List<Request> received = new ArrayList<>();

    /** Risposta per metodo e pezzo di URL. */
    public RecordedTransport on(String method, String urlContains, int status, String body) {
        return on(method, urlContains, status, body, Map.of());
    }

    public RecordedTransport on(String method, String urlContains, int status, String body,
                                Map<String, String> headers) {
        Map<String, List<String>> h = new java.util.LinkedHashMap<>();
        headers.forEach((k, v) -> h.put(k, List.of(v)));
        rules.add(new Rule(rq -> rq.method().equals(method) && rq.url().contains(urlContains),
                new Response(status, h, body), false));
        return this;
    }

    /** Risposte diverse alle chiamate successive (l'ultima si ripete): per lo stato prima e dopo una scrittura. */
    public RecordedTransport onInOrdine(String method, String urlContains, int status, String... bodies) {
        sequenze.add(new Sequenza(method, urlContains, status, bodies));
        return this;
    }

    private record Sequenza(String method, String urlContains, int status, String[] bodies) {
    }

    private final List<Sequenza> sequenze = new ArrayList<>();
    private final Map<Sequenza, Integer> usate = new java.util.HashMap<>();

    /** Simula la caduta della rete per metodo e pezzo di URL (es. per provare l'esito INCERTO). */
    public RecordedTransport networkErrorOn(String method, String urlContains) {
        rules.add(new Rule(rq -> rq.method().equals(method) && rq.url().contains(urlContains), null, true));
        return this;
    }

    /** Risponde a qualsiasi richiesta di token CSRF con il token indicato. */
    public RecordedTransport csrf(String token) {
        rules.add(0, new Rule(rq -> "fetch".equalsIgnoreCase(rq.headers().getOrDefault("x-csrf-token", "")),
                new Response(200, Map.of("x-csrf-token", List.of(token)), "{}"), false));
        return this;
    }

    @Override
    public Response send(Request request) throws IOException {
        received.add(request);
        for (Sequenza q : sequenze) {
            if (request.method().equals(q.method()) && request.url().contains(q.urlContains())) {
                int i = usate.merge(q, 1, Integer::sum) - 1;
                return new Response(q.status(), Map.of(), q.bodies()[Math.min(i, q.bodies().length - 1)]);
            }
        }
        for (Rule r : rules) {
            if (r.match().test(request)) {
                if (r.networkError()) throw new IOException("rete simulata non disponibile");
                return r.response();
            }
        }
        return new Response(404, Map.of(), "{\"error\":{\"code\":\"TEST\",\"message\":\"nessuna regola per "
                + request.method() + " " + request.url() + "\"}}");
    }

    /** Richieste ricevute, nell'ordine (per verificare intestazioni e corpo). */
    public List<Request> received() {
        return List.copyOf(received);
    }

    /** Legge un file JSON dal classpath dei test. */
    public static String resource(String path) {
        try (InputStream in = RecordedTransport.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalArgumentException("Risorsa di test non trovata: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
