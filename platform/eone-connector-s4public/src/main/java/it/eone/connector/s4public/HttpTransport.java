package it.eone.connector.s4public;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Trasporto reale: java.net.http, Basic Auth con l'utente di comunicazione, cookie di sessione
 * (necessari perche' il token CSRF valga per le scritture successive), nessun redirect.
 */
public final class HttpTransport implements Transport {

    private final HttpClient http;
    private final String authorization;
    private final Duration timeout;

    public HttpTransport(String user, String password, Duration timeout) {
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .cookieHandler(new CookieManager())
                .build();
        this.authorization = "Basic " + Base64.getEncoder()
                .encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public Response send(Request rq) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(rq.url()))
                .timeout(timeout)
                .header("Authorization", authorization);
        for (Map.Entry<String, String> h : rq.headers().entrySet()) {
            b.header(h.getKey(), h.getValue());
        }
        HttpRequest.BodyPublisher body = rq.body() == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(rq.body(), StandardCharsets.UTF_8);
        b.method(rq.method(), body);
        try {
            HttpResponse<String> rs = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(rs.statusCode(), rs.headers().map(), rs.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrotto", e);
        }
    }
}
