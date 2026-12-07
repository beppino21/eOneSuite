package it.eone.web;

import it.eone.connect.oidc.OidcClient;
import it.eone.connect.oidc.OidcClient.Identity;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.Objects;
import java.util.Optional;

/**
 * Login tramite identity provider (OIDC, regole R01-R05 della suite) per una webapp qualsiasi.
 *
 * <p>All'avvio la webapp lo crea con la sua configurazione e lo registra nel contesto ({@link #installa});
 * {@link OidcServlet} e la pagina principale lo ritrovano con {@link #di}. Se non e' registrato, l'SSO non e' attivo.</p>
 *
 * <p>Nato da {@code Sso} di eWF: stessa logica, senza la configurazione di eWF dentro.</p>
 */
public final class AccessoOidc {

    /** Attributi della sessione HTTP scritti solo da {@link OidcServlet} (mai dal browser). */
    public static final String ATTR_REQUEST = "eone.oidc.request";
    public static final String ATTR_IDENTITY = "eone.oidc.identity";
    public static final String ATTR_ID_TOKEN = "eone.oidc.idtoken";
    public static final String ATTR_RETURN = "eone.oidc.return";
    public static final String ATTR_LOOP = "eone.oidc.loop";

    private static final String ATTR_CONTESTO = AccessoOidc.class.getName();

    private final OidcClient client;
    private final String baseUrl;
    private final String paginaIniziale;

    /**
     * @param baseUrl        indirizzo pubblico dell'applicazione senza "/" finale (es. https://carico.cliente.it/carico-web);
     *                       null = si ricava dalla richiesta
     * @param paginaIniziale pagina a cui tornare dopo login e logout, relativa al contesto (es. "/Outest.risc")
     */
    public AccessoOidc(OidcClient client, String baseUrl, String paginaIniziale) {
        this.client = Objects.requireNonNull(client, "client");
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.trim().replaceAll("/+$", "");
        this.paginaIniziale = Objects.requireNonNull(paginaIniziale, "paginaIniziale");
    }

    /** Crea il client verso l'identity provider; il segreto arriva dalle variabili d'ambiente (R16). */
    public static AccessoOidc crea(String issuer, String clientId, String segreto, String baseUrl, String paginaIniziale) {
        if (segreto == null || segreto.isBlank()) {
            throw new IllegalStateException("Login OIDC configurato (" + issuer + ") ma manca il segreto del client"
                    + " nella variabile d'ambiente");
        }
        return new AccessoOidc(OidcClient.create(issuer, clientId, segreto), baseUrl, paginaIniziale);
    }

    public void installa(ServletContext ctx) {
        ctx.setAttribute(ATTR_CONTESTO, this);
    }

    public static Optional<AccessoOidc> di(ServletContext ctx) {
        return ctx == null ? Optional.empty() : Optional.ofNullable((AccessoOidc) ctx.getAttribute(ATTR_CONTESTO));
    }

    public OidcClient client() {
        return client;
    }

    public String paginaIniziale() {
        return paginaIniziale;
    }

    /** Base dell'applicazione (senza "/" finale): quella configurata o, se manca, ricavata dalla richiesta. */
    public String appUrl(HttpServletRequest req) {
        return baseUrl != null ? baseUrl : urlDaRichiesta(req);
    }

    public String callbackUrl(HttpServletRequest req) {
        return appUrl(req) + "/oidc/callback";
    }

    static String urlDaRichiesta(HttpServletRequest req) {
        StringBuilder b = new StringBuilder(req.getScheme()).append("://").append(req.getServerName());
        int port = req.getServerPort();
        if (!(("http".equals(req.getScheme()) && port == 80) || ("https".equals(req.getScheme()) && port == 443))) {
            b.append(':').append(port);
        }
        return b.append(req.getContextPath()).toString();
    }

    /** Identita' verificata lasciata in sessione da {@link OidcServlet}, se c'e'. */
    public static Optional<Identity> identita(HttpSession s) {
        Object o = s == null ? null : s.getAttribute(ATTR_IDENTITY);
        return o instanceof Identity id ? Optional.of(id) : Optional.empty();
    }

    /** Toglie l'identita' dalla sessione (ingresso rifiutato dall'applicazione). */
    public static void dimentica(HttpSession s) {
        if (s != null) {
            s.removeAttribute(ATTR_IDENTITY);
        }
    }

    /** Primi caratteri dell'id di sessione, per i messaggi di diagnosi (mai l'id intero nei log). */
    public static String shortId(HttpSession s) {
        if (s == null) {
            return "(nessuna)";
        }
        String id = s.getId();
        return id.length() > 6 ? id.substring(0, 6) + "..." : id;
    }
}
