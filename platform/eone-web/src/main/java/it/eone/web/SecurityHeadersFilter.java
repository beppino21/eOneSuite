package it.eone.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.function.Function;

/**
 * Intestazioni HTTP di sicurezza su tutte le risposte (tra i primi controlli di qualunque VAPT):
 * <pre>
 *  X-Content-Type-Options: nosniff        il browser non "indovina" il tipo dei file scaricati
 *  X-Frame-Options / CSP frame-ancestors  l'app non puo' essere incorniciata da siti terzi (clickjacking)
 *  Referrer-Policy                        l'URL interno non viene passato a siti esterni
 *  Permissions-Policy                     nessun accesso a camera, microfono, posizione
 *  Strict-Transport-Security              solo su HTTPS (anche dietro proxy con X-Forwarded-Proto)
 * </pre>
 * La Content-Security-Policy delle pagine .risc la imposta CaptainCasa (system.xml).
 *
 * <p>Impostazioni, lette da variabili d'ambiente o proprieta' di sistema con il prefisso indicato nel parametro
 * {@code prefisso} del filtro (es. {@code CARICO_WEB} legge {@code CARICO_WEB_FRAME_ALLOWED}):</p>
 * <pre>
 *  _SECURITY_HEADERS  false = filtro spento (sconsigliato)
 *  _SECURITY_HSTS     false = niente Strict-Transport-Security
 *  _CSP_REPORT_ONLY   policy di prova: il browser non blocca, segnala in console
 *  _FRAME_ALLOWED     SOLO SVILUPPO: origini in piu' che possono incorniciare l'app (anteprima del designer)
 * </pre>
 * Nato da quello di eWF, che legge le stesse impostazioni con il prefisso EWF.
 */
public class SecurityHeadersFilter implements Filter {

    private boolean abilitato = true;
    private boolean hsts = true;
    private String cspReportOnly;
    private String frameAllowed = "";

    @Override
    public void init(FilterConfig cfg) {
        String prefisso = cfg.getInitParameter("prefisso");
        configura(prefisso == null ? "EONE_WEB" : prefisso, SecurityHeadersFilter::impostazione);
    }

    void configura(String prefisso, Function<String, String> lettura) {
        abilitato = !"false".equalsIgnoreCase(lettura.apply(prefisso + "_SECURITY_HEADERS"));
        hsts = !"false".equalsIgnoreCase(lettura.apply(prefisso + "_SECURITY_HSTS"));
        String csp = lettura.apply(prefisso + "_CSP_REPORT_ONLY");
        cspReportOnly = csp == null || csp.isBlank() ? null : csp;
        frameAllowed = origins(lettura.apply(prefisso + "_FRAME_ALLOWED"));
        System.out.println("[SecurityHeadersFilter] abilitato=" + abilitato + " hsts=" + hsts
                + (cspReportOnly != null ? " CSP_REPORT_ONLY=" + cspReportOnly : "")
                + (frameAllowed.isEmpty() ? "" : " incorniciabile anche da: " + frameAllowed));
    }

    private static String impostazione(String nome) {
        String v = System.getProperty(nome);
        return v != null ? v : System.getenv(nome);
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        if (abilitato && res instanceof HttpServletResponse h && req instanceof HttpServletRequest r) {
            h.setHeader("X-Content-Type-Options", "nosniff");
            if (frameAllowed.isEmpty()) {
                h.setHeader("X-Frame-Options", "SAMEORIGIN");
                h.setHeader("Content-Security-Policy", "frame-ancestors 'self'");
            } else {
                // X-Frame-Options non sa elencare piu' origini: vale frame-ancestors
                h.setHeader("Content-Security-Policy", "frame-ancestors 'self' " + frameAllowed);
            }
            h.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
            h.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
            if (hsts && (r.isSecure() || "https".equalsIgnoreCase(r.getHeader("X-Forwarded-Proto")))) {
                h.setHeader("Strict-Transport-Security", "max-age=31536000");
            }
            if (cspReportOnly != null) {
                h.setHeader("Content-Security-Policy-Report-Only", cspReportOnly);
            }
        }
        chain.doFilter(req, res);
    }

    /** Origini separate da virgola o spazio; accetta solo http(s)://host[:porta], il resto viene scartato. */
    static String origins(String raw) {
        StringBuilder out = new StringBuilder();
        for (String o : (raw == null ? "" : raw).split("[,\\s]+")) {
            if (o.isBlank()) {
                continue;
            }
            if (o.matches("https?://[A-Za-z0-9.-]+(:\\d{1,5})?")) {
                if (out.length() > 0) {
                    out.append(' ');
                }
                out.append(o);
            } else {
                System.err.println("[SecurityHeadersFilter] origine non valida ignorata: " + o);
            }
        }
        return out.toString();
    }

    boolean abilitato() {
        return abilitato;
    }

    String frameAllowed() {
        return frameAllowed;
    }

    @Override
    public void destroy() {
    }
}
