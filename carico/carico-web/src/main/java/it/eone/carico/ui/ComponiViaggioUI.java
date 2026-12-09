package it.eone.carico.ui;

import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.ui.CruscottoModello.BpmPrevisto;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * Popup "Componi Viaggio": data di carico, BPM che nasceranno (uno per committente e destinatario), totali.
 * Se il nucleo rifiuta (regole del cliente, righe prese da un altro operatore) il messaggio resta nel popup
 * e non nasce niente.
 */
@CCGenClass(expressionBase = "#{d.ComponiViaggioUI}")
public class ComponiViaggioUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    /** {@code viaggio} null = chiuso senza comporre. */
    public interface IListener extends Serializable {
        void reactOnChiuso(Viaggio viaggio);
    }

    private CruscottoModello m_modello;
    private IListener m_listener;
    private LocalDate m_dataCarico = LocalDate.now();
    private String m_errore = "";
    private final FIXGRIDListBinding<RigaBpm> m_bpm = new FIXGRIDListBinding<>();

    public ComponiViaggioUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/ComponiViaggio.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.ComponiViaggioUI}"; }

    public void prepare(CruscottoModello modello, IListener listener) {
        m_modello = modello;
        m_listener = listener;
        m_bpm.getItems().clear();
        modello.bpmPrevisti().forEach(b -> m_bpm.getItems().add(new RigaBpm(b)));
    }

    public void onConferma(ActionEvent ae) {
        if (m_dataCarico == null) {
            m_errore = "Indica la data di carico";
            return;
        }
        try {
            Viaggio v = m_modello.componi(m_dataCarico);
            if (m_listener != null) m_listener.reactOnChiuso(v);
        } catch (TransizioneNonAmmessa | IllegalStateException e) {
            m_errore = e.getMessage();
        } catch (RuntimeException e) {
            m_errore = "Composizione non riuscita: " + e.getMessage();
            Statusbar.outputError(m_errore);
        }
    }

    public void onAnnulla(ActionEvent ae) {
        if (m_listener != null) m_listener.reactOnChiuso(null);
    }

    public LocalDate getDataCarico() { return m_dataCarico; }
    public void setDataCarico(LocalDate v) { m_dataCarico = v; }
    public String getErrore() { return m_errore; }
    public boolean isConErrore() { return m_errore != null && !m_errore.isBlank(); }
    public String getRiepilogo() {
        var r = m_modello.riepilogo();
        return r.righe() + " righe, " + Formati.kg(r.kg()) + " kg, " + r.pallet() + " pallet"
                + r.lordoStimatoKg().map(l -> ", lordo stimato " + Formati.kg(l) + " kg").orElse("")
                + (r.nonCoperte() > 0 ? " (" + r.nonCoperte() + " righe non coperte)" : "");
    }
    public FIXGRIDListBinding<RigaBpm> getBpm() { return m_bpm; }

    public class RigaBpm extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final BpmPrevisto b;

        RigaBpm(BpmPrevisto b) { this.b = b; }

        public String getCommittente() { return b.committente(); }
        public String getDestinatario() { return b.destinatario(); }
        public String getRighe() { return String.valueOf(b.righe()); }
        public String getKg() { return Formati.kg(b.kg()); }
    }
}
