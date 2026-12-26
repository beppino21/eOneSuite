package it.eone.carico.ui;

import it.eone.carico.core.modello.AnagraficaVettore;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.porte.ConnettoreSap.Fornitore;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/** Pagina "Vettori" (12/12): fornitori di SAP abilitati come vettori del carico. */
@CCGenClass(expressionBase = "#{d.VettoriUI}")
public class VettoriUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();
    }

    private IListener m_listener;
    private VettoriModello m_modello;
    private final FIXGRIDListBinding<RigaVettore> m_vettori = new FIXGRIDListBinding<>();
    private final FIXGRIDListBinding<RigaFornitore> m_trovati = new FIXGRIDListBinding<>();

    public VettoriUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/Vettori.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.VettoriUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        CaricoUi.Installazione i = CaricoUi.get();
        m_modello = new VettoriModello(i.viaggi().vettori(), i.societa());
        try {
            m_modello.carica();
        } catch (RuntimeException e) {
            Statusbar.outputError("Vettori non leggibili: " + e.getMessage());
        }
        mostra();
    }

    private void mostra() {
        m_vettori.getItems().clear();
        m_modello.elenco().forEach(v -> m_vettori.getItems().add(new RigaVettore(v)));
        m_trovati.getItems().clear();
        m_modello.trovati().forEach(f -> m_trovati.getItems().add(new RigaFornitore(f)));
    }

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }

    /** Ricerca tra tutti i fornitori di SAP (anche senza ruolo Carrier): serve il testo. */
    public void onCerca(ActionEvent ae) {
        cerca(() -> m_modello.cerca(), "Nessun fornitore trovato in SAP");
    }

    /** Ricerca tra i Carrier di SAP (26/12): senza testo li elenca tutti. */
    public void onCercaCarrier(ActionEvent ae) {
        cerca(() -> m_modello.cercaCarrier(), "Nessun fornitore con ruolo Carrier trovato in SAP");
    }

    private void cerca(Runnable ricerca, String nessuno) {
        try {
            ricerca.run();
            if (m_modello.trovati().isEmpty()) Statusbar.outputError(nessuno);
        } catch (TransizioneNonAmmessa e) {
            Statusbar.outputError(e.getMessage());
        } catch (RuntimeException e) {
            Statusbar.outputError("Ricerca in SAP non riuscita: " + e.getMessage());
        }
        mostra();
    }

    public void onAbilitaTutti(ActionEvent ae) {
        esegui(() -> Statusbar.outputSuccess(m_modello.abilitaTutti() + " vettori abilitati da SAP"));
    }

    public boolean isConDaAbilitare() { return !m_modello.daAbilitare().isEmpty(); }
    public String getTestoAbilitaTutti() { return "Abilita tutti (" + m_modello.daAbilitare().size() + ")"; }
    public String getTitoloTrovati() {
        if (m_modello.trovati().isEmpty()) return "";
        int n = m_modello.trovati().size();
        return (m_modello.isTraCarrier() ? "Carrier di SAP" : "Fornitori di SAP") + " trovati: " + n
                + (!m_modello.isTraCarrier() && n >= 50 ? " (i primi 50: restringere la ricerca)" : "");
    }

    /** Valori del file, mostrati nei campi vuoti della finestra del vettore. */
    public String getOraDelFile() {
        return CaricoUi.get().viaggi().oraCaricoPredefinita()
                .map(o -> o.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))).orElse("es. 08:00");
    }
    public String getOreDelFile() { return String.valueOf(CaricoUi.get().viaggi().oreFinestraPredefinite()); }
    public String getNumeroVettori() {
        long attivi = m_modello.elenco().stream().filter(AnagraficaVettore::attivo).count();
        return m_modello.elenco().size() + " vettori, " + attivi + " attivi";
    }

    public void onSalva(ActionEvent ae) {
        esegui(() -> Statusbar.outputSuccess("Vettore " + m_modello.salva().fornitore() + " salvato"));
    }

    public void onAggiornaNome(ActionEvent ae) {
        esegui(() -> Statusbar.outputSuccess("Nome riletto da SAP: " + m_modello.aggiornaNome().descrizione()));
    }

    public void onElimina(ActionEvent ae) {
        esegui(() -> {
            if (m_modello.elimina()) Statusbar.outputSuccess("Vettore tolto (i Viaggi che lo usano tengono il codice)");
        });
    }

    private void esegui(Runnable r) {
        try {
            r.run();
        } catch (TransizioneNonAmmessa e) {
            Statusbar.outputError(e.getMessage());
        } catch (RuntimeException e) {
            Statusbar.outputError("Operazione non riuscita: " + e.getMessage());
        }
        mostra();
    }

    public FIXGRIDListBinding<RigaVettore> getVettori() { return m_vettori; }
    public FIXGRIDListBinding<RigaFornitore> getTrovati() { return m_trovati; }
    public VettoriModello getScheda() { return m_modello; }
    public boolean isConScelto() { return m_modello.scelto() != null; }
    public boolean isConTrovati() { return !m_modello.trovati().isEmpty(); }
    public String getTitoloScheda() {
        return m_modello.scelto() == null ? "Scegliere un vettore nell'elenco" : "Vettore " + m_modello.scelto().descrizione();
    }

    public class RigaVettore extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final AnagraficaVettore v;
        RigaVettore(AnagraficaVettore v) { this.v = v; }
        public String getFornitore() { return v.fornitore(); }
        public String getNome() { return v.nome() == null ? "" : v.nome(); }
        public String getNota() { return v.nota() == null ? "" : v.nota(); }
        public String getAttivo() { return v.attivo() ? "Si'" : "No"; }
        public String getCarrier() { return m_modello.carrier(v.fornitore()); }
        public String getColoreCarrier() { return "No".equals(getCarrier()) ? "#E65100" : getColore(); }
        public String getColore() { return v.attivo() ? null : "#9E9E9E"; }
        /** La finestra del vettore; dove manca, quella del file in grigio (26/12). */
        public String getOraCarico() {
            return v.oraCarico() != null ? v.oraCarico().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                    : CaricoUi.get().viaggi().oraCaricoPredefinita()
                            .map(o -> o.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))).orElse("");
        }
        public String getColoreOra() { return v.oraCarico() == null ? "#9E9E9E" : getColore(); }
        public String getOreFinestra() {
            return String.valueOf(v.oreFinestra() != null ? v.oreFinestra() : CaricoUi.get().viaggi().oreFinestraPredefinite());
        }
        public String getColoreOre() { return v.oreFinestra() == null ? "#9E9E9E" : getColore(); }
        @Override public void onRowSelect() { m_modello.modifica(v); }
    }

    public class RigaFornitore extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final Fornitore f;
        RigaFornitore(Fornitore f) { this.f = f; }
        public String getCodice() { return f.codice(); }
        public String getNome() { return f.nome(); }
        public String getCarrier() { return m_modello.carrier(f.codice()); }
        public String getColoreCarrier() { return "No".equals(getCarrier()) ? "#E65100" : null; }
        public boolean isAbilitabile() { return !m_modello.abilitato(f); }
        public String getTestoAbilita() { return m_modello.abilitato(f) ? "Gia' vettore" : "Abilita come vettore"; }
        public void onAbilita(ActionEvent ae) {
            esegui(() -> Statusbar.outputSuccess("Vettore abilitato: " + m_modello.abilita(f).descrizione()));
        }
    }
}
