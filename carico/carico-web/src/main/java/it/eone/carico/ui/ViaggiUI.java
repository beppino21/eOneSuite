package it.eone.carico.ui;

import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.ui.ViaggiModello.Sintesi;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.List;

/** Lista dei Viaggi (pagina {@code /carico/Viaggi.xml}). Un clic su una riga apre il dettaglio. */
@CCGenClass(expressionBase = "#{d.ViaggiUI}")
public class ViaggiUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void tornaAlMenu();

        void apriViaggio(long idViaggio);
    }

    private final ViaggiModello m_modello;
    private final FIXGRIDListBinding<Riga> m_griglia = new FIXGRIDListBinding<>();
    private IListener m_listener;
    private String m_stato = "";

    public ViaggiUI() {
        CaricoUi.Installazione i = CaricoUi.get();
        i.verificaAccesso().run();
        m_modello = new ViaggiModello(i.viaggi(), i.societa());
    }

    // ------------------------------------------------------------------ programma spedizione (17/12)

    /** Periodo del programma: da domani per i giorni del file (carico.programma.giorni, di base 7). */
    private java.time.LocalDate m_programmaDal = CaricoUi.get().viaggi().periodoProgrammaProposto(LocalDate.now())[0];
    private java.time.LocalDate m_programmaAl = CaricoUi.get().viaggi().periodoProgrammaProposto(LocalDate.now())[1];

    public java.time.LocalDate getProgrammaDal() { return m_programmaDal; }
    public void setProgrammaDal(java.time.LocalDate v) { m_programmaDal = v; }
    public java.time.LocalDate getProgrammaAl() { return m_programmaAl; }
    public void setProgrammaAl(java.time.LocalDate v) { m_programmaAl = v; }

    public void onProgramma(ActionEvent ae) {
        byte[] pdf = ProgrammaSpedizioneUI.pdf(m_programmaDal, m_programmaAl);
        if (pdf == null) return;
        AnteprimaPdfUI ui = new AnteprimaPdfUI();
        ui.prepare(pdf, () -> closePopup(ui));
        openModalPopup(ui, ProgrammaSpedizioneUI.titolo(m_programmaDal, m_programmaAl), 1100, 780,
                new org.eclnt.jsfserver.defaultscreens.ModalPopup.IModalPopupListener() {
                    @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
                });
    }

    /** Programma compatto (23/12): stesso periodo, una tabella sola. */
    public void onProgrammaCompatto(ActionEvent ae) {
        byte[] pdf = ProgrammaSpedizioneUI.pdfCompatto(m_programmaDal, m_programmaAl);
        if (pdf == null) return;
        AnteprimaPdfUI ui = new AnteprimaPdfUI();
        ui.prepare(pdf, () -> closePopup(ui));
        openModalPopup(ui, "Compatto – " + ProgrammaSpedizioneUI.titolo(m_programmaDal, m_programmaAl), 1100, 780,
                new org.eclnt.jsfserver.defaultscreens.ModalPopup.IModalPopupListener() {
                    @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
                });
    }

    @Override public String getPageName() { return "/carico/Viaggi.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.ViaggiUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        m_modello.setDataDa(LocalDate.now().minusDays(7));
        ricarica();
    }

    /**
     * Viaggi verificati in SAP in automatico a ogni lettura della lista: solo quelli con uscita merci ancora da
     * registrare, per non rallentare la lista. Oltre questo numero resta il pulsante "Verifica consegne in SAP".
     */
    private static final int VERIFICA_AUTOMATICA_MAX = 20;

    /** Da richiamare tornando dal dettaglio: i Viaggi possono essere cambiati. */
    public void ricarica() {
        try {
            m_modello.carica();
            if (verificaAutomatica()) {
                m_modello.carica();
            }
            m_griglia.getItems().clear();
            m_modello.righe().forEach(s -> m_griglia.getItems().add(new Riga(s)));
            m_stato = m_modello.righe().size() + " Viaggi";
        } catch (RuntimeException e) {
            m_griglia.getItems().clear();
            m_stato = "";
            Statusbar.outputError("Lettura dei Viaggi non riuscita: " + e.getMessage());
        }
    }

    /**
     * Allinea a SAP i Viaggi in lista con l'uscita merci ancora da registrare (registrata nel frattempo dal backoffice,
     * o consegna cancellata). Vero se ne ha verificato almeno uno; un errore SAP non blocca la lista.
     */
    private boolean verificaAutomatica() {
        CaricoUi.Installazione i = CaricoUi.get();
        if (i.operazioni() == null) return false;
        List<Sintesi> daVerificare = m_modello.righe().stream()
                .filter(s -> s.uscitaMerciDaRegistrare() && !s.consegne().isEmpty())
                .limit(VERIFICA_AUTOMATICA_MAX)
                .toList();
        for (Sintesi s : daVerificare) {
            String e = i.allineaConSap(s.id());
            if (e != null) {
                Statusbar.outputError(e);
                break;
            }
        }
        return !daVerificare.isEmpty();
    }

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }
    public void onCerca(ActionEvent ae) { ricarica(); }

    /**
     * Rilegge da SAP lo stato delle consegne dei Viaggi in lista che aspettano l'uscita merci o sono a camion
     * chiuso con una consegna gia' creata (il backoffice puo' averla registrata o cancellata).
     */
    public void onVerificaSap(ActionEvent ae) {
        CaricoUi.Installazione i = CaricoUi.get();
        int verificati = 0;
        String errore = null;
        for (Sintesi s : m_modello.righe()) {
            if (s.consegne().isEmpty()) continue;
            String e = i.allineaConSap(s.id());
            if (e != null) { errore = e; break; }
            verificati++;
        }
        ricarica();
        if (errore != null) Statusbar.outputError(errore);
        else Statusbar.outputSuccess("Stato delle consegne verificato in SAP per " + verificati + " Viaggi");
    }

    public boolean isVerificaSapPossibile() { return CaricoUi.get().operazioni() != null; }

    public FIXGRIDListBinding<Riga> getGriglia() { return m_griglia; }
    public ViaggiModello getFiltri() { return m_modello; }
    public String getStato() { return m_stato; }

    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final Sintesi s;

        Riga(Sintesi s) { this.s = s; }

        public String getNumero() { return String.valueOf(s.id()); }
        public long getNumeroOrdinamento() { return s.id(); }
        public String getData() { return Formati.data(s.dataCarico()); }
        public long getDataOrdinamento() { return s.dataCarico() == null ? 0 : s.dataCarico().toEpochDay(); }
        /** 17/12: un solo stato del Viaggio; fino al prelievo e' quello della tappa piu' indietro, con il conto. */
        public String getStatoViaggio() { return s.avanzamento().testo(); }
        public String getBpm() { return String.valueOf(s.bpm()); }
        public String getDestinatari() { return s.destinatari(); }
        public String getRighe() { return s.righeCoperte() + "/" + s.righe(); }
        public String getColoreRighe() {
            if (s.righe() == 0) return null;
            return s.righeCoperte() == s.righe() ? "#C8E6C9" : s.righeCoperte() == 0 ? "#FFCDD2" : "#FFCC80";
        }
        public String getKg() { return Formati.kg(s.kg()); }
        public String getPallet() { return String.valueOf(s.pallet()); }
        public String getLordo() { return Formati.kg(s.lordoStimatoKg()); }
        public String getSaturazione() { return s.saturazionePerc().map(p -> p.toPlainString() + " %").orElse(""); }
        public String getColoreSaturazione() { return s.oltreCapacita() ? "#FFCDD2" : null; }
        public String getVettore() { return s.vettore(); }
        public String getTarga() { return s.targa(); }
        public String getAvvisi() { return String.join("; ", s.avvisi()); }
        public String getConsegne() { return s.consegne(); }
        public String getOrdineTrasporto() { return s.ordineTrasporto(); }
        public String getColoreOrdineTrasporto() { return s.ordineTrasportoDaCreare() ? "#FFCC80" : null; }
        public String getColoreConsegne() {
            if (s.consegne().isEmpty()) return null;
            return s.uscitaMerciDaRegistrare() ? "#FFCC80" : "#C8E6C9";
        }

        @Override
        public void onRowExecute() {
            if (m_listener != null) m_listener.apriViaggio(s.id());
        }

        public void onApri(ActionEvent ae) { onRowExecute(); }
    }
}
