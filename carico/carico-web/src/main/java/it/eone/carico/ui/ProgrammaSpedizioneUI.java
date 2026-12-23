package it.eone.carico.ui;

import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.ModalPopup;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * Pagina "Programma spedizione" dal menu (18/12): il periodo si sceglie al momento, con la proposta del file
 * ({@code carico.programma.giorni}, da domani), poi si stampa. Lo stesso programma si stampa anche dalla Gestione Viaggi.
 */
@CCGenClass(expressionBase = "#{d.ProgrammaSpedizioneUI}")
public class ProgrammaSpedizioneUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();
    }

    private IListener m_listener;
    private LocalDate m_dal;
    private LocalDate m_al;

    public ProgrammaSpedizioneUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/ProgrammaSpedizione.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.ProgrammaSpedizioneUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        onProposta(null);
    }

    public LocalDate getDal() { return m_dal; }
    public void setDal(LocalDate v) { m_dal = v; }
    public LocalDate getAl() { return m_al; }
    public void setAl(LocalDate v) { m_al = v; }

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }

    /** Il periodo del file: da domani per i giorni indicati. */
    public void onProposta(ActionEvent ae) {
        LocalDate[] p = CaricoUi.get().viaggi().periodoProgrammaProposto(LocalDate.now());
        m_dal = p[0];
        m_al = p[1];
    }

    public void onDomani(ActionEvent ae) {
        m_dal = LocalDate.now().plusDays(1);
        m_al = m_dal;
    }

    public void onSettimana(ActionEvent ae) {
        m_dal = LocalDate.now().plusDays(1);
        m_al = m_dal.plusDays(6);
    }

    public String getProposta() {
        LocalDate[] p = CaricoUi.get().viaggi().periodoProgrammaProposto(LocalDate.now());
        return "Proposta: dal " + Formati.data(p[0]) + " al " + Formati.data(p[1]);
    }

    public void onStampa(ActionEvent ae) {
        byte[] pdf = pdf(m_dal, m_al);
        if (pdf == null) return;
        AnteprimaPdfUI ui = new AnteprimaPdfUI();
        ui.prepare(pdf, () -> closePopup(ui));
        openModalPopup(ui, titolo(m_dal, m_al), 1100, 780, new ModalPopup.IModalPopupListener() {
            @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
        });
    }

    /** Programma compatto (23/12): una tabella sola, una riga per posizione. */
    public void onStampaCompatta(ActionEvent ae) {
        byte[] pdf = pdfCompatto(m_dal, m_al);
        if (pdf == null) return;
        AnteprimaPdfUI ui = new AnteprimaPdfUI();
        ui.prepare(pdf, () -> closePopup(ui));
        openModalPopup(ui, "Compatto – " + titolo(m_dal, m_al), 1100, 780, new ModalPopup.IModalPopupListener() {
            @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
        });
    }

    /** PDF del programma compatto, o null con il motivo nella barra di stato (anche per la Gestione Viaggi). */
    static byte[] pdfCompatto(LocalDate dal, LocalDate al) {
        CaricoUi.Installazione i = CaricoUi.get();
        try {
            var p = i.viaggi().programmaCompatto(i.societa(), dal, al);
            return new it.eone.carico.ui.stampe.ProgrammaCompattoPdf(new it.eone.carico.ui.stampe.CartaIntestata()).crea(p);
        } catch (RuntimeException e) {
            Statusbar.outputError("Programma compatto non stampato: " + e.getMessage());
            return null;
        }
    }

    /** PDF del programma, o null con il motivo nella barra di stato (anche per la Gestione Viaggi). */
    static byte[] pdf(LocalDate dal, LocalDate al) {
        CaricoUi.Installazione i = CaricoUi.get();
        try {
            var p = i.viaggi().programmaSpedizione(i.societa(), dal, al);
            return new it.eone.carico.ui.stampe.ProgrammaSpedizionePdf(new it.eone.carico.ui.stampe.CartaIntestata()).crea(p);
        } catch (RuntimeException e) {
            Statusbar.outputError("Programma spedizione non stampato: " + e.getMessage());
            return null;
        }
    }

    static String titolo(LocalDate dal, LocalDate al) {
        return "Programma spedizione dal " + Formati.data(dal) + " al " + Formati.data(al);
    }
}
