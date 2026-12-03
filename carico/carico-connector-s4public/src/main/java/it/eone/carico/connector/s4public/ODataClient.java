package it.eone.carico.connector.s4public;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Client OData minimale per S/4HANA Cloud (V2 e V4) con utente di comunicazione in basic auth.
 *
 * <p>Gestisce: token CSRF (fetch al primo POST/PATCH e rinnovo su 403), cookie di sessione,
 * ETag/If-Match sulle modifiche, lettura dei numeri come BigDecimal.</p>
 *
 * <p>Thread-safe per le letture; le scritture sincronizzano il token CSRF.</p>
 */
public class ODataClient {

    private final String baseUrl;
    private final String authorization;
    private final HttpClient http;
    private final ObjectMapper json;
    private volatile String csrfToken;

    /**
     * @param baseUrl es. {@code https://my000000-api.s4hana.cloud.sap} (senza slash finale)
     */
    public ODataClient(String baseUrl, String utente, String password) {
        this.baseUrl = Objects.requireNonNull(baseUrl).replaceAll("/+$", "");
        this.authorization = "Basic " + Base64.getEncoder()
                .encodeToString((utente + ":" + password).getBytes(StandardCharsets.UTF_8));
        this.http = HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        this.json = new ObjectMapper()
                .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    public ObjectMapper json() {
        return json;
    }

    // ------------------------------------------------------------------ lettura

    /** GET; restituisce il JSON completo. */
    public Risposta get(String percorso) {
        HttpRequest req = base(percorso).GET().build();
        return invia(req);
    }

    /** GET di una collezione: gestisce sia V4 ({@code value}) sia V2 ({@code d.results}). */
    public List<JsonNode> getCollezione(String percorso) {
        JsonNode corpo = get(percorso).corpo();
        JsonNode righe = corpo.has("value") ? corpo.get("value") : corpo.path("d").path("results");
        List<JsonNode> out = new ArrayList<>();
        if (righe instanceof ArrayNode a) {
            a.forEach(out::add);
        }
        return out;
    }

    // ------------------------------------------------------------------ scrittura

    public Risposta post(String percorso, Object corpo) {
        return scrivi("POST", percorso, corpo, null);
    }

    /** PATCH con If-Match obbligatorio (le API RAP rispondono 428 senza). */
    public Risposta patch(String percorso, String etag, Object corpo) {
        return scrivi("PATCH", percorso, corpo, Objects.requireNonNull(etag, "etag"));
    }

    /** Azione OData V4 legata a un'entita' (POST con If-Match). */
    public Risposta azione(String percorso, String etag, Object corpo) {
        return scrivi("POST", percorso, corpo, etag);
    }

    private Risposta scrivi(String metodo, String percorso, Object corpo, String etag) {
        for (int tentativo = 0; tentativo < 2; tentativo++) {
            String token = tokenCsrf(percorso, tentativo > 0);
            HttpRequest.Builder b = base(percorso)
                    .header("Content-Type", "application/json")
                    .header("x-csrf-token", token)
                    .method(metodo, HttpRequest.BodyPublishers.ofString(serializza(corpo)));
            if (etag != null) {
                b.header("If-Match", etag);
            }
            Risposta r = inviaSenzaControllo(b.build());
            if (r.stato() == 403 && "required".equalsIgnoreCase(r.header("x-csrf-token"))) {
                continue; // token scaduto: rinnovo e ritento una volta
            }
            return r.verifica();
        }
        throw new ODataException(403, "Token CSRF rifiutato due volte", "");
    }

    private synchronized String tokenCsrf(String percorso, boolean rinnova) {
        if (csrfToken == null || rinnova) {
            // il token si chiede al servizio stesso: radice del percorso fino a /<versione>/
            HttpRequest req = base(radiceServizio(percorso)).header("x-csrf-token", "fetch").GET().build();
            Risposta r = inviaSenzaControllo(req);
            csrfToken = r.header("x-csrf-token");
            if (csrfToken == null) {
                throw new ODataException(r.stato(), "Token CSRF non ricevuto", r.testo());
            }
        }
        return csrfToken;
    }

    static String radiceServizio(String percorso) {
        String p = percorso.split("\\?")[0];
        int i = p.indexOf("/0001/");
        if (i >= 0) {
            return p.substring(0, i + 6); // V4: .../srvd_a2x/sap/<servizio>/0001/
        }
        // V2: .../API_xxx_SRV/ oppure .../API_xxx_SRV;v=0002/
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*?_SRV(;v=\\d+)?/)").matcher(p);
        if (m.find()) {
            return m.group(1);
        }
        // custom business object: .../YY1_xxx_CDS/
        int k = p.indexOf("_CDS/");
        return k >= 0 ? p.substring(0, k + 5) : p;
    }

    // ------------------------------------------------------------------ infrastruttura

    private HttpRequest.Builder base(String percorso) {
        return HttpRequest.newBuilder(URI.create(baseUrl + percorso))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", authorization)
                .header("Accept", "application/json");
    }

    private Risposta invia(HttpRequest req) {
        return inviaSenzaControllo(req).verifica();
    }

    private Risposta inviaSenzaControllo(HttpRequest req) {
        try {
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Risposta(r, json);
        } catch (IOException e) {
            throw new ODataException(0, "Errore di rete verso " + req.uri(), e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ODataException(0, "Chiamata interrotta", "");
        }
    }

    private String serializza(Object corpo) {
        try {
            return corpo == null ? "{}" : corpo instanceof String s ? s : json.writeValueAsString(corpo);
        } catch (IOException e) {
            throw new IllegalArgumentException("Corpo non serializzabile", e);
        }
    }

    /** Valore stringa da usare in un $filter, con apici raddoppiati. */
    public static String lit(String valore) {
        return "'" + valore.replace("'", "''") + "'";
    }

    public static String enc(String testo) {
        return URLEncoder.encode(testo, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** TM restituisce float tipo 780000.0000000195: si arrotonda a 3 decimali. */
    public static BigDecimal decimale(JsonNode n) {
        if (n == null || n.isNull() || n.asText().isEmpty()) {
            return null;
        }
        return new BigDecimal(n.asText()).setScale(3, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ risposta

    public static final class Risposta {
        private final HttpResponse<String> r;
        private final ObjectMapper json;

        Risposta(HttpResponse<String> r, ObjectMapper json) {
            this.r = r;
            this.json = json;
        }

        public int stato() {
            return r.statusCode();
        }

        public String testo() {
            return r.body();
        }

        public String header(String nome) {
            return r.headers().firstValue(nome).orElse(null);
        }

        public String etag() {
            String e = header("ETag");
            if (e == null && !testo().isBlank()) {
                JsonNode c = corpo();
                e = c.has("@odata.etag") ? c.get("@odata.etag").asText()
                        : c.path("d").path("__metadata").path("etag").asText(null);
            }
            return e;
        }

        public JsonNode corpo() {
            try {
                return testo().isBlank() ? json.createObjectNode() : json.readTree(testo());
            } catch (IOException e) {
                throw new ODataException(stato(), "Risposta non JSON", testo());
            }
        }

        Risposta verifica() {
            if (stato() >= 400) {
                throw new ODataException(stato(), "Errore OData " + stato() + " su " + r.uri(), testo());
            }
            return this;
        }
    }
}
