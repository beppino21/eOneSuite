package it.eone.ewf.ewfserver.app;

import it.eone.connect.oidc.OidcClient;
import it.eone.ewf.ewfserver.config.AppConfig;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Login tramite identity provider (OIDC, regole R01-R05 della suite). Si attiva solo se e' impostato
 * EWF_OIDC_ISSUER; altrimenti eWF resta con il login utente/password.
 *
 * <pre>
 *   EWF_OIDC_ISSUER         es. http://localhost:8080/realms/eone   (file o ambiente)
 *   EWF_OIDC_CLIENT_ID      default "ewf"                           (file o ambiente)
 *   EWF_OIDC_CLIENT_SECRET  segreto del client                     (SOLO variabile d'ambiente)
 *   EWF_OIDC_LOCAL_LOGIN    true = resta possibile il login con password aprendo Outest.risc?local=1 (default true)
 *   EWF_APP_BASE_URL        se impostato, base degli indirizzi di ritorno (es. https://ewf.cliente.it/ewfserver);
 *                           altrimenti si ricava dalla richiesta
 * </pre>
 */
public final class Sso {

    /** Attributi della sessione HTTP scritti solo dal servlet /oidc (mai dal browser). */
    public static final String ATTR_REQUEST = "ewf.oidc.request";
    public static final String ATTR_IDENTITY = "ewf.oidc.identity";
    public static final String ATTR_ID_TOKEN = "ewf.oidc.idtoken";
    public static final String ATTR_RETURN = "ewf.oidc.return";
    public static final String ATTR_LOOP = "ewf.oidc.loop";

    /** Primi caratteri dell'id di sessione, per i messaggi di diagnosi (mai l'id intero nei log). */
    public static String shortId(jakarta.servlet.http.HttpSession s) {
        if (s == null) return "(nessuna)";
        String id = s.getId();
        return id.length() > 6 ? id.substring(0, 6) + "..." : id;
    }

    private static volatile OidcClient client;
    private static volatile boolean checked;

    private Sso() {}

    public static boolean enabled() { return client() != null; }

    public static boolean localLoginAllowed() { return AppConfig.getBoolean("EWF_OIDC_LOCAL_LOGIN", true); }

    /** Client OIDC configurato, o null se l'SSO non e' attivo o la configurazione e' incompleta (motivo nel log). */
    public static OidcClient client() {
        if (checked) return client;
        synchronized (Sso.class) {
            if (checked) return client;
            String issuer = AppConfig.get("EWF_OIDC_ISSUER", null);
            if (issuer != null) {
                String secret = AppConfig.secret("EWF_OIDC_CLIENT_SECRET");
                if (secret == null)
                    System.err.println("[Sso] EWF_OIDC_ISSUER impostato ma manca la variabile d'ambiente EWF_OIDC_CLIENT_SECRET: SSO non attivo");
                else {
                    String id = AppConfig.get("EWF_OIDC_CLIENT_ID", "ewf");
                    client = OidcClient.create(issuer, id, secret);
                    System.out.println("[Sso] Login tramite identity provider " + issuer + " (client " + id + ")"
                            + (localLoginAllowed() ? "; login con password su Outest.risc?local=1" : ""));
                }
            }
            checked = true;
            return client;
        }
    }

    /** Base dell'applicazione (senza "/" finale): EWF_APP_BASE_URL o, se manca, ricavata dalla richiesta. */
    public static String appUrl(HttpServletRequest req) {
        String base = AppConfig.get("EWF_APP_BASE_URL", null);
        if (base != null) return base.replaceAll("/+$", "");
        StringBuilder b = new StringBuilder(req.getScheme()).append("://").append(req.getServerName());
        int port = req.getServerPort();
        if (!(("http".equals(req.getScheme()) && port == 80) || ("https".equals(req.getScheme()) && port == 443)))
            b.append(':').append(port);
        return b.append(req.getContextPath()).toString();
    }

    public static String callbackUrl(HttpServletRequest req) { return appUrl(req) + "/oidc/callback"; }
}
