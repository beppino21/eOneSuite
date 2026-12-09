package it.eone.carico.ui;

import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.servizi.OperazioniCaricoService.RigaManuale;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/**
 * Carico manuale (pagina {@code /carico/CaricoManuale.xml}): l'ufficio conduce il carico quando FCS non e'
 * disponibile. Per ogni riga BPM partita, quantita' e peso lordo proposti (dallo stock E e dalla stima): si
 * confermano o si correggono; poi chiusura camion e spedizione (consegne e uscita merci in SAP).
 */
@CCGenClass(expressionBase = "#{d.CaricoManualeUI}")
public class CaricoManualeUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        /** Torna al dettaglio del Viaggio. */
        void tornaAlViaggio();
    }

    private CaricoManualeModello m_modello;
    private final FIXGRIDListBinding<Riga> m_griglia = new FIXGRIDListBinding<>();
    private IListener m_listener;

    public CaricoManualeUI() {
        CaricoUi.get().verificaAccesso().run();
        if (!CaricoUi.get().caricoManualeAmmesso()) {
            throw new SecurityException("Carico manuale non ammesso per questo utente");
        }
    }

    @Override public String getPageName() { return "/carico/CaricoManuale.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.CaricoManualeUI}"; }

    public void prepare(long idViaggio, IListener listener) {
        CaricoUi.Installazione i = CaricoUi.get();
        m_listener = listener;
        m_modello = new CaricoManualeModello(i.operazioni(), i.utenteCollegato(), i.societa(), idViaggio);
        esegui(m_modello::carica, null);
    }

    private void esegui(Runnable azione, String fatto) {
        try {
            azione.run();
            if (fatto != null) Statusbar.outputSuccess(fatto);
        } catch (TransizioneNonAmmessa e) {
            Statusbar.outputError(e.getMessage());
            ricarica();
        } catch (RuntimeException e) {
            Statusbar.outputError("Operazione non riuscita: " + e.getMessage());
            ricarica();
        }
        mostra();
    }

    private void ricarica() {
        try {
            m_modello.carica();
        } catch (RuntimeException ignorata) {
            // il messaggio dell'errore originale e' gia' nella barra di stato
        }
    }

    private void mostra() {
        m_griglia.getItems().clear();
        m_modello.righe().forEach(r -> m_griglia.getItems().add(new Riga(r)));
    }

    // ------------------------------------------------------------------ azioni

    public void onViaggio(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlViaggio(); }
    public void onRileggi(ActionEvent ae) { esegui(m_modello::carica, null); }

    public void onConfermaTutte(ActionEvent ae) {
        esegui(() -> {
            int n = m_modello.confermaTutte();
            Statusbar.outputSuccess(n + " righe confermate con i valori proposti");
        }, null);
    }

    public void onChiudiCamion(ActionEvent ae) {
        long mancanti = m_modello.daConfermare();
        esegui(m_modello::chiudiCamion, "Camion chiuso" + (mancanti == 0 ? "" : ": " + mancanti
                + " righe non confermate restano fuori dalla consegna"));
    }

    public void onRiapriCamion(ActionEvent ae) {
        esegui(m_modello::riapriCamion, "Camion riaperto: le righe si possono correggere");
    }

    public void onSpedisci(ActionEvent ae) {
        esegui(() -> {
            if (m_modello.spedisci()) {
                String um = CaricoUi.get().operazioni().uscitaMerciAutomatica() ? ""
                        : ". Uscita merci da registrare in SAP (backoffice)";
                if (m_modello.avvisi().isEmpty()) {
                    Statusbar.outputSuccess("Consegne create: " + String.join(", ", m_modello.consegne()) + um);
                } else {
                    Statusbar.outputError("Consegne create: " + String.join(", ", m_modello.consegne()) + ". "
                            + String.join("; ", m_modello.avvisi()));
                }
            }
        }, null);
    }

    public void onNonSpedire(ActionEvent ae) { m_modello.lasciaStareSpedizione(); }

    public void onRestituisci(ActionEvent ae) {
        esegui(m_modello::restituisciAFcs, "Viaggio restituito a FCS");
        if (!m_modello.isManuale() && m_listener != null) m_listener.tornaAlViaggio();
    }

    // ------------------------------------------------------------------ binding pagina

    public FIXGRIDListBinding<Riga> getGriglia() { return m_griglia; }

    public String getTitolo() {
        var v = m_modello.viaggio();
        if (v == null) return "Carico manuale";
        return "Carico manuale – Viaggio " + m_modello.idViaggio() + " – "
                + it.eone.carico.core.servizi.GestioneViaggiService.descrivi(v.stato());
    }

    public String getRiepilogo() {
        if (m_modello.viaggio() == null) return "";
        long tot = m_modello.righe().size();
        long fatte = tot - m_modello.daConfermare();
        String consegne = m_modello.consegne().isEmpty() ? "" : " | consegne " + String.join(", ", m_modello.consegne());
        String um = m_modello.isUscitaMerciDaRegistrare() ? " (uscita merci da registrare)" : "";
        return "Righe confermate " + fatte + "/" + tot + " | peso lordo confermato " + Formati.kg(m_modello.pesoConfermatoKg())
                + " kg" + consegne + um;
    }

    public String getAvvisi() { return String.join(" | ", m_modello.avvisi()); }
    public boolean isConAvvisi() { return !m_modello.avvisi().isEmpty(); }


    public boolean isInCarico() { return m_modello.isInCarico(); }
    public boolean isChiuso() { return m_modello.isChiuso(); }
    public boolean isChiediConfermaSpedizione() { return m_modello.isConfermaSpedizione(); }
    public String getTestoSpedisci() {
        return m_modello.isConfermaSpedizione() ? "Si', crea le consegne" : "Spedisci (consegne in SAP)";
    }

    // ------------------------------------------------------------------ righe

    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final CaricoManualeModello.Riga riga;

        Riga(CaricoManualeModello.Riga riga) { this.riga = riga; }

        private RigaManuale d() { return riga.dati(); }

        public String getChi() {
            var s = d().schedulazione();
            return "BPM " + d().idBpm() + " dest. " + d().destinatario() + " – " + s.ordine() + "/" + s.posizione()
                    + "/" + s.schedulazione();
        }
        public String getMateriale() { return d().materiale(); }
        public String getDescrizione() { return d().descrizione() == null ? "" : d().descrizione(); }
        public String getUm() { return d().unitaMisura(); }

        public String getPartita() { return riga.getPartita(); }
        public void setPartita(String v) { riga.setPartita(v); }
        public String getQuantita() { return riga.getQuantita(); }
        public void setQuantita(String v) { riga.setQuantita(v); }
        public String getPesoKg() { return riga.getPesoKg(); }
        public void setPesoKg(String v) { riga.setPesoKg(v); }

        public boolean isModificabile() { return isInCarico(); }
        public String getStato() {
            if (!d().confermata()) return "Da confermare";
            return d().pesoDichiarato() ? "Confermata (peso dichiarato)" : "Caricata da FCS (pesata)";
        }
        public String getColoreStato() {
            if (!d().confermata()) return "#FFF3E0";
            return d().pesoDichiarato() ? "#C8E6C9" : "#BBDEFB";
        }

        public boolean isPuoConfermare() { return isInCarico() && (!d().confermata() || d().pesoDichiarato()); }
        public boolean isPuoAnnullare() { return isInCarico() && d().confermata() && d().pesoDichiarato(); }
        public String getTestoConferma() { return d().confermata() ? "Correggi" : "Conferma"; }

        public void onConferma(ActionEvent ae) { esegui(() -> m_modello.conferma(riga), "Riga confermata"); }
        public void onAnnulla(ActionEvent ae) { esegui(() -> m_modello.annullaConferma(riga), "Conferma tolta"); }
    }
}
