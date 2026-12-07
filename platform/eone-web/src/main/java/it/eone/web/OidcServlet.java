package it.eone.web;

import it.eone.connect.oidc.OidcClient;
import it.eone.connect.oidc.OidcClient.AuthRequest;
import it.eone.connect.oidc.OidcClient.Identity;
import it.eone.connect.oidc.OidcClient.OidcException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Login tramite identity provider (OIDC authorization code flow), da registrare in web.xml su /oidc/*:
 * <pre>
 *   /oidc/login     manda il browser all'IdP (salva in sessione state, nonce, verificatore PKCE e dove tornare)
 *   /oidc/callback  ritorno dall'IdP: verifica, scambia il codice, salva l'identita' verificata in sessione,
 *                   riporta alla pagina iniziale (che fa entrare l'utente)
 *   /oidc/logout    chiude la sessione dell'applicazione e quella dell'IdP
 * </pre>
 * L'identita' la scrive in sessione solo questo servlet, dopo la verifica della firma: il browser non puo' fornirla.
 *
 * <p>Parametro facoltativo del servlet {@code parametriConservati}: nomi (separati da virgola) dei parametri della
 * richiesta da riportare alla pagina iniziale dopo il giro dall'IdP, oltre a {@code ccstyle} e {@code ccnowelcome}.
 * Si conservano solo valori brevi e semplici, mai indirizzi.</p>
 */
public class OidcServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private final List<String> conservati = new ArrayList<>(List.of("ccstyle", "ccnowelcome"));

    @Override
    public void init() {
        String p = getInitParameter("parametriConservati");
        if (p != null) {
            for (String n : p.split("[,\\s]+")) {
                if (n.matches("[A-Za-z0-9_]{1,40}") && !conservati.contains(n)) {
                    conservati.add(n);
                }
            }
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setHeader("Cache-Control", "no-store");
        AccessoOidc accesso = AccessoOidc.di(getServletContext()).orElse(null);
        if (accesso == null) {
            resp.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        switch (path) {
            case "/login" -> login(req, resp, accesso);
            case "/callback" -> callback(req, resp, accesso);
            case "/logout" -> logout(req, resp, accesso);
            default -> resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void login(HttpServletRequest req, HttpServletResponse resp, AccessoOidc accesso) throws IOException {
        AuthRequest ar;
        try {
            ar = accesso.client().start(accesso.callbackUrl(req));
        } catch (OidcException e) {
            error(resp, "Identity provider non raggiungibile", e.getMessage());
            return;
        }
        HttpSession s = req.getSession(true);
        // freno ai giri a vuoto: se l'identita' non arriva all'applicazione non si rimbalza all'infinito
        long now = System.currentTimeMillis();
        long[] loop = s.getAttribute(AccessoOidc.ATTR_LOOP) instanceof long[] l ? l : new long[] {now, 0};
        if (now - loop[0] > 30_000) {
            loop = new long[] {now, 0};
        }
        loop[1]++;
        s.setAttribute(AccessoOidc.ATTR_LOOP, loop);
        if (loop[1] > 3) {
            s.removeAttribute(AccessoOidc.ATTR_LOOP);
            System.err.println("[OidcServlet] Ciclo di accesso interrotto (sessione " + AccessoOidc.shortId(s)
                    + "): l'identita' verificata non arriva alla pagina dell'applicazione");
            error(resp, "Accesso interrotto", "Il login presso l'identity provider riesce, ma l'applicazione non riceve "
                    + "l'identita' (ciclo di rinvii). Avvisare l'amministratore.");
            return;
        }
        s.setAttribute(AccessoOidc.ATTR_REQUEST, ar);
        s.setAttribute(AccessoOidc.ATTR_RETURN, returnQuery(req, conservati));
        resp.sendRedirect(ar.url());
    }

    private void callback(HttpServletRequest req, HttpServletResponse resp, AccessoOidc accesso) throws IOException {
        HttpSession s = req.getSession(false);
        AuthRequest ar = s == null ? null : (AuthRequest) s.getAttribute(AccessoOidc.ATTR_REQUEST);
        if (s != null) {
            s.removeAttribute(AccessoOidc.ATTR_REQUEST);                  // un codice, un uso
        }
        String err = req.getParameter("error");
        if (err != null) {
            error(resp, "Accesso non completato", err + (req.getParameter("error_description") == null ? ""
                    : ": " + req.getParameter("error_description")));
            return;
        }
        Identity id;
        try {
            id = accesso.client().complete(ar, req.getParameter("state"), req.getParameter("code"));
        } catch (OidcException e) {
            System.err.println("[OidcServlet] Login non riuscito: " + e.getMessage());
            error(resp, "Accesso non riuscito", e.getMessage());
            return;
        }
        String back = s == null ? null : (String) s.getAttribute(AccessoOidc.ATTR_RETURN);
        // nuova sessione dopo il login: l'identificativo di sessione precedente non vale piu' (session fixation)
        req.changeSessionId();
        HttpSession ns = req.getSession();
        ns.removeAttribute(AccessoOidc.ATTR_RETURN);
        ns.setAttribute(AccessoOidc.ATTR_IDENTITY, id);
        ns.setAttribute(AccessoOidc.ATTR_ID_TOKEN, id.idToken());
        System.out.println("[OidcServlet] Identita' verificata: " + id.username() + " (" + id.subject() + "), sessione "
                + AccessoOidc.shortId(ns));
        resp.sendRedirect(req.getContextPath() + accesso.paginaIniziale()
                + (back == null || back.isEmpty() ? "" : "?" + back));
    }

    private void logout(HttpServletRequest req, HttpServletResponse resp, AccessoOidc accesso) throws IOException {
        HttpSession s = req.getSession(false);
        String idToken = s == null ? null : (String) s.getAttribute(AccessoOidc.ATTR_ID_TOKEN);
        if (s != null) {
            s.invalidate();
        }
        String back = returnQuery(req, conservati);
        String ritorno = accesso.paginaIniziale() + (back.isEmpty() ? "" : "?" + back);
        String url = null;
        try {
            url = accesso.client().logoutUrl(idToken, accesso.appUrl(req) + ritorno);
        } catch (OidcException e) {
            System.err.println("[OidcServlet] Logout dall'IdP non disponibile: " + e.getMessage());
        }
        resp.sendRedirect(url != null ? url : req.getContextPath() + ritorno);
    }

    /**
     * Parametri da conservare fino al ritorno alla pagina iniziale: solo quelli elencati e con valori controllati
     * (lettere, cifre, trattino basso, trattino; al massimo 60 caratteri), cosi' non si costruiscono mai
     * redirect verso indirizzi arbitrari.
     */
    static String returnQuery(HttpServletRequest req, List<String> nomi) {
        StringBuilder b = new StringBuilder();
        for (String n : nomi) {
            String v = req.getParameter(n);
            if (v != null && v.matches("[A-Za-z0-9_-]{1,60}")) {
                b.append(b.length() == 0 ? "" : "&").append(n).append('=').append(v);
            }
        }
        return b.toString();
    }

    private static void error(HttpServletResponse resp, String title, String detail) throws IOException {
        resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
        resp.setContentType("text/html;charset=UTF-8");
        try (PrintWriter w = resp.getWriter()) {
            w.println("<!DOCTYPE html><html lang=\"it\"><head><meta charset=\"UTF-8\"><title>Accesso</title>"
                    + "<meta name=\"viewport\" content=\"width=device-width\"></head>"
                    + "<body style=\"font-family:sans-serif;max-width:560px;margin:60px auto;padding:0 16px\">");
            w.println("<h2>" + esc(title) + "</h2><p>" + esc(detail) + "</p>");
            w.println("<p><a href=\"login\">Riprova</a></p></body></html>");
        }
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
