package it.eone.carico.ui.web;

import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/** Menu a card, come in eWF: cruscotto di approntamento e gestione dei Viaggi. */
@CCGenClass(expressionBase = "#{d.MenuUI}")
public class MenuUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String CRUSCOTTO = "CRUSCOTTO", VIAGGI = "VIAGGI", MEZZI = "MEZZI", VETTORI = "VETTORI";

    public interface IListener extends Serializable {
        void reactOnMenuChoice(String scelta);

        void reactOnLogout();
    }

    private IListener m_listener;
    private final FIXGRIDListBinding<Card> m_cards = new FIXGRIDListBinding<>();

    public MenuUI() {
        SessioneCarico.verifica();
    }

    @Override public String getPageName() { return "/Menu.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.MenuUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        m_cards.getItems().clear();
        m_cards.getItems().add(new Card(CRUSCOTTO, "Cruscotto di approntamento",
                "Schedulazioni aperte con copertura e stock, raggruppamenti, composizione del Viaggio"));
        m_cards.getItems().add(new Card(VIAGGI, "Gestione Viaggi",
                "Viaggi composti: trasporto, BPM e righe, copertura, prelievo, disponibilita' per il carico"));
        m_cards.getItems().add(new Card(MEZZI, "Mezzi",
                "Anagrafica dei mezzi: portata, posti pallet, volume e mezzo di TM, per la scelta nel Viaggio"));
        m_cards.getItems().add(new Card(VETTORI, "Vettori",
                "Fornitori di SAP abilitati come vettori, per la scelta nel Viaggio"));
    }

    public String getWelcome() {
        var u = SessioneCarico.instance().utente();
        return "Preparazione carico" + (u == null ? "" : " – " + u.nome()) + (u != null && u.sviluppo() ? " (SVILUPPO)" : "");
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
