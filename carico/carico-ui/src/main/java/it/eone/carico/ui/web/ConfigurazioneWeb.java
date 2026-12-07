package it.eone.carico.ui.web;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Configurazione NON segreta di una webapp del carico (standard o del cliente), da file properties fuori dal war
 * (modelli: {@code carico-web.properties.esempio}, {@code lamplast-carico.properties.esempio}).
 * I segreti stanno solo in variabili d'ambiente (R16), con il prefisso della webapp: vedi {@link AvvioWebCarico}.
 *
 * <p>Il file completo resta disponibile in {@link #proprieta()} per le impostazioni proprie del cliente.</p>
 */
public record ConfigurazioneWeb(
        String societa,
        String stabilimento,
        String sapSistema,
        String dbUrl,
        String dbUtente,
        int dbPool,
        String oidcIssuer,
        String oidcClient,
        String appBaseUrl,
        String utenteSviluppo,
        Properties proprieta) {

    private static final String[] VIETATE = {"db.password", "oidc.secret", "oidc.clientSecret", "sap.password",
            "sap.utente", "wms.apiKey"};

    public static ConfigurazioneWeb da(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return da(p);
    }

    static ConfigurazioneWeb da(Properties p) {
        for (String vietata : VIETATE) {
            if (p.getProperty(vietata) != null) {
                throw new IllegalStateException("'" + vietata + "' non va nel file di configurazione:"
                        + " i segreti stanno solo in variabili d'ambiente (R16)");
            }
        }
        String pool = opz(p, "db.pool");
        return new ConfigurazioneWeb(
                req(p, "societa"),
                opz(p, "stabilimento"),
                req(p, "sap.sistema"),
                req(p, "db.url"),
                req(p, "db.utente"),
                pool == null ? 5 : Integer.parseInt(pool),
                opz(p, "oidc.issuer"),
                opz(p, "oidc.client"),
                opz(p, "app.baseUrl"),
                opz(p, "accesso.sviluppo"),
                p);
    }

    public boolean conOidc() {
        return oidcIssuer != null;
    }

    /** Ingresso senza login: solo se non c'e' l'identity provider e il file lo chiede esplicitamente. */
    public boolean conAccessoSviluppo() {
        return !conOidc() && utenteSviluppo != null;
    }

    private static String req(Properties p, String chiave) {
        String v = opz(p, chiave);
        if (v == null) {
            throw new IllegalStateException("Parametro di configurazione mancante: " + chiave);
        }
        return v;
    }

    /** Impostazione facoltativa del file, per i parametri propri del cliente; null se assente o vuota. */
    public String valore(String chiave) {
        return opz(proprieta, chiave);
    }

    private static String opz(Properties p, String chiave) {
        String v = p.getProperty(chiave);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** Per il log di avvio: niente segreti (non ce ne sono), si' le scelte importanti. */
    @Override
    public String toString() {
        return "societa=" + societa + " stabilimento=" + stabilimento + " sap=" + sapSistema + " db=" + dbUrl
                + " accesso=" + (conOidc() ? "OIDC " + oidcIssuer : conAccessoSviluppo() ? "SVILUPPO senza login" : "nessuno");
    }
}
