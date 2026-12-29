package it.eone.carico.ui;

import it.eone.anagrafiche.imballi.Collo;
import it.eone.anagrafiche.imballi.ImballiException;
import it.eone.anagrafiche.imballi.RegolaImballo;
import it.eone.anagrafiche.imballi.Supporto;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.elements.util.ValidValuesBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Pagina "Imballi" (28/12, S20): regole, colli e supporti dell'anagrafica comune, con "Prova la risoluzione" e
 * l'elenco delle regole che oggi non risolvono. Compare solo dove gli imballi stanno nell'anagrafica comune.
 */
@CCGenClass(expressionBase = "#{d.ImballiUI}")
public class ImballiUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();
    }

    private IListener m_listener;
    private ImballiModello m_modello;
    private final FIXGRIDListBinding<RigaRegola> m_regole = new FIXGRIDListBinding<>();
    private final FIXGRIDListBinding<RigaCollo> m_colli = new FIXGRIDListBinding<>();
    private final FIXGRIDListBinding<RigaSupporto> m_supporti = new FIXGRIDListBinding<>();
    private String m_problemi = "";

    public ImballiUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/Imballi.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.ImballiUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        CaricoUi.Imballi im = CaricoUi.imballi();
        if (im == null) throw new IllegalStateException("Anagrafica imballi comune non in uso in questa webapp");
        m_modello = new ImballiModello(im.servizio(), im.gruppoMerci(), CaricoUi.get().societa());
        mostra();
    }

    private void mostra() {
        m_regole.getItems().clear();
        m_colli.getItems().clear();
        m_supporti.getItems().clear();
        try {
            switch (m_modello.getVista()) {
                case COLLI -> m_modello.colli().forEach(c -> m_colli.getItems().add(new RigaCollo(c)));
                case SUPPORTI -> m_modello.supporti().forEach(s -> m_supporti.getItems().add(new RigaSupporto(s)));
                default -> m_modello.regole().forEach(r -> m_regole.getItems().add(new RigaRegola(r)));
            }
            var p = m_modello.problemi();
            m_problemi = p.isEmpty() ? "" : "Da sistemare: " + String.join(" · ", p);
        } catch (RuntimeException e) {
            Statusbar.outputError("Imballi non leggibili: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ azioni

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }
    public void onRegole(ActionEvent ae) { m_modello.setVista(ImballiModello.Vista.REGOLE); mostra(); }
    public void onColli(ActionEvent ae) { m_modello.setVista(ImballiModello.Vista.COLLI); mostra(); }
    public void onSupporti(ActionEvent ae) { m_modello.setVista(ImballiModello.Vista.SUPPORTI); mostra(); }
    public void onFiltra(ActionEvent ae) { mostra(); }
    public void onNuovo(ActionEvent ae) { m_modello.nuovo(); }

    public void onSalva(ActionEvent ae) {
        try {
            String esito = m_modello.salva();
            mostra();
            Statusbar.outputSuccess(esito);
        } catch (ImballiException e) {
            Statusbar.outputError(e.getMessage());
        } catch (RuntimeException e) {
            Statusbar.outputError("Non salvato: " + e.getMessage());
        }
    }

    public void onElimina(ActionEvent ae) {
        try {
            if (m_modello.elimina()) Statusbar.outputSuccess("Eliminato");
            mostra();
        } catch (ImballiException e) {
            Statusbar.outputError(e.getMessage());
        } catch (RuntimeException e) {
            Statusbar.outputError("Non eliminato: " + e.getMessage());
        }
    }

    public void onProva(ActionEvent ae) {
        try {
            m_modello.prova();
        } catch (RuntimeException e) {
            Statusbar.outputError("Prova non riuscita: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ stato della pagina

    public ImballiModello getScheda() { return m_modello; }
    public boolean isVistaRegole() { return m_modello.getVista() == ImballiModello.Vista.REGOLE; }
    public boolean isVistaColli() { return m_modello.getVista() == ImballiModello.Vista.COLLI; }
    public boolean isVistaSupporti() { return m_modello.getVista() == ImballiModello.Vista.SUPPORTI; }
    public boolean isVistaArticoli() { return !isVistaRegole(); }
    public String getFontRegole() { return isVistaRegole() ? "weight:bold" : null; }
    public String getFontColli() { return isVistaColli() ? "weight:bold" : null; }
    public String getFontSupporti() { return isVistaSupporti() ? "weight:bold" : null; }
    public boolean isEliminabile() { return !m_modello.isNuovo(); }
    public String getProblemi() { return m_problemi; }
    public boolean isConProblemi() { return !m_problemi.isEmpty(); }

    public String getTitoloScheda() {
        boolean n = m_modello.isNuovo();
        return switch (m_modello.getVista()) {
            case COLLI -> n ? "Nuovo collo" : "Collo " + m_modello.getCodice();
            case SUPPORTI -> n ? "Nuovo supporto" : "Supporto " + m_modello.getCodice();
            default -> n ? "Nuova regola" : "Regola";
        };
    }

    public ValidValuesBinding getColliVvb() {
        ValidValuesBinding vvb = new ValidValuesBinding();
        m_modello.codiciColli().forEach(c -> vvb.addValidValue(c, c));
        return vvb;
    }

    public ValidValuesBinding getSupportiVvb() {
        ValidValuesBinding vvb = new ValidValuesBinding();
        vvb.addValidValue("", "(nessuno: colli sfusi)");
        m_modello.codiciSupporti().forEach(c -> vvb.addValidValue(c, c));
        return vvb;
    }

    public FIXGRIDListBinding<RigaRegola> getRegole() { return m_regole; }
    public FIXGRIDListBinding<RigaCollo> getColli() { return m_colli; }
    public FIXGRIDListBinding<RigaSupporto> getSupporti() { return m_supporti; }

    private static String n(BigDecimal v) { return v == null ? "" : v.stripTrailingZeros().toPlainString().replace('.', ','); }
    private static String t(String v) { return v == null ? "" : v; }
    private static final String GRIGIO = "#9E9E9E";

    // ------------------------------------------------------------------ righe

    public class RigaRegola extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final RegolaImballo r;
        RigaRegola(RegolaImballo r) { this.r = r; }
        public String getLivello() { return r.livello().testo(); }
        public String getCliente() { return t(r.cliente()); }
        public String getMateriale() { return t(r.materiale()); }
        public String getGruppo() { return t(r.gruppoMerci()); }
        public String getCollo() { return r.collo(); }
        public String getQuantita() { return n(r.quantitaPerCollo()); }
        public String getSupporto() { return r.sfusa() ? "sfusi" : r.supporto(); }
        public String getColliPerSupporto() { return r.colliPerSupporto() == null ? "" : String.valueOf(r.colliPerSupporto()); }
        public String getNota() { return t(r.nota()); }
        public String getAttiva() { return r.attiva() ? "Si'" : "No"; }
        public String getColore() { return r.attiva() ? null : GRIGIO; }
        @Override public void onRowSelect() { m_modello.modifica(r); }
    }

    public class RigaCollo extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final Collo c;
        RigaCollo(Collo c) { this.c = c; }
        public String getCodice() { return c.codice(); }
        public String getDescrizione() { return t(c.descrizione()); }
        public String getTara() { return n(c.taraKg()); }
        public String getAttivo() { return c.attivo() ? "Si'" : "No"; }
        public String getColore() { return c.attivo() ? null : GRIGIO; }
        @Override public void onRowSelect() { m_modello.modifica(c); }
    }

    public class RigaSupporto extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final Supporto s;
        RigaSupporto(Supporto s) { this.s = s; }
        public String getCodice() { return s.codice(); }
        public String getDescrizione() { return t(s.descrizione()); }
        public String getTara() { return n(s.taraKg()); }
        public String getMisure() {
            if (s.lunghezzaCm() == null && s.larghezzaCm() == null && s.altezzaMaxCm() == null) return "";
            return (s.lunghezzaCm() == null ? "?" : s.lunghezzaCm()) + " × " + (s.larghezzaCm() == null ? "?" : s.larghezzaCm())
                    + (s.altezzaMaxCm() == null ? "" : ", h max " + s.altezzaMaxCm());
        }
        public String getAttivo() { return s.attivo() ? "Si'" : "No"; }
        public String getColore() { return s.attivo() ? null : GRIGIO; }
        @Override public void onRowSelect() { m_modello.modifica(s); }
    }
}
