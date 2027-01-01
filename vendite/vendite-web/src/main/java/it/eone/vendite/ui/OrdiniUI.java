package it.eone.vendite.ui;

import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/** Pagina "Ordini": la logica sta in {@link OrdiniModello} (vendite-ui), qui solo CaptainCasa. */
@CCGenClass(expressionBase = "#{d.OrdiniUI}")
public class OrdiniUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();

        void nuovoOrdine();
    }

    private IListener m_listener;
    private OrdiniModello m_modello;
    private final FIXGRIDListBinding<Voce> m_griglia = new FIXGRIDListBinding<>();
    private String m_esito = "";

    public OrdiniUI() {
        VenditeUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/vendite/Ordini.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.OrdiniUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        m_modello = new OrdiniModello(VenditeUi.get());
        onAggiorna(null);
    }

    public void onAggiorna(ActionEvent ae) {
        try {
            m_modello.carica();
        } catch (RuntimeException e) {
            Statusbar.outputError("Ordini non leggibili: " + e.getMessage());
        }
        m_griglia.getItems().clear();
        m_modello.voci().forEach(v -> m_griglia.getItems().add(new Voce(v)));
        m_esito = "";
    }

    public void onInviaOra(ActionEvent ae) {
        try {
            m_modello.inviaOra();
            Statusbar.outputSuccess("Invio chiesto: entro pochi secondi il job elabora gli ordini. Premere Aggiorna.");
        } catch (RuntimeException e) {
            Statusbar.outputError(e.getMessage());
        }
    }

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }

    public void onNuovo(ActionEvent ae) { if (m_listener != null) m_listener.nuovoOrdine(); }

    public OrdiniModello getFiltri() { return m_modello; }
    public FIXGRIDListBinding<Voce> getGriglia() { return m_griglia; }
    public String getRiepilogo() { return m_modello.getRiepilogo(); }
    public String getEsito() { return m_esito; }

    public class Voce extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final OrdiniModello.Voce v;

        Voce(OrdiniModello.Voce v) { this.v = v; }

        public String getId() { return v.idBreve(); }
        public String getCliente() { return v.cliente(); }
        public String getCreato() { return v.creato(); }
        public String getCreatoDa() { return v.creatoDa(); }
        public String getRighe() { return String.valueOf(v.righe()); }
        public String getTotale() { return v.totale(); }
        public String getStato() { return v.stato(); }
        public String getNumeroErp() { return v.numeroErp(); }
        public String getEsitoBreve() { return v.esito().length() > 80 ? v.esito().substring(0, 80) + "…" : v.esito(); }
        public String getColore() { return v.colore(); }

        @Override
        public void onRowSelect() {
            m_esito = "Carrello " + v.carrelloId() + (v.esito().isEmpty() ? "" : " – " + v.esito());
        }
    }
}
