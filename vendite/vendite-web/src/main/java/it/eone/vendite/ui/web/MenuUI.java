package it.eone.vendite.ui.web;

import it.eone.vendite.ui.OrdiniModello;
import it.eone.vendite.ui.VenditeUi;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/** Menu a card, come nel carico: nuovo ordine da backoffice ed elenco degli ordini. */
@CCGenClass(expressionBase = "#{d.MenuUI}")
public class MenuUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String NUOVO_ORDINE = "NUOVO_ORDINE", ORDINI = "ORDINI";

    public interface IListener extends Serializable {
        void reactOnMenuChoice(String scelta);

        void reactOnLogout();
    }

    private IListener m_listener;
    private final FIXGRIDListBinding<Card> m_cards = new FIXGRIDListBinding<>();
    private String m_riepilogo = "";

    public MenuUI() {
        SessioneVendite.verifica();
    }

    @Override public String getPageName() { return "/Menu.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.MenuUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        m_cards.getItems().clear();
        m_cards.getItems().add(new Card(NUOVO_ORDINE, "Nuovo ordine",
                "Cliente e righe, prezzo dal motore con la sua derivazione, confezione a colli interi, conferma"));
        m_cards.getItems().add(new Card(ORDINI, "Ordini",
                "Ordini recenti con lo stato dell'invio all'ERP: creati, da guardare, respinti, prezzo diverso"));
        onAggiorna(null);
    }

    public void onAggiorna(ActionEvent ae) {
        try {
            OrdiniModello o = new OrdiniModello(VenditeUi.get());
            o.carica();
            m_riepilogo = o.getRiepilogo();
        } catch (RuntimeException e) {
            m_riepilogo = "";   // database non raggiungibile: il menu funziona lo stesso
            System.getLogger(MenuUI.class.getName()).log(System.Logger.Level.WARNING,
                    "Riepilogo ordini non letto: " + e.getMessage());
        }
    }

    public String getRiepilogo() { return m_riepilogo; }

    public String getWelcome() {
        var u = SessioneVendite.instance().utente();
        String erp;
        try {
            erp = " · " + VenditeUi.get().erp();
        } catch (RuntimeException e) {
            erp = "";
        }
        return "Vendite" + (u == null ? "" : " – " + u.nome()) + erp + (u != null && u.sviluppo() ? " (SVILUPPO)" : "");
    }

    public FIXGRIDListBinding<Card> getCards() { return m_cards; }

    public void onLogout(ActionEvent ae) {
        if (m_listener != null) m_listener.reactOnLogout();
    }

    public class Card extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final String scelta, titolo, descrizione;

        Card(String scelta, String titolo, String descrizione) {
            this.scelta = scelta;
            this.titolo = titolo;
            this.descrizione = descrizione;
        }

        public String getTitle() { return titolo; }
        public String getDescription() { return descrizione; }
        public String getBackground() { return "#FFFFFF"; }

        public void onSelect(ActionEvent ae) {
            if (m_listener != null) m_listener.reactOnMenuChoice(scelta);
        }
    }
}
