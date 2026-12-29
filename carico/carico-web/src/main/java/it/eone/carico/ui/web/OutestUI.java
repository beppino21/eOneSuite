package it.eone.carico.ui.web;

import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.ui.CruscottoUI;
import it.eone.carico.ui.ViaggiUI;
import it.eone.carico.ui.CaricoManualeUI;
import it.eone.carico.ui.ViaggioUI;
import it.eone.carico.ui.MezziUI;
import it.eone.carico.ui.VettoriUI;
import it.eone.carico.ui.web.SessioneCarico.Utente;
import it.eone.connect.oidc.OidcClient.Identity;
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
 * Unica pagina avviabile dal browser (system.xml): governa l'accesso e mostra, dentro rowpagebeaninclude,
 * il menu e le schermate del carico. Come OutestUI di eWF, in piccolo. Standard: la usano la webapp standard
 * e quelle dei clienti (regola R27); la webapp la indica in system.xml e il Dispatcher la trova in questo pacchetto.
 *
 * <p>Accesso: con l'identity provider configurato si passa da Keycloak (servlet /oidc di eone-web); senza, e solo
 * se il file di configurazione lo chiede ({@code accesso.sviluppo}), si entra senza login. Altrimenti un messaggio.</p>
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
        ConfigurazioneWeb config = ctx == null ? null : AvvioWebCarico.config(ctx);
        if (config == null) {
            m_messaggio = "Webapp non avviata: vedere il log di Tomcat (configurazione, database, SAP).";
            return;
        }
        Optional<AccessoOidc> oidc = AccessoOidc.di(ctx);
        if (oidc.isPresent()) {
            m_oidc = true;
            m_appUrl = oidc.get().appUrl(req);
            Optional<Identity> id = AccessoOidc.identita(hs);
            if (id.isPresent()) {
                // l'identita' resta in sessione fino al logout: CaptainCasa puo' creare la pagina piu' volte
                entra(new Utente(id.get().username(), id.get().username(), false));
            } else {
                System.out.println("[OutestUI] Nessuna identita' nella sessione " + AccessoOidc.shortId(hs)
                        + ": rinvio all'identity provider");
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
                + " accesso.sviluppo nel file di configurazione della webapp (C:\\eone\\carico).";
    }

    private void entra(Utente u) {
        SessioneCarico.instance().entra(u);
        mostraMenu();
    }

    private void esci() {
        SessioneCarico.instance().esci();
        m_contentUI = null;
        if (m_oidc) {
            Client.instance().redirectDialogToURL(m_appUrl + "/oidc/logout");
            return;
        }
        m_messaggio = "Sei uscito. Ricarica la pagina per rientrare.";
    }

    // ------------------------------------------------------------------ barra utente

    public boolean isUserBarVisible() {
        return SessioneCarico.instance().collegato() && !(m_contentUI instanceof MenuUI);
    }

    public String getUserBar() {
        Utente u = SessioneCarico.instance().utente();
        if (u == null) return "";
        return "● " + u.nome() + (u.sviluppo() ? " · SVILUPPO, senza login" : "");
    }

    public String getWindowTitle() {
        Utente u = SessioneCarico.instance().utente();
        return u == null ? "Carico" : "Carico – " + u.login();
    }

    // ------------------------------------------------------------------ navigazione

    private void mostraMenu() {
        MenuUI ui = new MenuUI();
        ui.prepare(new MenuUI.IListener() {
            @Override public void reactOnMenuChoice(String scelta) { apri(scelta); }
            @Override public void reactOnLogout() { esci(); }
        });
        m_contentUI = ui;
    }

    private void apri(String scelta) {
        if (MenuUI.CRUSCOTTO.equals(scelta)) {
            mostraCruscotto();
        } else if (MenuUI.VIAGGI.equals(scelta)) {
            mostraViaggi();
        } else if (MenuUI.VETTORI.equals(scelta)) {
            VettoriUI ui = new VettoriUI();
            ui.prepare(this::mostraMenu);
            m_contentUI = ui;
        } else if (MenuUI.PROGRAMMA.equals(scelta)) {
            it.eone.carico.ui.ProgrammaSpedizioneUI ui = new it.eone.carico.ui.ProgrammaSpedizioneUI();
            ui.prepare(this::mostraMenu);
            m_contentUI = ui;
        } else if (MenuUI.IMBALLI.equals(scelta)) {
            it.eone.carico.ui.ImballiUI ui = new it.eone.carico.ui.ImballiUI();
            ui.prepare(this::mostraMenu);
            m_contentUI = ui;
        } else if (MenuUI.MEZZI.equals(scelta)) {
            MezziUI ui = new MezziUI();
            ui.prepare(this::mostraMenu);
            m_contentUI = ui;
        }
    }

    /** Il cruscotto resta in memoria mentre si guarda un Viaggio aperto da li': al ritorno filtri e posizione restano. */
    private CruscottoUI m_cruscottoUI;

    private void mostraCruscotto() {
        CruscottoUI ui = new CruscottoUI();
        ui.prepare(new CruscottoUI.IListener() {
            private static final long serialVersionUID = 1L;
            @Override public void tornaAlMenu() { m_cruscottoUI = null; mostraMenu(); }
            // il Viaggio appena composto resta nel cruscotto: si apre col bottone "Apri Viaggio" o dalla riga
            @Override public void viaggioCreato(Viaggio viaggio) { }
            @Override public void apriViaggio(long id) { mostraViaggio(id, OutestUI.this::tornaAlCruscotto); }
        });
        m_cruscottoUI = ui;
        m_contentUI = ui;
    }

    private void tornaAlCruscotto() {
        if (m_cruscottoUI == null) {
            mostraCruscotto();
            return;
        }
        m_cruscottoUI.ricaricaMantenendoPosizione();
        m_contentUI = m_cruscottoUI;
    }

    private ViaggiUI m_viaggiUI;

    private void mostraViaggi() {
        if (m_viaggiUI == null) {
            m_viaggiUI = new ViaggiUI();
            m_viaggiUI.prepare(new ViaggiUI.IListener() {
                private static final long serialVersionUID = 1L;
                @Override public void tornaAlMenu() { m_viaggiUI = null; mostraMenu(); }
                @Override public void apriViaggio(long id) { mostraViaggio(id); }
            });
        } else {
            m_viaggiUI.ricarica();
        }
        m_contentUI = m_viaggiUI;
    }

    private void mostraViaggio(long idViaggio) {
        mostraViaggio(idViaggio, this::mostraViaggi);
    }

    /** {@code ritorno}: dove porta "« Lista" (Gestione Viaggi o cruscotto, 15/12). */
    private void mostraViaggio(long idViaggio, SerializableRunnable ritorno) {
        ViaggioUI ui = new ViaggioUI();
        ui.prepare(idViaggio, new ViaggioUI.IListener() {
            private static final long serialVersionUID = 1L;
            @Override public void tornaAllaLista() { ritorno.run(); }
            @Override public void apriCaricoManuale(long id) { mostraCaricoManuale(id, ritorno); }
        });
        m_contentUI = ui;
    }

    private void mostraCaricoManuale(long idViaggio, SerializableRunnable ritorno) {
        CaricoManualeUI ui = new CaricoManualeUI();
        ui.prepare(idViaggio, () -> mostraViaggio(idViaggio, ritorno));
        m_contentUI = ui;
    }

    /** Runnable da tenere nella sessione (le pagine si serializzano con lei). */
    private interface SerializableRunnable extends Runnable, java.io.Serializable { }
}
