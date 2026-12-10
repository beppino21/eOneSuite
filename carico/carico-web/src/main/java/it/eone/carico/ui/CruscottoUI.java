package it.eone.carico.ui;

import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.servizi.Aggregazioni.Gruppo;
import it.eone.carico.core.servizi.RigaCruscotto;
import it.eone.carico.ui.CruscottoModello.Raggruppamento;
import it.eone.carico.ui.CruscottoModello.Riepilogo;
import it.eone.carico.ui.CruscottoModello.Voce;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.ModalPopup;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * Cruscotto di approntamento: filtri, griglia delle schedulazioni aperte con copertura e stime,
 * raggruppamenti, selezione e "Componi Viaggio". Tutta la logica sta in {@link CruscottoModello};
 * qui c'e' solo il collegamento con la pagina {@code /carico/Cruscotto.xml}.
 *
 * <p>Si include come contenuto della pagina principale della webapp (come le pagine di eWF in Outest).</p>
 */
@CCGenClass(expressionBase = "#{d.CruscottoUI}")
public class CruscottoUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;
    private static final String EVIDENZA = "#BBDEFB";

    /** La webapp decide cosa fare dopo: tornare al menu, aprire il Viaggio appena creato. */
    public interface IListener extends Serializable {
        void tornaAlMenu();

        void viaggioCreato(Viaggio viaggio);
    }

    private final CruscottoModello m_modello;
    private final FIXGRIDListBinding<Riga> m_griglia = new FIXGRIDListBinding<>();
    private IListener m_listener;
    private String m_stato = "";

    public CruscottoUI() {
        CaricoUi.Installazione i = CaricoUi.get();
        i.verificaAccesso().run();
        m_modello = new CruscottoModello(i.fonte(), i.societa(), i.stabilimentoPredefinito());
    }

    @Override public String getPageName() { return "/carico/Cruscotto.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.CruscottoUI}"; }

    public void prepare(IListener listener) {
        m_listener = listener;
        // finestra dal file di configurazione (cruscotto.giorniPrima / giorniDopo); senza: 30 giorni prima, 14 dopo
        CaricoUi.Installazione i = CaricoUi.get();
        m_modello.applicaFinestra(i.giorniPrima() == null ? 30 : i.giorniPrima(),
                i.giorniDopo() == null ? 14 : i.giorniDopo(), LocalDate.now());
        ricarica();
    }

    private void ricarica() {
        try {
            // Barra di avanzamento nel "blocker" del client (WebSocket CaptainCasa, attivo di default).
            // Se il canale non c'e', la chiamata non fa nulla e resta la ruota che gira.
            m_modello.carica((testo, percento) -> org.eclnt.jsfserver.defaultscreens.BlockerInfo
                    .sendProgressToClient(testo, Math.max(1, Math.min(100, percento))));
            mostra();
            m_stato = m_modello.righe().size() + " schedulazioni aperte";
        } catch (RuntimeException e) {
            m_griglia.getItems().clear();
            m_stato = "";
            Statusbar.outputError("Lettura da SAP non riuscita: " + e.getMessage());
        }
    }

    /** Ricostruisce le righe della griglia dal modello (dopo filtri, raggruppamento o selezione). */
    private void mostra() {
        m_griglia.getItems().clear();
        for (Voce v : m_modello.voci()) {
            m_griglia.getItems().add(new Riga(v));
        }
    }

    // ------------------------------------------------------------------ azioni

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }
    public void onCerca(ActionEvent ae) { ricarica(); }
    public void onNessuno(ActionEvent ae) { raggruppa(Raggruppamento.NESSUNO); }
    public void onPerDestinatario(ActionEvent ae) { raggruppa(Raggruppamento.DESTINATARIO); }
    public void onPerDestinatarioEData(ActionEvent ae) { raggruppa(Raggruppamento.DESTINATARIO_DATA); }
    public void onPerZona(ActionEvent ae) { raggruppa(Raggruppamento.ZONA); }
    public void onPerZonaEData(ActionEvent ae) { raggruppa(Raggruppamento.ZONA_DATA); }
    public void onDeselezionaTutto(ActionEvent ae) { m_modello.deselezionaTutto(); mostra(); }

    private void raggruppa(Raggruppamento r) {
        m_modello.setRaggruppamento(r);
        mostra();
    }

    public void onComponi(ActionEvent ae) {
        if (m_modello.selezionate().isEmpty()) {
            Statusbar.outputError("Seleziona almeno una riga");
            return;
        }
        ComponiViaggioUI ui = new ComponiViaggioUI();
        ui.prepare(m_modello, esito -> {
            closePopup(ui);
            if (esito != null) {
                mostra();
                m_stato = m_modello.righe().size() + " schedulazioni aperte";
                Statusbar.outputSuccess("Viaggio " + esito.id().map(String::valueOf).orElse("") + " creato con "
                        + esito.bpm().size() + " BPM");
                if (m_listener != null) m_listener.viaggioCreato(esito);
            }
        });
        openModalPopup(ui, "Componi Viaggio", 640, 420, new ModalPopup.IModalPopupListener() {
            @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
        });
    }

    // ------------------------------------------------------------------ binding pagina

    public FIXGRIDListBinding<Riga> getGriglia() { return m_griglia; }
    public String getStato() { return m_stato; }
    public String getAvvisoArretrate() { return m_modello.avvisoArretrate(); }
    public boolean isConArretrate() { return !m_modello.avvisoArretrate().isEmpty(); }
    public CruscottoModello getFiltri() { return m_modello; }

    public String getRiepilogo() {
        Riepilogo r = m_modello.riepilogo();
        if (r.righe() == 0) return "Nessuna riga selezionata";
        String lordo = r.lordoStimatoKg().map(l -> " | lordo stimato " + Formati.kg(l) + " kg").orElse(" | lordo stimato incompleto");
        String scoperte = r.nonCoperte() > 0 ? " | " + r.nonCoperte() + " non coperte" : "";
        return r.righe() + " righe | " + Formati.kg(r.kg()) + " kg | " + r.pallet() + " pallet" + lordo + scoperte;
    }

    public String getNessunoBg() { return evidenzia(Raggruppamento.NESSUNO); }
    public String getPerDestinatarioBg() { return evidenzia(Raggruppamento.DESTINATARIO); }
    public String getPerDestinatarioEDataBg() { return evidenzia(Raggruppamento.DESTINATARIO_DATA); }
    public String getPerZonaBg() { return evidenzia(Raggruppamento.ZONA); }
    public String getPerZonaEDataBg() { return evidenzia(Raggruppamento.ZONA_DATA); }

    private String evidenzia(Raggruppamento r) { return m_modello.getRaggruppamento() == r ? EVIDENZA : null; }

    // ------------------------------------------------------------------ riga della griglia

    /** Una riga: intestazione di gruppo (in grassetto, con il bottone che seleziona il gruppo) o schedulazione. */
    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final Voce voce;

        Riga(Voce voce) { this.voce = voce; }

        private RigaCruscotto r() { return voce.riga(); }
        private Gruppo g() { return voce.gruppo(); }

        public boolean isGruppo() { return voce.isGruppo(); }
        public boolean isSchedulazione() { return !voce.isGruppo(); }

        public boolean isSelezionata() {
            return isGruppo() ? m_modello.isGruppoSelezionato(g()) : m_modello.isSelezionata(r());
        }

        public void setSelezionata(boolean v) {
            if (isGruppo()) {
                if (v != m_modello.isGruppoSelezionato(g())) m_modello.cambiaSelezioneGruppo(g());
            } else {
                m_modello.seleziona(r(), v);
            }
        }

        /** La spunta di un gruppo cambia anche le sue righe: si ridisegna la griglia. */
        public void onSelezione(ActionEvent ae) { mostra(); }

        public String getSfondo() { return isGruppo() ? "#ECEFF1" : (isSelezionata() ? "#E3F2FD" : null); }
        public String getCarattere() { return isGruppo() ? "weight:bold" : null; }

        public String getConsegna() {
            return isGruppo() ? g().chiave() + " (" + g().righe().size() + ")" : Formati.data(r().schedulazione().dataConsegna());
        }
        public long getConsegnaOrdinamento() {
            return isGruppo() || r().schedulazione().dataConsegna() == null ? 0 : r().schedulazione().dataConsegna().toEpochDay();
        }
        public String getOrdine() {
            if (isGruppo()) return "";
            var rif = r().schedulazione().riferimento();
            return rif.ordine() + "/" + rif.posizione() + "/" + rif.schedulazione();
        }
        public String getOrdineCliente() { return isGruppo() ? "" : testo(r().schedulazione().ordineCliente()); }
        public String getCommittente() { return isGruppo() ? "" : testo(r().schedulazione().committente()); }
        public String getDestinatario() { return isGruppo() ? "" : testo(r().schedulazione().destinatario()); }
        public String getZona() { return isGruppo() ? "" : testo(r().schedulazione().zona()); }
        public String getMateriale() { return isGruppo() ? "" : testo(r().schedulazione().materiale()); }
        public String getDescrizione() { return isGruppo() ? "" : testo(r().schedulazione().descrizione()); }
        public String getKg() { return Formati.kg(isGruppo() ? g().quantitaTotale() : r().quantita()); }
        public String getLordoSap() { return isGruppo() ? "" : Formati.kg(r().schedulazione().pesoLordoSapKg()); }
        public String getLordoStimato() { return Formati.kg(isGruppo() ? g().pesoLordoStimatoKg() : r().pesoLordoStimatoKg()); }
        public String getPallet() {
            if (isGruppo()) return String.valueOf(g().pallet());
            return r().pallet().map(String::valueOf).orElse("");
        }
        public String getCopertura() {
            if (isGruppo()) return g().righeNonCoperte() == 0 ? "" : g().righeNonCoperte() + " non coperte";
            String testo = Formati.copertura(r().esito());
            // in parte coperta: quanto c'e' in stock E rispetto al fabbisogno (es. "Parziale 190/200")
            return r().esito() == it.eone.carico.core.regole.EsitoCopertura.PARZIALE
                    ? testo + " " + Formati.kg(r().copertura().disponibile()) + "/" + Formati.kg(r().quantita())
                    : testo;
        }
        public String getColoreCopertura() { return isGruppo() ? null : Formati.coloreCopertura(r().esito()); }
        public String getPartita() {
            if (isGruppo()) return "";
            // senza proposta si mostrano tra parentesi le partite in stock E della posizione
            return r().copertura().proposta().map(p -> p.partita()).orElseGet(() -> {
                var c = r().copertura().candidate();
                return c.isEmpty() ? "" : "(" + String.join(", ", c.stream().map(p -> p.partita()).toList()) + ")";
            });
        }
        public String getStockLibero() { return isGruppo() ? "" : Formati.kg(r().stockLibero()); }
        public String getImballo() { return isGruppo() ? "" : Formati.imballo(r().imballo()); }
        public String getBlocco() { return isGruppo() ? "" : testo(r().schedulazione().blocco()); }
        public String getColoreBlocco() { return isGruppo() || !r().schedulazione().bloccata() ? getSfondo() : "#FFCDD2"; }
        public String getImballoMancante() {
            return isGruppo() || r().stima().isPresent() ? "" : "Imballo non definito";
        }

        private String testo(String s) { return s == null ? "" : s; }
    }
}
