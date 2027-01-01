package it.eone.vendite.ui.web;

import it.eone.connect.oidc.OidcClient.Identity;
import it.eone.vendite.ui.NuovoOrdineUI;
import it.eone.vendite.ui.OrdiniUI;
import it.eone.vendite.ui.VenditeUi;
import it.eone.vendite.ui.web.SessioneVendite.Utente;
import it.eone.web.AccessoOidc;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.defaultscreens.Client;
import org.eclnt.jsfserver.pagebean.IPageBean;
import org.eclnt.jsfserver.util.HttpSessionAccess;
import org.eclnt.workplace.IWorkpageDispatcher;
import org.eclnt.workplace.WorkpageDispatchedPageBean;

import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.util.Optional;

/**
 * Unica pagina avviabile dal browser (system.xml): governa l'accesso e mostra, dentro rowpagebeaninclude, il menu e
 * le pagine Vendite. Come OutestUI del carico.
 *
 * <p>Accesso: con l'identity provider configurato si passa da Keycloak (servlet /oidc di eone-web); senza, e solo
 * se il file di configurazione lo chiede ({@code accesso.sviluppo}), si entra senza login.</p>
 */
@CCGenClass(expressionBase = "#{d.OutestUI}")
public class OutestUI extends WorkpageDispatchedPageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    private IPageBean m_contentUI;
    private String m_messaggio = "";
    private String m_appUrl = "";
    private boolean m_oidc;

    public OutestUI(IWorkpageDispatcher dispatcher) {
        super(dispatcher);
        accedi();
    }

    @Override public String getPageName() { return "/Outest.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.OutestUI}"; }

    public IPageBean getContentUI() { return m_contentUI; }
    public String getMessaggio() { return m_messaggio; }
    public boolean isConMessaggio() { return m_contentUI == null && !m_messaggio.isEmpty(); }

    // ------------------------------------------------------------------ accesso

    private void accedi() {
        HttpServletRequest req = HttpSessionAccess.getCurrentRequest();
        HttpSession hs = req == null ? null : req.getSession(false);
        ServletContext ctx = req == null ? null : req.getServletContext();
        ConfigurazioneWebVendite config = ctx == null ? null : AvvioWebVendite.config(ctx);
        if (config == null) {
            m_messaggio = "Webapp non avviata: vedere il log di Tomcat (configurazione, database, ERP).";
            return;
        }
        Optional<AccessoOidc> oidc = AccessoOidc.di(ctx);
        if (oidc.isPresent()) {
            m_oidc = true;
            m_appUrl = oidc.get().appUrl(req);
            Optional<Identity> id = AccessoOidc.identita(hs);
            if (id.isPresent()) {
                entra(new Utente(id.get().username(), id.get().username(), false));
            } else {
                m_messaggio = "Accesso in corso...";
                Client.instance().redirectDialogToURL(m_appUrl + "/oidc/login");
            }
            return;
        }
        if (config.conAccessoSviluppo()) {
            entra(new Utente(config.utenteSviluppo(), config.utenteSviluppo(), true));
            return;
        }
        m_messaggio = "Accesso non configurato: impostare oidc.issuer (Keycloak) oppure, solo in sviluppo,"
                + " accesso.sviluppo nel file di configurazione della webapp (C:\\eone\\vendite).";
    }

    private void entra(Utente u) {
        SessioneVendite.instance().entra(u);
        mostraMenu();
    }

    private void esci() {
        SessioneVendite.instance().esci();
        m_contentUI = null;
        if (m_oidc) {
            Client.instance().redirectDialogToURL(m_appUrl + "/oidc/logout");
            return;
        }
        m_messaggio = "Sei uscito. Ricarica la pagina per rientrare.";
    }

    // ------------------------------------------------------------------ barra utente

    public boolean isUserBarVisible() {
        return SessioneVendite.instance().collegato() && !(m_contentUI instanceof MenuUI);
    }

    public String getUserBar() {
        Utente u = SessioneVendite.instance().utente();
        if (u == null) return "";
        String erp;
        try {
            var i = VenditeUi.get();
            erp = " · societa' " + i.societa() + " · " + i.erp();
        } catch (RuntimeException e) {
            erp = "";
        }
        return "● " + u.nome() + erp + (u.sviluppo() ? " · SVILUPPO, senza login" : "");
    }

    public String getWindowTitle() {
        Utente u = SessioneVendite.instance().utente();
        return u == null ? "Vendite" : "Vendite – " + u.login();
    }

    // ------------------------------------------------------------------ navigazione

    private void mostraMenu() {
        MenuUI ui = new MenuUI();
        ui.prepare(new MenuUI.IListener() {
            private static final long serialVersionUID = 1L;
            @Override public void reactOnMenuChoice(String scelta) { apri(scelta); }
            @Override public void reactOnLogout() { esci(); }
        });
        m_contentUI = ui;
    }

    private void apri(String scelta) {
        if (MenuUI.NUOVO_ORDINE.equals(scelta)) {
            mostraNuovoOrdine();
        } else if (MenuUI.ORDINI.equals(scelta)) {
            mostraOrdini();
        }
    }

    private void mostraNuovoOrdine() {
        NuovoOrdineUI ui = new NuovoOrdineUI();
        ui.prepare(new NuovoOrdineUI.IListener() {
            private static final long serialVersionUID = 1L;
            @Override public void tornaAlMenu() { mostraMenu(); }
            @Override public void apriOrdini() { mostraOrdini(); }
        });
        m_contentUI = ui;
    }

    private void mostraOrdini() {
        OrdiniUI ui = new OrdiniUI();
        ui.prepare(new OrdiniUI.IListener() {
            private static final long serialVersionUID = 1L;
            @Override public void tornaAlMenu() { mostraMenu(); }
            @Override public void nuovoOrdine() { mostraNuovoOrdine(); }
        });
        m_contentUI = ui;
    }
}
