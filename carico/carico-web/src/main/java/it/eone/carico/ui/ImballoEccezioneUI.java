package it.eone.carico.ui;

import it.eone.carico.core.modello.TransizioneNonAmmessa;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.elements.util.ValidValuesBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.util.List;

/**
 * Popup "Imballo della riga" (12/12): imballo di eccezione per una schedulazione, anche su piu' imballi.
 * Collo e bancale si scelgono dalle anagrafiche (Lamplast: ZIMBAL_1 e ZIMBAL_2, solo quelli con la tara).
 */
@CCGenClass(expressionBase = "#{d.ImballoEccezioneUI}")
public class ImballoEccezioneUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    /** {@code esito} null = chiuso senza cambiare niente. */
    public interface IListener extends Serializable {
        void reactOnChiuso(ImballoEccezioneModello.Esito esito);
    }

    private ImballoEccezioneModello m_modello;
    private IListener m_listener;
    private String m_errore = "";
    private final FIXGRIDListBinding<RigaParte> m_parti = new FIXGRIDListBinding<>();
    private final ValidValuesBinding m_colli = new ValidValuesBinding();
    private final ValidValuesBinding m_bancali = new ValidValuesBinding();

    public ImballoEccezioneUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/ImballoEccezione.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.ImballoEccezioneUI}"; }

    public void prepare(ImballoEccezioneModello modello, IListener listener) {
        m_modello = modello;
        m_listener = listener;
        try {
            valori(m_colli, modello.colli(), modello.parti().stream().map(ImballoEccezioneModello.Parte::getCollo).toList());
            valori(m_bancali, modello.bancali(), modello.parti().stream().map(ImballoEccezioneModello.Parte::getBancale).toList());
            if (modello.colli().isEmpty() || modello.bancali().isEmpty()) {
                m_errore = "Elenco di colli e bancali non disponibile: l'imballo di eccezione non si puo' comporre.";
            }
        } catch (RuntimeException e) {
            m_errore = "Elenco di colli e bancali non leggibile: " + e.getMessage();
        }
        mostra();
    }

    /** I valori dell'anagrafica piu' quelli gia' nelle parti (anche se non piu' validi: il salvataggio lo dira'). */
    private static void valori(ValidValuesBinding vvb, List<String> anagrafica, List<String> inUso) {
        vvb.clear();
        java.util.Set<String> tutti = new java.util.TreeSet<>(anagrafica);
        inUso.stream().filter(v -> v != null && !v.isBlank()).forEach(tutti::add);
        tutti.forEach(v -> vvb.addValidValue(v, v));
    }

    private void mostra() {
        m_parti.getItems().clear();
        m_modello.parti().forEach(p -> m_parti.getItems().add(new RigaParte(p)));
    }

    public void onAggiungi(ActionEvent ae) {
        m_modello.aggiungiParte();
        mostra();
    }

    public void onSalva(ActionEvent ae) {
        try {
            ImballoEccezioneModello.Esito e = m_modello.salva(CaricoUi.get().utenteCollegato().get());
            if (m_listener != null) m_listener.reactOnChiuso(e);
        } catch (TransizioneNonAmmessa e) {
            m_errore = e.getMessage();
        } catch (RuntimeException e) {
            m_errore = "Imballo non salvato: " + e.getMessage();
            Statusbar.outputError(m_errore);
        }
    }

    public void onAnagrafica(ActionEvent ae) {
        try {
            ImballoEccezioneModello.Esito e = m_modello.eliminaEccezione();
            if (m_listener != null) m_listener.reactOnChiuso(e);
        } catch (RuntimeException e) {
            m_errore = "Ritorno all'anagrafica non riuscito: " + e.getMessage();
        }
    }

    public void onAnnulla(ActionEvent ae) {
        if (m_listener != null) m_listener.reactOnChiuso(null);
    }

    public String getTitolo() {
        var s = m_modello.riga().schedulazione();
        var r = s.riferimento();
        return "Ordine " + r.ordine() + "/" + r.posizione() + "/" + r.schedulazione() + " – " + s.materiale()
                + (s.descrizione() == null ? "" : " " + s.descrizione()) + " – " + Formati.kg(m_modello.riga().quantita())
                + " " + s.unitaMisura();
    }

    public String getAnagrafica() {
        String d = Formati.dettaglioImballo(m_modello.riga().imballo());
        return d.isEmpty() ? "Imballo attuale: nessuno" : "Imballo attuale: " + d;
    }

    public String getQuadratura() { return m_modello.quadratura(); }
    public boolean isConEccezione() { return m_modello.conEccezione(); }
    public FIXGRIDListBinding<RigaParte> getParti() { return m_parti; }
    public ValidValuesBinding getColliVvb() { return m_colli; }
    public ValidValuesBinding getBancaliVvb() { return m_bancali; }
    public String getErrore() { return m_errore; }
    public boolean isConErrore() { return m_errore != null && !m_errore.isBlank(); }

    public class RigaParte extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final ImballoEccezioneModello.Parte p;

        RigaParte(ImballoEccezioneModello.Parte p) { this.p = p; }

        public String getCollo() { return p.getCollo(); }
        public void setCollo(String v) { p.setCollo(v); }
        public String getBancale() { return p.getBancale(); }
        public void setBancale(String v) { p.setBancale(v); }
        public String getQuantitaPerCollo() { return p.getQuantitaPerCollo(); }
        public void setQuantitaPerCollo(String v) { p.setQuantitaPerCollo(v); }
        public String getColliPerBancale() { return p.getColliPerBancale(); }
        public void setColliPerBancale(String v) { p.setColliPerBancale(v); }
        public String getQuantita() { return p.getQuantita(); }
        public void setQuantita(String v) { p.setQuantita(v); }
        public ValidValuesBinding getColliVvb() { return m_colli; }
        public ValidValuesBinding getBancaliVvb() { return m_bancali; }
        public boolean isTogliAmmesso() { return m_modello.parti().size() > 1; }

        public void onTogli(ActionEvent ae) {
            m_modello.togliParte(p);
            mostra();
        }
    }
}
