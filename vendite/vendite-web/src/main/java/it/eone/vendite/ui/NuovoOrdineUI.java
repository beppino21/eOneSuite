package it.eone.vendite.ui;

import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/** Pagina "Nuovo ordine" da backoffice: la logica sta in {@link NuovoOrdineModello} (vendite-ui), qui solo CaptainCasa. */
@CCGenClass(expressionBase = "#{d.NuovoOrdineUI}")
public class NuovoOrdineUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();

        void apriOrdini();
    }

    private IListener m_listener;
    private NuovoOrdineModello m_modello;
    private final FIXGRIDListBinding<Riga> m_righe = new FIXGRIDListBinding<>();
    private final FIXGRIDListBinding<Passo> m_prezzo = new FIXGRIDListBinding<>();

    public NuovoOrdineUI() {
        VenditeUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/vendite/NuovoOrdine.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.NuovoOrdineUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        m_modello = new NuovoOrdineModello(VenditeUi.get());
        mostra();
    }

    private void mostra() {
        m_righe.getItems().clear();
        m_modello.righe().forEach(r -> m_righe.getItems().add(new Riga(r)));
        m_prezzo.getItems().clear();
        m_modello.derivazione().forEach(p -> m_prezzo.getItems().add(new Passo(p)));
    }

    // ------------------------------------------------------------------ azioni

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }

    public void onOrdini(ActionEvent ae) { if (m_listener != null) m_listener.apriOrdini(); }

    public void onAggiungi(ActionEvent ae) {
        try {
            RigaCarrello r = m_modello.aggiungi();
            mostra();
            Statusbar.outputSuccess("Riga " + r.numero() + " aggiunta: " + r.materiale());
        } catch (RuntimeException e) {
            Statusbar.outputError(e.getMessage());
        }
    }

    public void onConferma(ActionEvent ae) {
        try {
            RichiestaInvio r = m_modello.conferma();
            mostra();
            Statusbar.outputSuccess("Ordine confermato (carrello " + r.carrelloId().substring(0, 8)
                    + "): l'invio all'ERP parte subito, l'esito si vede in Ordini");
        } catch (RuntimeException e) {
            Statusbar.outputError(e.getMessage());
        }
    }

    public void onNuovo(ActionEvent ae) {
        m_modello.nuovo();
        mostra();
    }

    // ------------------------------------------------------------------ lettura

    public NuovoOrdineModello getModello() { return m_modello; }
    public FIXGRIDListBinding<Riga> getRighe() { return m_righe; }
    public FIXGRIDListBinding<Passo> getPrezzo() { return m_prezzo; }
    public String getTotale() { return m_modello.getTotale(); }
    public boolean isConfermabile() { return m_modello.getNumeroRighe() > 0; }
    public boolean isClienteModificabile() { return m_modello.isClienteModificabile(); }

    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final NuovoOrdineModello.RigaVista r;

        Riga(NuovoOrdineModello.RigaVista r) { this.r = r; }

        public String getNumero() { return String.valueOf(r.numero()); }
        public String getMateriale() { return r.materiale(); }
        public String getDescrizione() { return r.descrizione(); }
        public String getInserita() { return r.inserita(); }
        public String getConfezionata() { return r.confezionata(); }
        public String getNetto() { return r.nettoUnitario(); }
        public String getImporto() { return r.importo(); }
        public String getPeso() { return r.peso(); }

        @Override
        public void onRowSelect() {
            m_modello.scegliRiga(r.numero());
            m_prezzo.getItems().clear();
            m_modello.derivazione().forEach(p -> m_prezzo.getItems().add(new Passo(p)));
        }

        public void onRimuovi(ActionEvent ae) {
            try {
                m_modello.rimuovi(r.numero());
                mostra();
            } catch (RuntimeException e) {
                Statusbar.outputError(e.getMessage());
            }
        }
    }

    public class Passo extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final NuovoOrdineModello.PassoVista p;

        Passo(NuovoOrdineModello.PassoVista p) { this.p = p; }

        public String getDescrizione() { return p.descrizione(); }
        public String getValore() { return p.valore(); }
        public String getEffetto() { return p.effettoUnitario(); }
    }
}
