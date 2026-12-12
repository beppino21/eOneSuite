package it.eone.carico.ui;

import it.eone.carico.core.modello.AnagraficaMezzo;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/** Pagina "Mezzi" (12/12): anagrafica dei mezzi con portata, posti pallet, volume e mezzo di TM. */
@CCGenClass(expressionBase = "#{d.MezziUI}")
public class MezziUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();
    }

    private IListener m_listener;
    private MezziModello m_modello;
    private final FIXGRIDListBinding<Riga> m_griglia = new FIXGRIDListBinding<>();

    public MezziUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/Mezzi.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.MezziUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        CaricoUi.Installazione i = CaricoUi.get();
        m_modello = new MezziModello(i.viaggi().mezzi(), i.societa());
        try {
            m_modello.carica();
        } catch (RuntimeException e) {
            Statusbar.outputError("Mezzi non leggibili: " + e.getMessage());
        }
        mostra();
    }

    private void mostra() {
        m_griglia.getItems().clear();
        m_modello.elenco().forEach(m -> m_griglia.getItems().add(new Riga(m)));
    }

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }

    public void onNuovo(ActionEvent ae) { m_modello.nuovo(); }

    public void onSalva(ActionEvent ae) {
        try {
            AnagraficaMezzo m = m_modello.salva();
            mostra();
            Statusbar.outputSuccess("Mezzo " + m.codice() + " salvato");
        } catch (TransizioneNonAmmessa e) {
            Statusbar.outputError(e.getMessage());
        } catch (RuntimeException e) {
            Statusbar.outputError("Mezzo non salvato: " + e.getMessage());
        }
    }

    public void onElimina(ActionEvent ae) {
        try {
            String codice = m_modello.getCodice();
            if (m_modello.elimina()) Statusbar.outputSuccess("Mezzo " + codice + " eliminato (i Viaggi che lo usano restano com'erano)");
            mostra();
        } catch (RuntimeException e) {
            Statusbar.outputError("Mezzo non eliminato: " + e.getMessage());
        }
    }

    public FIXGRIDListBinding<Riga> getGriglia() { return m_griglia; }
    public MezziModello getScheda() { return m_modello; }
    public boolean isEliminabile() { return !m_modello.isNuovo(); }
    public String getTitoloScheda() { return m_modello.isNuovo() ? "Nuovo mezzo" : "Mezzo " + m_modello.getCodice(); }

    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final AnagraficaMezzo m;

        Riga(AnagraficaMezzo m) { this.m = m; }

        public String getCodice() { return m.codice(); }
        public String getDescrizione() { return m.descrizione() == null ? "" : m.descrizione(); }
        public String getPortata() { return Formati.kg(m.portataKg()); }
        public String getPosti() { return String.valueOf(m.postiPallet()); }
        public String getVolume() { return m.volumeM3() == null ? "" : m.volumeM3().stripTrailingZeros().toPlainString(); }
        public String getMezzoTm() { return m.mezzoTm() == null ? "" : m.mezzoTm(); }
        public String getAttivo() { return m.attivo() ? "Si'" : "No"; }
        public String getColore() { return m.attivo() ? null : "#9E9E9E"; }

        @Override
        public void onRowSelect() { m_modello.modifica(m); }
    }
}
