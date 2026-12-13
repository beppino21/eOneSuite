package it.eone.carico.ui;

import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.pagebean.PageBean;
import org.eclnt.util.valuemgmt.ValueManager;

import java.io.Serializable;

/** Popup di anteprima di un PDF (buono, etichette), con il dialogo di stampa del browser. */
@CCGenClass(expressionBase = "#{d.AnteprimaPdfUI}")
public class AnteprimaPdfUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void chiudi();
    }

    private String m_pdf = "";
    private IListener m_listener;

    @Override public String getPageName() { return "/carico/AnteprimaPdf.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.AnteprimaPdfUI}"; }

    public void prepare(byte[] pdf, IListener listener) {
        m_pdf = ValueManager.encodeHexString(pdf);
        m_listener = listener;
    }

    public String getPdf() { return m_pdf; }
    public void setPdf(String v) { m_pdf = v; }

    public void onChiudi(ActionEvent ae) { if (m_listener != null) m_listener.chiudi(); }
}
