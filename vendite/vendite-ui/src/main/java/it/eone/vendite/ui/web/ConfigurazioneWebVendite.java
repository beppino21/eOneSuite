package it.eone.vendite.ui.web;

import it.eone.vendite.core.modello.VincoloConfezione;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Configurazione NON segreta di una webapp Vendite, da file properties fuori dal war (modello:
 * {@code vendite-web.properties.esempio}). I segreti stanno solo in variabili d'ambiente (R16).
 *
 * <p>{@code erp}: {@code finto} (ERP finto in memoria, per provare e mostrare senza SAP) oppure {@code s4}
 * (S/4HANA Cloud Public, sistema {@code sap.sistema}, chiavi {@code vendite.s4.*}). Societa' e valuta vengono da qui
 * finche' non c'e' {@code eone_org} (S24).</p>
 */
public record ConfigurazioneWebVendite(String societa, String valuta, String erp, String sapSistema, String dbUrl,
                                       String dbUtente, int dbPool, String oidcIssuer, String oidcClient,
                                       String appBaseUrl, String utenteSviluppo, VincoloConfezione vincoloPredefinito,
                                       String invioPianificazione, Properties proprieta) {

    public static final String ERP_FINTO = "finto", ERP_S4 = "s4";

    private static final String[] VIETATE = {"db.password", "oidc.secret", "oidc.clientSecret", "sap.password",
            "sap.utente"};

    public static ConfigurazioneWebVendite da(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return da(p);
    }

    public static ConfigurazioneWebVendite da(Properties p) {
        for (String vietata : VIETATE) {
            if (p.getProperty(vietata) != null) {
                throw new IllegalStateException("'" + vietata + "' non va nel file di configurazione:"
                        + " i segreti stanno solo in variabili d'ambiente (R16)");
            }
        }
        String erp = opz(p, "erp");
        erp = erp == null ? ERP_FINTO : erp.toLowerCase(Locale.ROOT);
        if (!erp.equals(ERP_FINTO) && !erp.equals(ERP_S4)) {
            throw new IllegalStateException("erp=" + erp + " non valido: finto oppure s4");
        }
        String pool = opz(p, "db.pool");
        String vincolo = opz(p, "vendite.vincoloPredefinito");
        String valuta = opz(p, "valuta");
        String pian = opz(p, "vendite.invio.pianificazione");
        return new ConfigurazioneWebVendite(req(p, "societa"), valuta == null ? "EUR" : valuta.toUpperCase(Locale.ROOT),
                erp, erp.equals(ERP_S4) ? req(p, "sap.sistema") : opz(p, "sap.sistema"),
                req(p, "db.url"), req(p, "db.utente"), pool == null ? 5 : Integer.parseInt(pool),
                opz(p, "oidc.issuer"), opz(p, "oidc.client"), opz(p, "app.baseUrl"), opz(p, "accesso.sviluppo"),
                vincolo == null ? VincoloConfezione.COLLI_INTERI : VincoloConfezione.valueOf(vincolo.toUpperCase(Locale.ROOT)),
                pian == null ? "every 30s" : pian, p);
    }

    public boolean conOidc() {
        return oidcIssuer != null;
    }

    /** Ingresso senza login: solo se non c'e' l'identity provider e il file lo chiede esplicitamente. */
    public boolean conAccessoSviluppo() {
        return !conOidc() && utenteSviluppo != null;
    }

    public boolean erpFinto() {
        return ERP_FINTO.equals(erp);
    }

    /** Impostazione facoltativa del file; null se assente o vuota. */
    public String valore(String chiave) {
        return opz(proprieta, chiave);
    }

    private static String req(Properties p, String chiave) {
        String v = opz(p, chiave);
        if (v == null) throw new IllegalStateException("Parametro di configurazione mancante: " + chiave);
        return v;
    }

    private static String opz(Properties p, String chiave) {
        String v = p.getProperty(chiave);
        return v == null || v.isBlank() ? null : v.trim();
    }

    @Override
    public String toString() {
        return "societa=" + societa + " valuta=" + valuta + " erp=" + erp + (sapSistema == null ? "" : " sap=" + sapSistema)
                + " db=" + dbUrl + " accesso=" + (conOidc() ? "OIDC " + oidcIssuer
                : conAccessoSviluppo() ? "SVILUPPO senza login" : "nessuno");
    }
}
