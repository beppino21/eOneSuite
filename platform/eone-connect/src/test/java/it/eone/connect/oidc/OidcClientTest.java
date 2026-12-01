package it.eone.connect.oidc;

import it.eone.connect.oidc.OidcClient.AuthRequest;
import it.eone.connect.oidc.OidcClient.Identity;
import it.eone.connect.oidc.OidcClient.OidcException;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Flusso OIDC completo contro un finto IdP: chiavi RSA generate nel test, token firmati come farebbe Keycloak. */
class OidcClientTest {

    static final String ISS = "http://localhost:8080/realms/eone";
    static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    static final Instant NOW = Instant.parse("2026-11-30T17:00:00Z");

    final KeyPair keys;
    final Map<String, String> lastForm = new HashMap<>();
    String lastBasic;
    String tokenResponse;
    int jwksCalls;

    OidcClientTest() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        keys = g.generateKeyPair();
    }

    final OidcClient.Transport fake = new OidcClient.Transport() {
        @Override public String get(String url) {
            if (url.endsWith("/.well-known/openid-configuration"))
                return "{\"issuer\":\"" + ISS + "\",\"authorization_endpoint\":\"" + ISS + "/protocol/openid-connect/auth\","
                        + "\"token_endpoint\":\"" + ISS + "/protocol/openid-connect/token\","
                        + "\"jwks_uri\":\"" + ISS + "/protocol/openid-connect/certs\","
                        + "\"end_session_endpoint\":\"" + ISS + "/protocol/openid-connect/logout\"}";
            if (url.endsWith("/certs")) {
                jwksCalls++;
                RSAPublicKey pk = (RSAPublicKey) keys.getPublic();
                return "{\"keys\":[{\"kid\":\"k1\",\"kty\":\"RSA\",\"alg\":\"RS256\",\"use\":\"sig\",\"n\":\""
                        + B64.encodeToString(unsigned(pk.getModulus())) + "\",\"e\":\""
                        + B64.encodeToString(unsigned(pk.getPublicExponent())) + "\"}]}";
            }
            throw new IllegalArgumentException(url);
        }
        @Override public String postForm(String url, Map<String, String> form, String basicAuth) {
            lastForm.clear();
            lastForm.putAll(form);
            lastBasic = basicAuth;
            return tokenResponse;
        }
    };

    final OidcClient client = new OidcClient(ISS + "/", "ewf", "s3gr3t:o", fake, Clock.fixed(NOW, ZoneOffset.UTC));

    String jwt(String kid, Map<String, Object> claims, PrivateKey key) throws Exception {
        String h = B64.encodeToString(("{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"" + kid + "\"}").getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder("{");
        for (Map.Entry<String, Object> e : claims.entrySet()) {
            if (b.length() > 1) b.append(',');
            Object v = e.getValue();
            b.append('"').append(e.getKey()).append("\":").append(v instanceof Number ? v.toString() : "\"" + v + "\"");
        }
        String p = B64.encodeToString(b.append('}').toString().getBytes(StandardCharsets.UTF_8));
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(key);
        s.update((h + "." + p).getBytes(StandardCharsets.US_ASCII));
        return h + "." + p + "." + B64.encodeToString(s.sign());
    }

    Map<String, Object> claims(String nonce) {
        Map<String, Object> c = new HashMap<>();
        c.put("iss", ISS);
        c.put("aud", "ewf");
        c.put("sub", "8f1c-uuid");
        c.put("preferred_username", "glini");
        c.put("email", "g.lini@example.com");
        c.put("name", "Giuseppe Lini");
        c.put("nonce", nonce);
        c.put("iat", NOW.getEpochSecond() - 5);
        c.put("exp", NOW.getEpochSecond() + 300);
        return c;
    }

    @Test
    void flussoCompletoConPkceStateENonce() throws Exception {
        AuthRequest r = client.start("http://localhost:50000/ewfserver/oidc/callback");
        Map<String, String> q = query(r.url());
        assertTrue(r.url().startsWith(ISS + "/protocol/openid-connect/auth?"), r.url());
        assertEquals("code", q.get("response_type"));
        assertEquals("ewf", q.get("client_id"));
        assertEquals("openid profile email", q.get("scope"));
        assertEquals(r.state(), q.get("state"));
        assertEquals("S256", q.get("code_challenge_method"));
        assertEquals(B64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(r.codeVerifier().getBytes(StandardCharsets.US_ASCII))), q.get("code_challenge"));

        tokenResponse = "{\"access_token\":\"x\",\"id_token\":\"" + jwt("k1", claims(r.nonce()), keys.getPrivate()) + "\"}";
        Identity id = client.complete(r, r.state(), "codice-monouso");
        assertEquals(ISS, id.issuer());
        assertEquals("8f1c-uuid", id.subject());
        assertEquals("glini", id.username());
        assertEquals("Giuseppe Lini", id.name());
        assertEquals("codice-monouso", lastForm.get("code"));
        assertEquals(r.codeVerifier(), lastForm.get("code_verifier"));
        assertEquals("Basic " + Base64.getEncoder().encodeToString("ewf:s3gr3t%3Ao".getBytes(StandardCharsets.UTF_8)),
                lastBasic, "segreto URL-encoded prima della Basic, come vuole OAuth 2");
    }

    @Test
    void stateDiversoRifiutato() {
        AuthRequest r = client.start("http://cb");
        assertThrows(OidcException.class, () -> client.complete(r, "altro", "c"));
        assertThrows(OidcException.class, () -> client.complete(null, r.state(), "c"));
    }

    @Test
    void firmaDestinatarioScadenzaENonceControllati() throws Exception {
        AuthRequest r = client.start("http://cb");
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        PrivateKey other = g.generateKeyPair().getPrivate();
        assertThrows(OidcException.class, () -> client.verifyIdToken(jwt("k1", claims(r.nonce()), other), r.nonce()), "firma falsa");

        Map<String, Object> c = claims(r.nonce());
        c.put("aud", "wms");
        assertThrows(OidcException.class, () -> client.verifyIdToken(jwt("k1", c, keys.getPrivate()), r.nonce()), "altro client");

        Map<String, Object> c2 = claims(r.nonce());
        c2.put("exp", NOW.getEpochSecond() - 120);
        assertThrows(OidcException.class, () -> client.verifyIdToken(jwt("k1", c2, keys.getPrivate()), r.nonce()), "scaduto");

        Map<String, Object> c3 = claims(r.nonce());
        c3.put("iss", "http://evil/realms/eone");
        assertThrows(OidcException.class, () -> client.verifyIdToken(jwt("k1", c3, keys.getPrivate()), r.nonce()), "emittente");

        assertThrows(OidcException.class, () -> client.verifyIdToken(jwt("k1", claims("altro"), keys.getPrivate()), r.nonce()), "nonce");
        assertThrows(OidcException.class, () -> client.verifyIdToken(jwt("k9", claims(r.nonce()), keys.getPrivate()), r.nonce()), "kid sconosciuto");
    }

    @Test
    void chiaviLetteUnaVoltaELogout() throws Exception {
        AuthRequest r = client.start("http://cb");
        client.verifyIdToken(jwt("k1", claims(r.nonce()), keys.getPrivate()), r.nonce());
        client.verifyIdToken(jwt("k1", claims(r.nonce()), keys.getPrivate()), r.nonce());
        assertEquals(1, jwksCalls, "chiave in cache per kid");
        String out = client.logoutUrl("tok", "http://localhost:50000/ewfserver/Outest.risc");
        assertTrue(out.startsWith(ISS + "/protocol/openid-connect/logout?id_token_hint=tok&client_id=ewf&post_logout_redirect_uri="), out);
    }

    static Map<String, String> query(String url) {
        Map<String, String> m = new HashMap<>();
        for (String p : url.substring(url.indexOf('?') + 1).split("&")) {
            int i = p.indexOf('=');
            m.put(p.substring(0, i), URLDecoder.decode(p.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    static byte[] unsigned(BigInteger b) {
        byte[] a = b.toByteArray();
        return a[0] == 0 ? java.util.Arrays.copyOfRange(a, 1, a.length) : a;
    }
}
