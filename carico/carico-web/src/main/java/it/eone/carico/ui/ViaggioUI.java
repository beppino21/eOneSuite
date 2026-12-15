package it.eone.carico.ui;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.ui.ViaggioModello.Voce;
import org.eclnt.editor.annotations.CCGenClass;
import org.eclnt.jsfserver.base.faces.event.ActionEvent;
import org.eclnt.jsfserver.defaultscreens.ModalPopup;
import org.eclnt.jsfserver.defaultscreens.Statusbar;
import org.eclnt.jsfserver.elements.impl.FIXGRIDItem;
import org.eclnt.jsfserver.elements.impl.FIXGRIDListBinding;
import org.eclnt.jsfserver.pagebean.PageBean;

import java.io.Serializable;

/**
 * Dettaglio di un Viaggio (pagina {@code /carico/Viaggio.xml}): testata del trasporto, BPM con le loro righe,
 * azioni secondo lo stato. All'apertura rilegge lo stock E e riapplica la copertura.
 */
@CCGenClass(expressionBase = "#{d.ViaggioUI}")
public class ViaggioUI extends PageBean implements Serializable {

    private static final long serialVersionUID = 1L;

    public interface IListener extends Serializable {
        /** Torna alla lista (il Viaggio puo' essere cambiato o annullato). */
        void tornaAllaLista();

        /** Apre la schermata del carico manuale (FCS non disponibile). */
        void apriCaricoManuale(long idViaggio);
    }

    private ViaggioModello m_modello;
    private final FIXGRIDListBinding<Riga> m_griglia = new FIXGRIDListBinding<>();
    private IListener m_listener;

    public ViaggioUI() {
        CaricoUi.get().verificaAccesso().run();
    }

    @Override public String getPageName() { return "/carico/Viaggio.xml"; }
    @Override public String getRootExpressionUsedInPage() { return "#{d.ViaggioUI}"; }

    public void prepare(long idViaggio, IListener listener) {
        CaricoUi.Installazione i = CaricoUi.get();
        m_listener = listener;
        m_modello = new ViaggioModello(i.viaggi(), i.societa(), idViaggio);
        String avviso = i.allineaConSap(idViaggio);   // uscite merci o cancellazioni fatte dal backoffice in SAP
        esegui(() -> m_modello.carica(true), null);
        if (avviso != null) Statusbar.outputError(avviso);
    }

    /** Esegue un'azione: se il nucleo la rifiuta il motivo va nella barra di stato e la pagina si rilegge. */
    private void esegui(Runnable azione, String fatto) {
        try {
            azione.run();
            if (fatto != null) Statusbar.outputSuccess(fatto);
        } catch (it.eone.carico.core.servizi.AllineamentoSap.ViaggioNonAllineato e) {
            Statusbar.outputError(e.getMessage());
            ricaricaSenzaStock();
            m_modello.registraAnomalie(e.anomalie());
        } catch (TransizioneNonAmmessa e) {
            Statusbar.outputError(e.getMessage());
            ricaricaSenzaStock();
        } catch (RuntimeException e) {
            Statusbar.outputError("Operazione non riuscita: " + e.getMessage());
            ricaricaSenzaStock();
        }
        mostra();
    }

    private void ricaricaSenzaStock() {
        try {
            m_modello.carica(false);
        } catch (RuntimeException ignorata) {
            // il messaggio dell'errore originale e' gia' nella barra di stato
        }
    }

    private void mostra() {
        m_griglia.getItems().clear();
        if (m_modello.viaggio() != null) {
            m_modello.voci().forEach(v -> m_griglia.getItems().add(new Riga(v)));
        }
    }

    // ------------------------------------------------------------------ azioni di testata

    public void onLista(ActionEvent ae) { if (m_listener != null) m_listener.tornaAllaLista(); }
    /** Rilegge da SAP lo stato delle consegne del Viaggio (uscita merci registrata o consegna cancellata in SAP). */
    public void onVerificaSap(ActionEvent ae) {
        String errore = CaricoUi.get().allineaConSap(m_modello.viaggio().id().orElseThrow());
        ricaricaSenzaStock();
        mostra();
        if (errore != null) Statusbar.outputError(errore);
        else Statusbar.outputSuccess("Stato delle consegne verificato in SAP");
    }

    /** Il pulsante ha senso solo se il Viaggio ha consegne in SAP. */
    public boolean isVerificaSapPossibile() {
        return CaricoUi.get().operazioni() != null && m_modello.viaggio() != null
                && m_modello.viaggio().bpm().stream().anyMatch(b -> b.consegna().isPresent());
    }

    public void onAggiornaStock(ActionEvent ae) { esegui(() -> m_modello.carica(true), "Stock E riletto, copertura ricalcolata"); }
    public void onSalvaTestata(ActionEvent ae) { esegui(m_modello::salvaTestata, "Dati del trasporto salvati"); }
    public void onDisponibile(ActionEvent ae) { esegui(m_modello::rendiDisponibile, "Viaggio disponibile per il carico"); }
    public void onRiapri(ActionEvent ae) { esegui(m_modello::riapri, "Viaggio riaperto"); }

    public void onAnnulla(ActionEvent ae) {
        try {
            if (m_modello.annulla()) {
                Statusbar.outputSuccess("Viaggio " + m_modello.idViaggio() + " annullato: le righe tornano nel cruscotto");
                if (m_listener != null) m_listener.tornaAllaLista();
            }
        } catch (RuntimeException e) {
            m_modello.lasciaStareAnnullamento();
            Statusbar.outputError(e.getMessage());
        }
    }

    public void onNonAnnullare(ActionEvent ae) { m_modello.lasciaStareAnnullamento(); }

    // ------------------------------------------------------------------ carico manuale (FCS non disponibile)

    public void onCaricoManuale(ActionEvent ae) {
        CaricoUi.Installazione i = CaricoUi.get();
        try {
            if (m_modello.avviaCaricoManuale(i.operazioni(), i.utenteCollegato().get())) {
                Statusbar.outputSuccess("Carico manuale avviato: FCS non puo' piu' modificare il Viaggio");
                apriCaricoManuale();
            }
            // altrimenti la pagina mostra la richiesta di conferma (isChiediConfermaManuale)
        } catch (RuntimeException e) {
            m_modello.lasciaStareCaricoManuale();
            Statusbar.outputError(e.getMessage());
            ricaricaSenzaStock();
            if (e instanceof it.eone.carico.core.servizi.AllineamentoSap.ViaggioNonAllineato n) {
                m_modello.registraAnomalie(n.anomalie());
            }
            mostra();
        }
    }

    public void onNonCaricoManuale(ActionEvent ae) { m_modello.lasciaStareCaricoManuale(); }

    public void onApriCaricoManuale(ActionEvent ae) { apriCaricoManuale(); }

    private void apriCaricoManuale() {
        if (m_listener != null) m_listener.apriCaricoManuale(m_modello.idViaggio());
    }

    // ------------------------------------------------------------------ binding pagina

    public ViaggioModello getTestata() { return m_modello; }
    public FIXGRIDListBinding<Riga> getGriglia() { return m_griglia; }

    public String getTitolo() {
        var v = m_modello.viaggio();
        if (v == null) return "Viaggio";
        return "Viaggio " + m_modello.idViaggio() + " – " + GestioneViaggiService.descrivi(v.stato())
                + (v.conduzione() == it.eone.carico.core.modello.Conduzione.MANUALE ? " – carico MANUALE (ufficio)" : "");
    }

    public String getAvvisoAllineamento() { return m_modello.viaggio() == null ? "" : m_modello.avvisoAllineamento(); }
    public boolean isConAvvisoAllineamento() { return !getAvvisoAllineamento().isEmpty(); }

    /** Elenco dei mezzi per la scelta nella testata (anagrafica attiva). */
    public org.eclnt.jsfserver.elements.util.ValidValuesBinding getMezziVvb() {
        org.eclnt.jsfserver.elements.util.ValidValuesBinding vvb = new org.eclnt.jsfserver.elements.util.ValidValuesBinding();
        if (m_modello.viaggio() != null) {
            m_modello.mezziProponibili().forEach(vvb::addValidValue);
        }
        return vvb;
    }

    public String getAvvisoTrasporto() { return m_modello == null || m_modello.viaggio() == null ? "" : m_modello.avvisoTrasporto(); }
    public boolean isConAvvisoTrasporto() { return !getAvvisoTrasporto().isEmpty(); }

    public String getAvvisoCarrier() { return m_modello == null || m_modello.viaggio() == null ? "" : m_modello.avvisoCarrier(); }
    public boolean isConAvvisoCarrier() { return !getAvvisoCarrier().isEmpty(); }

    /** Elenco dei vettori abilitati per vettore e vettore 2. */
    public org.eclnt.jsfserver.elements.util.ValidValuesBinding getVettoriVvb() {
        return vettoriVvb(m_modello.viaggio() == null ? null : m_modello.getVettore());
    }

    public org.eclnt.jsfserver.elements.util.ValidValuesBinding getVettori2Vvb() {
        return vettoriVvb(m_modello.viaggio() == null ? null : m_modello.getVettore2());
    }

    private org.eclnt.jsfserver.elements.util.ValidValuesBinding vettoriVvb(String attuale) {
        org.eclnt.jsfserver.elements.util.ValidValuesBinding vvb = new org.eclnt.jsfserver.elements.util.ValidValuesBinding();
        if (m_modello.viaggio() != null) {
            m_modello.vettoriProponibili(attuale).forEach(vvb::addValidValue);
        }
        return vvb;
    }

    // ------------------------------------------------------------------ stampe (12/12)

    /** Buono di preparazione merci del Viaggio (un documento, una rottura per tappa). */
    public void onBuono(ActionEvent ae) {
        stampa("Buono preparazione merci", () -> {
            var d = CaricoUi.get().viaggi().documenti();
            return new it.eone.carico.ui.stampe.BuonoPdf(new it.eone.carico.ui.stampe.CartaIntestata())
                    .crea(d.buono(m_modello.viaggio()));
        });
    }

    /** Etichette pallet di tutto il Viaggio (due copie per foglio, un foglio per pallet). */
    public void onEtichette(ActionEvent ae) {
        etichette(null, "Etichette pallet");
    }

    private void etichette(Long idBpm, String titolo) {
        stampa(titolo, () -> {
            var d = CaricoUi.get().viaggi().documenti();
            return new it.eone.carico.ui.stampe.EtichettePdf(new it.eone.carico.ui.stampe.CartaIntestata())
                    .crea(d.etichette(m_modello.viaggio(), idBpm, null));
        });
    }

    private void stampa(String titolo, java.util.function.Supplier<byte[]> pdf) {
        byte[] contenuto;
        try {
            contenuto = pdf.get();
        } catch (TransizioneNonAmmessa e) {
            Statusbar.outputError(e.getMessage());
            return;
        } catch (RuntimeException e) {
            Statusbar.outputError("Stampa non riuscita: " + e.getMessage());
            return;
        }
        AnteprimaPdfUI ui = new AnteprimaPdfUI();
        ui.prepare(contenuto, () -> closePopup(ui));
        openModalPopup(ui, titolo + " – Viaggio " + m_modello.viaggio().id().orElse(0L), 1100, 780,
                new ModalPopup.IModalPopupListener() {
                    @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
                });
    }

    /** Buono ed etichette solo con il Viaggio coperto da stock (decisione 15/12). */
    public boolean isStampabile() {
        return m_modello.viaggio() != null && it.eone.carico.core.stampe.DocumentiCarico.coperto(m_modello.viaggio().bpm());
    }

    public String getCapienza() { return m_modello.viaggio() == null ? "" : m_modello.capienza(); }
    public boolean isConCapienza() { return !getCapienza().isEmpty(); }
    public String getColoreCapienza() { return m_modello.viaggio() != null && m_modello.oltreCapienza() ? "#B00020" : "#1B5E20"; }

    public String getRiepilogo() {
        var v = m_modello.viaggio();
        if (v == null) return "";
        var s = ViaggiModello.sintesi(v);
        return s.bpm() + " BPM | righe coperte " + s.righeCoperte() + "/" + s.righe() + " | " + Formati.kg(s.kg()) + " kg | "
                + s.pallet() + " pallet | lordo stimato " + (s.lordoStimatoKg().isPresent() ? Formati.kg(s.lordoStimatoKg()) + " kg" : "incompleto")
                + s.saturazionePerc().map(p -> " | saturazione " + p.toPlainString() + " %").orElse("")
                + (s.avvisi().isEmpty() ? "" : " | " + String.join("; ", s.avvisi()));
    }

    public boolean isTestataModificabile() { return m_modello.viaggio() != null && m_modello.isTestataModificabile(); }
    public boolean isInComposizione() { return m_modello.viaggio() != null && m_modello.isInComposizione(); }
    public boolean isDisponibile() { return m_modello.viaggio() != null && m_modello.isDisponibile(); }
    public boolean isChiediConferma() { return m_modello.isConfermaAnnullamento(); }
    /** Pulsante di presa in mano: solo per gli utenti ammessi dalla configurazione e se la webapp lo offre. */
    public boolean isCaricoManualePossibile() {
        return m_modello.viaggio() != null && CaricoUi.get().caricoManualeAmmesso() && m_modello.isCaricoManualePossibile();
    }
    public boolean isInCaricoManuale() {
        return m_modello.viaggio() != null && CaricoUi.get().caricoManualeAmmesso() && m_modello.isInCaricoManuale();
    }
    public boolean isChiediConfermaManuale() { return m_modello.isConfermaCaricoManuale(); }
    public String getTestoCaricoManuale() {
        return m_modello.isConfermaCaricoManuale() ? "Si', lo carico a mano" : "Carico manuale (FCS non disponibile)";
    }

    public String getTestoAnnulla() { return m_modello.isConfermaAnnullamento() ? "Si', annulla il Viaggio" : "Annulla Viaggio"; }

    // ------------------------------------------------------------------ righe: BPM e schedulazioni

    public class Riga extends FIXGRIDItem implements Serializable {
        private static final long serialVersionUID = 1L;
        private final Voce voce;

        Riga(Voce voce) { this.voce = voce; }

        private Bpm b() { return voce.bpm(); }
        private RigaBpm r() { return voce.riga(); }

        public boolean isBpm() { return voce.isBpm(); }
        public String getSfondo() { return isBpm() ? "#ECEFF1" : null; }
        public String getCarattere() { return isBpm() ? "weight:bold" : null; }

        public String getChi() {
            if (isBpm()) return "Tappa " + m_modello.tappa(b()) + " · BPM " + b().id().map(String::valueOf).orElse("")
                    + " – dest. " + b().destinatario();
            var s = r().schedulazione();
            return "   " + s.ordine() + "/" + s.posizione() + "/" + s.schedulazione();
        }
        public String getMateriale() { return isBpm() ? "" : r().materiale(); }

        /** Consegna del BPM con lo stato dell'uscita merci; vuoto sulle righe e prima della spedizione. */
        public String getConsegna() {
            if (!isBpm() || b().consegna().isEmpty()) return "";
            return b().consegna().get() + (b().uscitaMerci() ? " UM registrata" : " UM da registrare");
        }
        public String getColoreConsegna() {
            if (!isBpm() || b().consegna().isEmpty()) return getSfondo();
            return b().uscitaMerci() ? "#C8E6C9" : "#FFCC80";
        }
        public String getLinkConsegna() {
            return !isBpm() ? null : b().consegna().map(c -> CaricoUi.get().linkConsegna(c)).orElse(null);
        }
        public boolean isConLinkConsegna() { return getLinkConsegna() != null; }
        public boolean isSenzaLinkConsegna() { return !isConLinkConsegna(); }
        /** Sul BPM: nome e indirizzo del destinatario merci (anagrafica BP). */
        public String getIndirizzo() { return isBpm() ? m_modello.indirizzo(b()) : ""; }

        public String getDescrizione() {
            return isBpm() ? GestioneViaggiService.descrivi(b().statoComposizione()) : (r().descrizione() == null ? "" : r().descrizione());
        }
        public String getStato() {
            return isBpm() ? GestioneViaggiService.descrivi(b().statoPreparazione()) : "";
        }
        public String getKg() {
            return Formati.kg(isBpm() ? b().righe().stream().map(RigaBpm::quantita).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add) : r().quantita());
        }
        public String getPallet() {
            if (isBpm()) return String.valueOf(b().stimaTotale().pallet());
            return r().stima().map(s -> String.valueOf(s.pallet())).orElse("");
        }
        public String getLordo() {
            return Formati.kg(isBpm() ? b().stimaTotale().pesoLordoKg() : r().stima().flatMap(s -> s.pesoLordoKg()));
        }
        public String getCopertura() {
            if (isBpm()) return m_modello.coperturaBpm(b());
            return Formati.copertura(m_modello.esito(r()));
        }
        public String getColoreCopertura() {
            if (isBpm()) {
                String c = m_modello.coperturaBpm(b());
                return c.startsWith("Completo") ? "#C8E6C9" : c.startsWith("Parziale") ? "#FFCC80" : "#FFCDD2";
            }
            return Formati.coloreCopertura(m_modello.esito(r()));
        }
        public String getPartita() {
            if (isBpm()) return "";
            return String.join(", ", r().partite().stream().map(p -> p.partita()).toList());
        }
        public String getImballo() { return isBpm() ? "" : Formati.imballo(r().imballo().orElse(null)); }

        /** Tooltip come nel Cruscotto: composizione dell'imballo, parti dell'eccezione (Misto) o motivo per cui manca. */
        public String getDettaglioImballo() {
            if (isBpm()) return "";
            String d = Formati.dettaglioImballo(r().imballo().orElse(null));
            return (d.isEmpty() ? "" : d + "\n") + "S = specifico per il cliente, G = generale, E = eccezione.";
        }
        public String getAvviso() {
            if (isBpm()) {
                if (m_modello.bpmConAnomalie(b())) return "Non allineato con SAP";
                return b().inErrore() ? "Imballi mancanti" : "";
            }
            String anomalia = m_modello.anomalia(b(), r());
            if (anomalia != null) return anomalia;
            return r().inErrore() ? "Imballo non definito" : "";
        }

        /** Righe non allineate con SAP: sfondo rosso chiaro sull'avviso. */
        public String getSfondoAvviso() {
            boolean anomala = isBpm() ? m_modello.bpmConAnomalie(b()) : m_modello.anomalia(b(), r()) != null;
            return anomala ? "#FFCDD2" : getSfondo();
        }

        // azioni del BPM, visibili solo quando ammesse
        public boolean isPuoConfermare() { return isBpm() && isInComposizione() && b().statoComposizione() == StatoComposizione.B && ViaggioModello.righeModificabili(b()); }
        public boolean isPuoRiaprire() { return isBpm() && isInComposizione() && b().statoComposizione() == StatoComposizione.C && b().statoPreparazione().codice() < 2; }
        public boolean isPuoAvviare() { return isBpm() && isInComposizione() && b().statoPreparazione().codice() == 1; }
        public boolean isPuoPrelievo() { return isBpm() && isInComposizione() && b().statoPreparazione().codice() == 2; }
        public boolean isPuoRetrocedere() { return isBpm() && isInComposizione() && b().statoPreparazione().codice() >= 2; }
        public boolean isPuoTogliere() { return !isBpm() && isInComposizione() && ViaggioModello.righeModificabili(b()); }

        public void onConferma(ActionEvent ae) { esegui(() -> m_modello.conferma(b()), "BPM confermato"); }
        public void onRiapriBpm(ActionEvent ae) { esegui(() -> m_modello.riapriComposizione(b()), "BPM riaperto"); }
        public void onAvvia(ActionEvent ae) { esegui(() -> m_modello.avviaPreparazione(b()), "Prelievo avviato (stato 2)"); }
        public void onPrelievo(ActionEvent ae) { esegui(() -> m_modello.prelievoEffettuato(b()), "Prelievo effettuato (stato 3)"); }
        /** Frecce della sequenza delle tappe (la tappa 1 si scarica per prima, quindi si carica per ultima). */
        public boolean isPuoSpostare() { return isBpm() && m_modello.isTappeModificabili(); }
        public boolean isPuoSalire() { return isPuoSpostare() && m_modello.tappa(b()) > 1; }
        public boolean isPuoScendere() { return isPuoSpostare() && m_modello.tappa(b()) < m_modello.numeroTappe(); }
        public void onSu(ActionEvent ae) { esegui(() -> m_modello.spostaTappa(b(), -1), null); }
        public void onGiu(ActionEvent ae) { esegui(() -> m_modello.spostaTappa(b(), 1), null); }

        /** Etichette pallet del solo BPM (ristampa). */
        public boolean isEtichetteStampabili() {
            return isBpm() && it.eone.carico.core.stampe.DocumentiCarico.coperto(java.util.List.of(b()));
        }

        public void onEtichetteBpm(ActionEvent ae) {
            etichette(id(), "Etichette pallet BPM " + id());
        }

        private Long id() { return b().id().orElse(null); }

        public void onRetrocedi(ActionEvent ae) { esegui(() -> m_modello.retrocedi(b()), "BPM retrocesso"); }
        public void onTogli(ActionEvent ae) { esegui(() -> m_modello.togliRiga(b(), r()), "Riga tolta: torna nel cruscotto"); }
    }
}
