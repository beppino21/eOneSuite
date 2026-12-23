package it.eone.carico.ui;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.regole.EsitoCopertura;
import it.eone.carico.core.servizi.PreparazioneCaricoService.DettaglioPosizione;
import it.eone.carico.core.servizi.PreparazioneCaricoService.RigaDettaglio;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Popup in sola lettura (23/12): le schedulazioni di una posizione d'ordine, cioe' le date del piano di produzione,
 * con quanto e' gia' consegnato, quanto resta e come lo stock E della posizione le copre (prima le piu' vicine).
 * Si lavora per posizione; questo serve a capire perche' una posizione e' coperta in parte.
 */
@CCGenClass(expressionBase = "#{d.DettaglioPosizioneUI}")
public class DettaglioPosizioneUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        void chiudi();
    }

    private DettaglioPosizione m_dettaglio;
    private IListener m_listener;
    private final FIXGRIDListBinding<Riga> m_righe = new FIXGRIDListBinding<>();

    @Override public String getPageName() { return "/carico/DettaglioPosizione.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.DettaglioPosizioneUI}"; }

    /** Legge il dettaglio dalla posizione; un errore di SAP diventa la nota del popup. */
    public void prepare(RiferimentoSchedulazione posizione, IListener listener) {
        m_listener = listener;
        try {
            m_dettaglio = CaricoUi.get().viaggi().dettaglioPosizione(posizione);
        } catch (RuntimeException e) {
            m_dettaglio = new DettaglioPosizione(RiferimentoSchedulazione.posizione(posizione.ordine(), posizione.posizione()),
                    null, null, null, java.util.List.of(), null, null, "Dettaglio non letto da SAP: " + e.getMessage());
        }
        m_righe.getItems().clear();
        m_dettaglio.righe().forEach(r -> m_righe.getItems().add(new Riga(r)));
    }

    public FIXGRIDListBinding<Riga> getRighe() { return m_righe; }

    public String getTitolo() {
        DettaglioPosizione d = m_dettaglio;
        return "Posizione " + d.posizione() + (d.materiale() == null ? "" : " – " + d.materiale())
                + (d.descrizione() == null ? "" : " " + d.descrizione());
    }

    public String getRiepilogo() {
        DettaglioPosizione d = m_dettaglio;
        BigDecimal aperta = d.righe().stream().map(RigaDettaglio::aperta).reduce(BigDecimal.ZERO, BigDecimal::add);
        String um = d.unitaMisura() == null ? "" : " " + d.unitaMisura();
        StringBuilder s = new StringBuilder("Da consegnare " + Formati.kg(aperta) + um);
        if (d.stockE() != null) s.append(" · in stock E ").append(Formati.kg(d.stockE())).append(um);
        if (d.confermataSap() != null) s.append(" · confermati da SAP ").append(Formati.kg(d.confermataSap())).append(um);
        return s.toString();
    }

    public String getNota() { return m_dettaglio.nota() == null ? "" : m_dettaglio.nota(); }
    public boolean isConNota() { return m_dettaglio.nota() != null; }

    public void onChiudi(ActionEvent ae) { if (m_listener != null) m_listener.chiudi(); }

    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final RigaDettaglio r;

        Riga(RigaDettaglio r) { this.r = r; }

        public String getNumero() { return r.numero(); }
        public String getData() { return Formati.data(r.data()); }
        public String getRichiesta() { return Formati.kg(r.richiesta()); }
        public String getConsegnata() { return r.consegnata().signum() == 0 ? "" : Formati.kg(r.consegnata()); }
        public String getAperta() { return Formati.kg(r.aperta()); }
        public String getCopertura() {
            if (r.aperta().signum() == 0) return "Consegnata";
            return r.copertura() == null ? "" : Formati.copertura(r.copertura());
        }
        public String getColoreCopertura() {
            if (r.aperta().signum() == 0) return "#ECEFF1";
            EsitoCopertura e = r.copertura();
            return e == null ? null : Formati.coloreCopertura(e);
        }
    }
}
