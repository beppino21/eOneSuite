package it.eone.ewf.ewfserver.web;

import it.eone.connect.oidc.OidcClient;
import it.eone.connect.oidc.OidcClient.AuthRequest;
import it.eone.connect.oidc.OidcClient.Identity;
import it.eone.connect.oidc.OidcClient.OidcException;
import it.eone.ewf.ewfserver.app.Sso;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.io.PrintWriter;

/**
 * Login tramite identity provider (OIDC authorization code flow), registrato in web.xml su /oidc/*:
 * <pre>
 *   /oidc/login     manda il browser all'IdP (salva in sessione state, nonce, verificatore PKCE e dove tornare)
 *   /oidc/callback  ritorno dall'IdP: verifica, scambia il codice, salva l'identita' verificata in sessione,
 *                   riporta a Outest.risc (che fa entrare l'utente)
 *   /oidc/logout    chiude la sessione eWF e quella dell'IdP
 * </pre>
 * L'identita' la scrive in sessione solo questo servlet, dopo la verifica della firma: il browser non puo' fornirla.
 */
public class OidcServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setHeader("Cache-Control", "no-store");
        OidcClient client = Sso.client();
        if (client == null) {
            resp.sendRedirect(req.getContextPath() + "/Outest.risc");
            return;
        }
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        switch (path) {
            case "/login" -> login(req, resp, client);
            case "/callback" -> callback(req, resp, client);
            case "/logout" -> logout(req, resp, client);
            default -> resp.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void login(HttpServletRequest req, HttpServletResponse resp, OidcClient client) throws IOException {
        AuthRequest ar;
        try {
            ar = client.start(Sso.callbackUrl(req));
        } catch (OidcException e) {
            error(resp, "Identity provider non raggiungibile", e.getMessage());
            return;
        }
        HttpSession s = req.getSession(true);
        // freno ai giri a vuoto: se l'identita' non arriva all'applicazione non si rimbalza all'infinito
        long now = System.currentTimeMillis();
        long[] loop = s.getAttribute(Sso.ATTR_LOOP) instanceof long[] l ? l : new long[] { now, 0 };
        if (now - loop[0] > 30_000) loop = new long[] { now, 0 };
        loop[1]++;
        s.setAttribute(Sso.ATTR_LOOP, loop);
        if (loop[1] > 3) {
            s.removeAttribute(Sso.ATTR_LOOP);
            System.err.println("[OidcServlet] Ciclo di accesso interrotto (sessione " + Sso.shortId(s)
                    + "): l'identita' verificata non arriva alla pagina dell'applicazione");
            error(resp, "Accesso interrotto", "Il login presso l'identity provider riesce, ma l'applicazione non riceve "
                    + "l'identita' (ciclo di rinvii). Avvisare l'amministratore.");
            return;
        }
        s.setAttribute(Sso.ATTR_REQUEST, ar);
        s.setAttribute(Sso.ATTR_RETURN, returnQuery(req));
        resp.sendRedirect(ar.url());
    }

    private void callback(HttpServletRequest req, HttpServletResponse resp, OidcClient client) throws IOException {
        HttpSession s = req.getSession(false);
        AuthRequest ar = s == null ? null : (AuthRequest) s.getAttribute(Sso.ATTR_REQUEST);
        if (s != null) s.removeAttribute(Sso.ATTR_REQUEST);               // un codice, un uso
        String err = req.getParameter("error");
        if (err != null) {
            error(resp, "Accesso non completato", err + (req.getParameter("error_description") == null ? ""
                    : ": " + req.getParameter("error_description")));
            return;
        }
        Identity id;
        try {
            id = client.complete(ar, req.getParameter("state"), req.getParameter("code"));
        } catch (OidcException e) {
            System.err.println("[OidcServlet] Login non riuscito: " + e.getMessage());
            error(resp, "Accesso non riuscito", e.getMessage());
            return;
        }
        String back = s == null ? null : (String) s.getAttribute(Sso.ATTR_RETURN);
        // nuova sessione dopo il login: l'identificativo di sessione precedente non vale piu' (session fixation)
        req.changeSessionId();
        HttpSession ns = req.getSession();
        ns.removeAttribute(Sso.ATTR_RETURN);
        ns.setAttribute(Sso.ATTR_IDENTITY, id);
        ns.setAttribute(Sso.ATTR_ID_TOKEN, id.idToken());
        System.out.println("[OidcServlet] Identita' verificata: " + id.username() + " (" + id.subject() + "), sessione "
                + Sso.shortId(ns));
        resp.sendRedirect(req.getContextPath() + "/Outest.risc" + (back == null || back.isEmpty() ? "" : "?" + back));
    }

    private void logout(HttpServletRequest req, HttpServletResponse resp, OidcClient client) throws IOException {
        HttpSession s = req.getSession(false);
        String idToken = s == null ? null : (String) s.getAttribute(Sso.ATTR_ID_TOKEN);
        if (s != null) s.invalidate();
        String back = returnQuery(req);
        String url = null;
        try {
            url = client.logoutUrl(idToken, Sso.appUrl(req) + "/Outest.risc" + (back.isEmpty() ? "" : "?" + back));
        } catch (OidcException e) {
            System.err.println("[OidcServlet] Logout dall'IdP non disponibile: " + e.getMessage());
        }
        resp.sendRedirect(url != null ? url : req.getContextPath() + "/Outest.risc" + (back.isEmpty() ? "" : "?" + back));
    }

    /**
     * Parametri da conservare fino al ritorno in Outest.risc, solo quelli noti e con valori controllati
     * (niente redirect verso indirizzi arbitrari): task, mobile, e i parametri CaptainCasa ccstyle e ccnowelcome.
     */
    static String returnQuery(HttpServletRequest req) {
        StringBuilder b = new StringBuilder();
        add(b, "task", req.getParameter("task"), "\\d{1,18}");
        add(b, "mobile", req.getParameter("mobile"), "[01]");
        add(b, "ccstyle", req.getParameter("ccstyle"), "[A-Za-z0-9_]{1,60}");
        add(b, "ccnowelcome", req.getParameter("ccnowelcome"), "true|false");
        return b.toString();
    }

    private static void add(StringBuilder b, String name, String value, String pattern) {
        if (value != null && value.matches(pattern)) b.append(b.length() == 0 ? "" : "&").append(name).append('=').append(value);
    }

    private static void error(HttpServletResponse resp, String title, String detail) throws IOException {
        resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
        resp.setContentType("text/html;charset=UTF-8");
        try (PrintWriter w = resp.getWriter()) {
            w.println("<!DOCTYPE html><html lang=\"it\"><head><meta charset=\"UTF-8\"><title>eWF</title>"
                    + "<meta name=\"viewport\" content=\"width=device-width\"></head>"
                    + "<body style=\"font-family:sans-serif;max-width:560px;margin:60px auto;padding:0 16px\">");
            w.println("<h2>" + esc(title) + "</h2><p>" + esc(detail) + "</p>");
            w.println("<p><a href=\"login\">Riprova</a></p></body></html>");
        }
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
