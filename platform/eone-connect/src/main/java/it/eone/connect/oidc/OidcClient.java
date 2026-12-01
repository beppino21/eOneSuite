package it.eone.connect.oidc;

import it.eone.connect.json.Json;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client OpenID Connect per il login delle applicazioni della suite (regole R01-R05): authorization code flow
 * con PKCE (S256), state e nonce; client confidenziale (segreto inviato con Basic Auth al token endpoint).
 *
 * Il client non conosce servlet ne' sessioni: l'applicazione salva la {@link AuthRequest} nella propria sessione
 * tra il redirect all'IdP e il ritorno, e riceve alla fine una {@link Identity} verificata.
 *
 * Verifica dell'ID token, senza librerie esterne: firma RS256 con la chiave del JWKS dell'IdP (cache per "kid",
 * riletta se arriva un kid nuovo), emittente, destinatario (aud/azp), scadenza con 60 s di tolleranza, nonce.
 */
public final class OidcClient {

    /** Accesso HTTP, sostituibile nei test. */
    public interface Transport {
        String get(String url) throws IOException;
        String postForm(String url, Map<String, String> form, String basicAuth) throws IOException;
    }

    /** Dati da conservare in sessione tra l'andata all'IdP e il ritorno. */
    public record AuthRequest(String url, String state, String nonce, String codeVerifier, String redirectUri)
            implements java.io.Serializable {}

    /** Utente verificato dall'IdP. subject = identificativo stabile ("sub"); username/email/name informativi. */
    public record Identity(String issuer, String subject, String username, String email, String name, String idToken)
            implements java.io.Serializable {}

    public static final class OidcException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public OidcException(String message) { super(message); }
        public OidcException(String message, Throwable cause) { super(message, cause); }
    }

    private static final Duration SKEW = Duration.ofSeconds(60);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64URL_DEC = Base64.getUrlDecoder();

    private final String issuer;
    private final String clientId;
    private final String clientSecret;
    private final Transport http;
    private final Clock clock;

    private volatile Map<String, Object> discovery;
    private final Map<String, PublicKey> keys = new ConcurrentHashMap<>();

    public OidcClient(String issuer, String clientId, String clientSecret, Transport http, Clock clock) {
        this.issuer = stripSlash(Objects.requireNonNull(issuer, "issuer"));
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.clientSecret = Objects.requireNonNull(clientSecret, "clientSecret");
        this.http = Objects.requireNonNull(http);
        this.clock = Objects.requireNonNull(clock);
    }

    public static OidcClient create(String issuer, String clientId, String clientSecret) {
        return new OidcClient(issuer, clientId, clientSecret, defaultTransport(Duration.ofSeconds(15)), Clock.systemUTC());
    }

    public String issuer() { return issuer; }

    /** Passo 2 del flusso: indirizzo a cui mandare il browser, con i valori da conservare in sessione. */
    public AuthRequest start(String redirectUri) {
        String state = random(24), nonce = random(24), verifier = random(48);
        String challenge = B64URL.encodeToString(sha256(verifier));
        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", clientId);
        q.put("redirect_uri", redirectUri);
        q.put("scope", "openid profile email");
        q.put("state", state);
        q.put("nonce", nonce);
        q.put("code_challenge", challenge);
        q.put("code_challenge_method", "S256");
        return new AuthRequest(endpoint("authorization_endpoint") + "?" + form(q), state, nonce, verifier, redirectUri);
    }

    /**
     * Passi 5-7: il browser e' tornato con state e code. Controlla lo state, scambia il code con i token
     * (server con server, con il segreto) e verifica l'ID token.
     */
    public Identity complete(AuthRequest req, String state, String code) {
        if (req == null) throw new OidcException("Nessun login in corso in questa sessione");
        if (state == null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), req.state().getBytes(StandardCharsets.UTF_8)))
            throw new OidcException("Parametro state non valido");
        if (code == null || code.isBlank()) throw new OidcException("Codice di autorizzazione mancante");
        Map<String, String> f = new LinkedHashMap<>();
        f.put("grant_type", "authorization_code");
        f.put("code", code);
        f.put("redirect_uri", req.redirectUri());
        f.put("code_verifier", req.codeVerifier());
        String basic = "Basic " + Base64.getEncoder().encodeToString(
                (enc(clientId) + ":" + enc(clientSecret)).getBytes(StandardCharsets.UTF_8));
        Map<String, Object> tokens;
        try {
            tokens = Json.object(http.postForm(endpoint("token_endpoint"), f, basic));
        } catch (IOException e) {
            throw new OidcException("Scambio del codice non riuscito: " + e.getMessage(), e);
        }
        Object idToken = tokens.get("id_token");
        if (!(idToken instanceof String jwt)) throw new OidcException("Risposta dell'IdP senza id_token");
        Map<String, Object> c = verifyIdToken(jwt, req.nonce());
        return new Identity(str(c.get("iss")), str(c.get("sub")), str(c.get("preferred_username")),
                str(c.get("email")), str(c.get("name")), jwt);
    }

    /** Indirizzo di logout dell'IdP (chiude anche la sessione SSO); null se l'IdP non lo pubblica. */
    public String logoutUrl(String idTokenHint, String postLogoutRedirectUri) {
        Object ep = discovery().get("end_session_endpoint");
        if (!(ep instanceof String url)) return null;
        Map<String, String> q = new LinkedHashMap<>();
        if (idTokenHint != null) q.put("id_token_hint", idTokenHint);
        q.put("client_id", clientId);
        if (postLogoutRedirectUri != null) q.put("post_logout_redirect_uri", postLogoutRedirectUri);
        return url + "?" + form(q);
    }

    // ------------------------------------------------------------------ verifica ID token

    @SuppressWarnings("unchecked")
    Map<String, Object> verifyIdToken(String jwt, String expectedNonce) {
        String[] parts = jwt.split("\\.");
        if (parts.length != 3) throw new OidcException("ID token malformato");
        Map<String, Object> header = Json.object(new String(B64URL_DEC.decode(parts[0]), StandardCharsets.UTF_8));
        Map<String, Object> claims = Json.object(new String(B64URL_DEC.decode(parts[1]), StandardCharsets.UTF_8));
        if (!"RS256".equals(header.get("alg"))) throw new OidcException("Algoritmo di firma non ammesso: " + header.get("alg"));
        PublicKey key = key(str(header.get("kid")));
        try {
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(key);
            s.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!s.verify(B64URL_DEC.decode(parts[2]))) throw new OidcException("Firma dell'ID token non valida");
        } catch (java.security.GeneralSecurityException e) {
            throw new OidcException("Verifica della firma non riuscita: " + e.getMessage(), e);
        }
        if (!issuer.equals(stripSlash(str(claims.get("iss")))))
            throw new OidcException("Emittente inatteso: " + claims.get("iss"));
        Object aud = claims.get("aud");
        boolean audOk = aud instanceof String a ? a.equals(clientId) : aud instanceof List<?> l && l.contains(clientId);
        if (!audOk) throw new OidcException("Token non destinato a " + clientId);
        if (aud instanceof List<?> l && l.size() > 1 && !clientId.equals(claims.get("azp")))
            throw new OidcException("azp diverso da " + clientId);
        Instant now = clock.instant();
        Instant exp = epoch(claims.get("exp"));
        if (exp == null || now.minus(SKEW).isAfter(exp)) throw new OidcException("ID token scaduto");
        Instant iat = epoch(claims.get("iat"));
        if (iat != null && iat.isAfter(now.plus(SKEW))) throw new OidcException("ID token emesso nel futuro");
        if (expectedNonce != null && !expectedNonce.equals(claims.get("nonce"))) throw new OidcException("Nonce non valido");
        if (str(claims.get("sub")) == null) throw new OidcException("ID token senza sub");
        return claims;
    }

    @SuppressWarnings("unchecked")
    private PublicKey key(String kid) {
        PublicKey k = kid == null ? null : keys.get(kid);
        if (k != null) return k;
        Map<String, Object> jwks;
        try {
            jwks = Json.object(http.get(endpoint("jwks_uri")));
        } catch (IOException e) {
            throw new OidcException("Chiavi dell'IdP non leggibili: " + e.getMessage(), e);
        }
        PublicKey only = null;
        int rsa = 0;
        if (jwks.get("keys") instanceof List<?> list)
            for (Object o : list) {
                Map<String, Object> j = (Map<String, Object>) o;
                if (!"RSA".equals(j.get("kty")) || "enc".equals(j.get("use"))) continue;
                try {
                    PublicKey pk = KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                            new BigInteger(1, B64URL_DEC.decode(str(j.get("n")))),
                            new BigInteger(1, B64URL_DEC.decode(str(j.get("e"))))));
                    if (j.get("kid") instanceof String id) keys.put(id, pk);
                    only = pk;
                    rsa++;
                } catch (java.security.GeneralSecurityException e) {
                    throw new OidcException("Chiave dell'IdP non valida: " + e.getMessage(), e);
                }
            }
        k = kid == null ? (rsa == 1 ? only : null) : keys.get(kid);
        if (k == null) throw new OidcException("Chiave di firma " + kid + " non trovata tra quelle dell'IdP");
        return k;
    }

    // ------------------------------------------------------------------ discovery

    private Map<String, Object> discovery() {
        Map<String, Object> d = discovery;
        if (d != null) return d;
        try {
            d = Json.object(http.get(issuer + "/.well-known/openid-configuration"));
        } catch (IOException e) {
            throw new OidcException("IdP non raggiungibile (" + issuer + "): " + e.getMessage(), e);
        }
        if (!issuer.equals(stripSlash(str(d.get("issuer")))))
            throw new OidcException("L'IdP dichiara un emittente diverso: " + d.get("issuer"));
        discovery = d;
        return d;
    }

    private String endpoint(String name) {
        Object v = discovery().get(name);
        if (!(v instanceof String s) || s.isBlank()) throw new OidcException("L'IdP non pubblica " + name);
        return s;
    }

    // ------------------------------------------------------------------ utilita'

    public static Transport defaultTransport(Duration timeout) {
        // HTTP/1.1: su http:// il client di Java tenterebbe l'upgrade a HTTP/2 (h2c), che con le POST con corpo
        // fa restare appese alcune richieste verso l'IdP (scambio del codice in timeout).
        HttpClient c = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
        return new Transport() {
            @Override public String get(String url) throws IOException {
                return send(HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("Accept", "application/json").GET().build());
            }
            @Override public String postForm(String url, Map<String, String> form, String basicAuth) throws IOException {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                        .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(form(form)));
                if (basicAuth != null) b.header("Authorization", basicAuth);
                return send(b.build());
            }
            private String send(HttpRequest r) throws IOException {
                try {
                    HttpResponse<String> rs = c.send(r, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    if (rs.statusCode() / 100 != 2) {
                        String body = rs.body() == null ? "" : rs.body();
                        throw new IOException("HTTP " + rs.statusCode() + " " + (body.length() > 200 ? body.substring(0, 200) : body));
                    }
                    return rs.body();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrotto", e);
                }
            }
        };
    }

    static String form(Map<String, String> m) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet())
            b.append(b.length() == 0 ? "" : "&").append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        return b.toString();
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

    private static String random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return B64URL.encodeToString(b);
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant epoch(Object v) {
        return v instanceof Number n ? Instant.ofEpochSecond(n.longValue()) : null;
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }

    private static String stripSlash(String s) {
        return s == null ? null : s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
