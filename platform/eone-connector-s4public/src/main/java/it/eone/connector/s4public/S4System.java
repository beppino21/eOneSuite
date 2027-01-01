package it.eone.connector.s4public;

import it.eone.connect.json.Json;
import it.eone.connect.json.JsonWriter;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un tenant S/4HANA Cloud Public raggiunto con un utente di comunicazione (Basic Auth), via OData V2 e V4.
 *
 * <p>Parte comune per tutti i moduli della suite (R11): collegamento, autenticazione, letture, scritture con
 * CSRF ed ETag, errori leggibili. Le operazioni di dominio (OdA, ordini, consegne, Freight Order...) stanno
 * nei connettori dei moduli, che usano questa classe.</p>
 *
 * <p>Configurazione da variabili d'ambiente (R16), con il nome del sistema al posto di NOME:</p>
 * <pre>
 *   EONE_S4_NOME_URL     es. https://my434383-api.s4hana.cloud.sap
 *   EONE_S4_NOME_USER    utente di comunicazione
 *   EONE_S4_NOME_PASSWD  password: solo variabile d'ambiente, mai in file, WAR o Git
 * </pre>
 * Per la migrazione di eWF sono accettate anche le vecchie EWF_S4_NOME_*, se le nuove mancano.
 */
public final class S4System {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final String name;
    private final String baseUrl;
    private final Transport transport;
    private final Map<String, String> csrfPerService = new LinkedHashMap<>();
    private final String language;

    public S4System(String name, String baseUrl, Transport transport) {
        this(name, baseUrl, transport, null);
    }

    /**
     * @param language lingua di collegamento ({@code sap-language}, es. {@code IT}); null = quella dell'utente di
     *                 comunicazione. Serve quando la configurazione ha testi solo in una lingua: l'API ordini di
     *                 vendita rifiuta una condizione senza descrizione nella lingua di collegamento (spike 4,
     *                 T685T). Rende anche i messaggi di errore di SAP nella lingua degli utenti.
     */
    public S4System(String name, String baseUrl, Transport transport, String language) {
        this.name = Objects.requireNonNull(name, "name");
        this.baseUrl = stripSlash(Objects.requireNonNull(baseUrl, "baseUrl"));
        this.transport = Objects.requireNonNull(transport, "transport");
        this.language = language == null || language.isBlank() ? null : language.trim().toUpperCase();
        if (this.language != null && !this.language.matches("[A-Z0-9]{1,2}")) {
            throw new IllegalArgumentException("Lingua SAP non valida per " + name + ": " + language);
        }
    }

    /** Sistema configurato da variabili d'ambiente (lookup = System::getenv, o la configurazione dell'applicazione). */
    public static S4System fromEnv(String name, Function<String, String> lookup) {
        String url = env(lookup, name, "URL");
        String user = env(lookup, name, "USER");
        String pwd = env(lookup, name, "PASSWD");
        return new S4System(name, url, new HttpTransport(user, pwd, TIMEOUT), facoltativa(lookup, name, "LANGUAGE"));
    }

    private static String facoltativa(Function<String, String> lookup, String name, String what) {
        String v = lookup.apply("EONE_S4_" + name.toUpperCase() + "_" + what);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String env(Function<String, String> lookup, String name, String what) {
        String nuovo = "EONE_S4_" + name.toUpperCase() + "_" + what;
        String v = lookup.apply(nuovo);
        if (v == null || v.isBlank()) {
            v = lookup.apply("EWF_S4_" + name.toUpperCase() + "_" + what);   // nome usato da eWF fino alla migrazione
        }
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Variabile " + nuovo + " non impostata");
        }
        return v.trim();
    }

    public String name() {
        return name;
    }

    public String baseUrl() {
        return baseUrl;
    }

    /** Lingua di collegamento, o null se si usa quella dell'utente di comunicazione. */
    public String language() {
        return language;
    }

    /** URL completo, con {@code sap-language} se configurata e non gia' presente. */
    String url(String path) {
        String u = baseUrl + path;
        if (language == null || u.contains("sap-language=")) return u;
        return u + (u.contains("?") ? "&" : "?") + "sap-language=" + language;
    }

    // ================================================================== letture

    /** GET relativa alla base (percorso che inizia con /sap/opu/...): risposta JSON come oggetto. */
    public Map<String, Object> getJson(String path) {
        return read(path).data();
    }

    /** GET con l'ETag del documento (serve per la PATCH o l'azione successiva). */
    public Entity read(String path) {
        Transport.Response rs = sendRead(path);
        Map<String, Object> data = parse(rs.body());
        return new Entity(unwrapV2(data), etagOf(rs, data));
    }

    /** GET di una collezione: V4 ({@code value}) o V2 ({@code d.results}). */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getCollection(String path) {
        List<Map<String, Object>> out = new ArrayList<>();
        String pagina = path;
        for (int n = 0; pagina != null; n++) {
            if (n == MAX_PAGINE) {
                throw new S4Exception(S4Exception.Kind.INVALID_RESPONSE, 0, "S/4 " + name + ": oltre " + MAX_PAGINE
                        + " pagine per " + path + " - restringere la selezione", null);
            }
            Map<String, Object> data = parse(sendRead(pagina).body());
            Object rows = data.get("value");
            Object next = data.get("@odata.nextLink");
            if (data.get("d") instanceof Map<?, ?> d) {
                if (rows == null) rows = ((Map<String, Object>) d).get("results");
                if (next == null) next = ((Map<String, Object>) d).get("__next");
            }
            if (rows instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
                }
            }
            pagina = next instanceof String s && !s.isBlank() ? paginaSuccessiva(pagina, s) : null;
        }
        return out;
    }

    /** Limite di sicurezza alle pagine di una lettura: oltre, la selezione e' sbagliata o troppo ampia. */
    static final int MAX_PAGINE = 200;

    /**
     * Pagina successiva indicata dal servizio (paginazione lato server: {@code __next} in V2,
     * {@code @odata.nextLink} in V4). Puo' essere assoluta o relativa alla raccolta letta: diventa un percorso
     * relativo a questo sistema. Senza questo si perderebbero in silenzio le righe oltre la prima pagina.
     */
    String paginaSuccessiva(String corrente, String next) {
        String p;
        if (next.startsWith("http://") || next.startsWith("https://")) {
            java.net.URI u = java.net.URI.create(next);
            p = u.getRawPath() + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
        } else if (next.startsWith("/")) {
            p = next;
        } else {
            String base = corrente.contains("?") ? corrente.substring(0, corrente.indexOf('?')) : corrente;
            p = base.substring(0, base.lastIndexOf('/') + 1) + next;
        }
        return p.contains("$format=") || p.contains("%24format=") ? p : p + (p.contains("?") ? "&" : "?") + "$format=json";
    }

    /** Documento letto con il suo ETag (null se il servizio non lo fornisce). */
    public record Entity(Map<String, Object> data, String etag) {
    }

    private Transport.Response sendRead(String path) {
        Transport.Response rs;
        try {
            rs = transport.send(new Transport.Request("GET", url(path), Map.of("Accept", "application/json"), null));
        } catch (IOException e) {
            throw new S4Exception(S4Exception.Kind.UNREACHABLE, 0,
                    "S/4 " + name + " non raggiungibile: " + e.getMessage(), e);
        }
        int st = rs.status();
        if (st / 100 == 2) return rs;
        String msg = "S/4 " + name + " HTTP " + st + ": " + odataError(rs.body());
        S4Exception.Kind kind = switch (st) {
            case 401 -> S4Exception.Kind.UNAUTHORIZED;
            case 403 -> S4Exception.Kind.FORBIDDEN;
            case 404 -> S4Exception.Kind.NOT_FOUND;
            default -> st >= 500 ? S4Exception.Kind.SERVER_ERROR : S4Exception.Kind.BAD_REQUEST;
        };
        if (st == 401) msg = "S/4 " + name + " HTTP 401: utente o password di comunicazione errati";
        throw new S4Exception(kind, st, msg, null);
    }

    // ================================================================== scritture

    /** Creazione (POST). */
    public WriteResult post(String path, Map<String, ?> body) {
        return write("POST", path, body, null);
    }

    /** Modifica (PATCH): l'ETag dell'ultima lettura e' obbligatorio (senza, le API RAP rispondono 428). */
    public WriteResult patch(String path, String etag, Map<String, ?> body) {
        return write("PATCH", path, body, Objects.requireNonNull(etag, "etag"));
    }

    /** Azione OData V4 o function import V2 (POST); etag obbligatorio per le azioni legate a un documento RAP. */
    public WriteResult action(String path, String etag, Map<String, ?> body) {
        return write("POST", path, body == null ? Map.of() : body, etag);
    }

    private WriteResult write(String method, String path, Map<String, ?> body, String etag) {
        String service = serviceRoot(path);
        String json = body == null ? null : JsonWriter.write(body);
        for (int attempt = 0; attempt < 2; attempt++) {
            String token;
            try {
                token = csrfToken(service, attempt > 0);
            } catch (IOException e) {
                // il token non e' arrivato: la scrittura non e' partita, quindi e' un rifiuto certo, non un dubbio
                return WriteResult.rejected(0, "Token CSRF non ottenuto da " + name + ": " + e.getMessage());
            }
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Accept", "application/json");
            h.put("Content-Type", "application/json");
            h.put("x-csrf-token", token);
            if (etag != null) h.put("If-Match", etag);

            Transport.Response rs;
            try {
                rs = transport.send(new Transport.Request(method, url(path), h, json));
            } catch (IOException e) {
                return WriteResult.uncertain(0, "Nessuna risposta da " + name + " (" + e.getMessage()
                        + "): l'operazione potrebbe essere avvenuta, verificare prima di ripetere");
            }
            int st = rs.status();
            if (st == 403 && "required".equalsIgnoreCase(rs.header("x-csrf-token").orElse(""))) {
                continue;   // token scaduto: rinnovo una volta
            }
            if (st / 100 == 2) {
                Map<String, Object> data = rs.body().isBlank() ? Map.of() : unwrapV2(parse(rs.body()));
                return WriteResult.done(st, data, etagOf(rs, data));
            }
            String msg = odataError(rs.body());
            if (st >= 500) {
                return WriteResult.uncertain(st, "Errore del servizio " + name + " HTTP " + st + ": " + msg);
            }
            if (st == 412) {
                msg = "Il documento e' cambiato dopo la lettura (ETag superato): rileggere e riprovare. " + msg;
            } else if (st == 428) {
                msg = "ETag mancante (If-Match obbligatorio). " + msg;
            }
            return WriteResult.rejected(st, msg);
        }
        return WriteResult.rejected(403, "Token CSRF rifiutato due volte da " + name);
    }

    private synchronized String csrfToken(String service, boolean renew) throws IOException {
        String t = csrfPerService.get(service);
        if (t != null && !renew) return t;
        Transport.Response rs = transport.send(new Transport.Request("GET", url(service),
                Map.of("x-csrf-token", "fetch", "Accept", "application/json"), null));
        t = rs.header("x-csrf-token").orElse(null);
        if (t == null || t.equalsIgnoreCase("required")) {
            throw new IOException("HTTP " + rs.status() + " " + odataError(rs.body()));
        }
        csrfPerService.put(service, t);
        return t;
    }

    // ================================================================== utilita' OData

    private static final Pattern V4_ROOT = Pattern.compile("^(.*?/\\d{4}/)");
    private static final Pattern V2_ROOT = Pattern.compile("^(.*?_(?:SRV|CDS)(?:;v=\\d+)?/)");

    /** Radice del servizio, dove si chiede il token CSRF: .../0001/ in V4, .../API_X_SRV[;v=0002]/ in V2. */
    static String serviceRoot(String path) {
        String p = path.split("\\?", 2)[0];
        if (p.startsWith("/sap/opu/odata4/")) {
            Matcher m = V4_ROOT.matcher(p);
            if (m.find()) return m.group(1);
        }
        Matcher m = V2_ROOT.matcher(p);
        if (m.find()) return m.group(1);
        int slash = p.lastIndexOf('/');
        return slash > 0 ? p.substring(0, slash + 1) : p;
    }

    /** Letterale stringa per $filter, con gli apici raddoppiati. */
    public static String lit(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    /** Spazi come %20 (non '+'): alcuni gateway non accettano '+' nella query OData. */
    public static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Numero OData (V4 numero JSON, V2 spesso stringa) come BigDecimal; null se assente o vuoto. */
    public static BigDecimal decimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal d) return d;
        String t = v.toString().trim();
        return t.isEmpty() ? null : new BigDecimal(t);
    }

    /** Come {@link #decimal(Object)}, arrotondato (es. i pesi di TM tipo 780000.0000000195 a 3 decimali). */
    public static BigDecimal decimal(Object v, int scale) {
        BigDecimal d = decimal(v);
        return d == null ? null : d.setScale(scale, RoundingMode.HALF_UP);
    }

    /** Testo di un campo, stringa vuota se assente. */
    public static String text(Map<String, Object> row, String field) {
        Object v = row.get(field);
        return v == null ? "" : v.toString();
    }

    /** Messaggio d'errore OData ({"error":{"code":..,"message":..}} V4 o V2), o l'inizio del corpo. */
    static String odataError(String body) {
        if (body == null || body.isBlank()) return "(nessun dettaglio)";
        try {
            Object e = Json.object(body).get("error");
            if (e instanceof Map<?, ?> m) {
                Object msg = m.get("message");
                if (msg instanceof Map<?, ?> mm) msg = mm.get("value");        // formato V2
                String principale = m.get("code") + " " + msg;
                return principale + dettagli(m, String.valueOf(msg));
            }
        } catch (IllegalArgumentException ignored) {
            // non JSON
        }
        return body.length() > 300 ? body.substring(0, 300) + "..." : body;
    }

    /**
     * Messaggi di dettaglio di SAP (V2 {@code innererror.errordetails}, V4 {@code details}): spesso il motivo vero
     * sta li' (12/12: "LE_SHP_ODATA_API_OD/026 Error while updating delivery" nascondeva la partita non disponibile).
     * Al massimo 5, senza ripetere il messaggio principale; vuoto se non ce ne sono.
     */
    static String dettagli(Map<?, ?> errore, String principale) {
        Object lista = errore.get("details");
        if (!(lista instanceof List<?>) && errore.get("innererror") instanceof Map<?, ?> inner) {
            lista = inner.get("errordetails");
        }
        if (!(lista instanceof List<?> l) || l.isEmpty()) return "";
        java.util.LinkedHashSet<String> testi = new java.util.LinkedHashSet<>();
        for (Object o : l) {
            if (o instanceof Map<?, ?> d) {
                Object msg = d.get("message");
                if (msg instanceof Map<?, ?> mm) msg = mm.get("value");
                String t = msg == null ? "" : msg.toString().trim();
                if (!t.isEmpty() && !t.equals(principale == null ? "" : principale.trim())) {
                    Object code = d.get("code");
                    testi.add((code == null || code.toString().isBlank() ? "" : code + " ") + t);
                }
            }
            if (testi.size() == 5) break;
        }
        return testi.isEmpty() ? "" : " – dettagli: " + String.join("; ", testi);
    }

    private Map<String, Object> parse(String body) {
        try {
            return Json.object(body);
        } catch (IllegalArgumentException e) {
            throw new S4Exception(S4Exception.Kind.INVALID_RESPONSE, 200,
                    "S/4 " + name + ": risposta non JSON (" + e.getMessage() + ")", e);
        }
    }

    /** V2 avvolge il documento in {"d":{...}}: lo si toglie, cosi' V2 e V4 si leggono allo stesso modo. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> unwrapV2(Map<String, Object> data) {
        if (data.size() == 1 && data.get("d") instanceof Map<?, ?> d && !d.containsKey("results")) {
            return (Map<String, Object>) d;
        }
        return data;
    }

    @SuppressWarnings("unchecked")
    private static String etagOf(Transport.Response rs, Map<String, Object> data) {
        String e = rs.header("ETag").orElse(null);
        if (e != null) return e;
        Object v4 = data.get("@odata.etag");
        if (v4 != null) return v4.toString();
        if (data.get("__metadata") instanceof Map<?, ?> md && md.get("etag") != null) {
            return ((Map<String, Object>) md).get("etag").toString();
        }
        return null;
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
