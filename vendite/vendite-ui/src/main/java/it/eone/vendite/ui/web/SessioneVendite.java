package it.eone.vendite.ui.web;

import org.eclnt.jsfserver.util.HttpSessionAccess;

import java.io.Serializable;

/** Utente collegato, nella sessione di dialogo CaptainCasa (una per scheda del browser). Come SessioneCarico. */
public final class SessioneVendite implements Serializable {

    private static final long serialVersionUID = 1L;

    public record Utente(String login, String nome, boolean sviluppo) implements Serializable {
    }

    private Utente utente;

    public static SessioneVendite instance() {
        var ds = HttpSessionAccess.getCurrentDialogSession();
        SessioneVendite s = (SessioneVendite) ds.getAttribute(SessioneVendite.class.getName());
        if (s == null) {
            s = new SessioneVendite();
            ds.setAttribute(SessioneVendite.class.getName(), s);
        }
        return s;
    }

    public Utente utente() { return utente; }
    public void entra(Utente u) { utente = u; }
    public void esci() { utente = null; }
    public boolean collegato() { return utente != null; }

    /** Login dell'utente della sessione corrente; null fuori da una richiesta o se non entrato. */
    public static String loginCollegato() {
        try {
            Utente u = instance().utente();
            return u == null ? null : u.login();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Secondo livello di difesa, chiamato dal costruttore di ogni pagina (vedi VenditeUi). */
    public static void verifica() {
        boolean ok;
        try {
            ok = instance().collegato();
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok) {
            System.err.println("[SessioneVendite] Accesso negato: nessun utente collegato");
            throw new SecurityException("Accesso non autorizzato");
        }
    }
}
