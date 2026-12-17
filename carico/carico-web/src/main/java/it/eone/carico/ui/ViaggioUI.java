package it.eone.carico.ui;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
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

    // ------------------------------------------------------------------ ordine di trasporto (15/12)

    private boolean m_confermaAnnullaFo;

    private it.eone.carico.core.servizi.OrdineTrasportoService ordiniTrasporto() {
        var op = CaricoUi.get().operazioni();
        return op == null ? null : op.ordiniTrasporto();
    }

    /** La riga "Ordine di trasporto" si vede quando il Viaggio ha consegne (o gia' un FO). */
    public boolean isConRigaOrdineTrasporto() {
        Viaggio v = m_modello.viaggio();
        return ordiniTrasporto() != null && v != null
                && (v.ordineTrasporto().isPresent() || v.bpm().stream().anyMatch(b -> b.consegna().isPresent()));
    }

    /** "Ordine di trasporto: 6600000351 (parziale) – tappa 3 senza unita' di trasporto..." o "da creare". */
    public String getStatoOrdineTrasporto() {
        Viaggio v = m_modello.viaggio();
        if (v == null) return "";
        return v.ordineTrasporto().map(o -> "Ordine di trasporto: " + o.descrizione()
                        + (o.nota() == null ? "" : " – " + o.nota()))
                .orElse("Ordine di trasporto: da creare");
    }

    /** Arancione finche' il FO manca, e' incompleto o ha qualcosa da segnalare. */
    public String getColoreOrdineTrasporto() {
        Viaggio v = m_modello.viaggio();
        if (v == null) return null;
        boolean daGuardare = v.ordineTrasportoDaCreare() || v.ordineTrasporto().map(o -> o.nota() != null).orElse(false);
        return daGuardare ? "#FFF3E0" : null;
    }

    public boolean isOrdineTrasportoCreabile() {
        var s = ordiniTrasporto();
        return s != null && m_modello.viaggio() != null && s.impedimento(m_modello.viaggio()).isEmpty()
                && senzaFreightUnit() == null;
    }

    /** Nessuna tappa avra' la freight unit e il FO non e' ancora iniziato: non c'e' niente da mettere nel FO (16/12). */
    private String senzaFreightUnit() {
        Viaggio v = m_modello.viaggio();
        if (v == null || v.ordineTrasporto().isPresent() || !m_modello.nessunaTappaNelTrasporto()) return null;
        return "Nessuna tappa ha la freight unit (condizione di spedizione non rilevante per il trasporto): "
                + "niente da mettere nell'ordine di trasporto";
    }

    public String getMotivoOrdineTrasporto() {
        var s = ordiniTrasporto();
        if (s == null || m_modello.viaggio() == null) return null;
        String fu = senzaFreightUnit();
        if (fu != null && s.impedimento(m_modello.viaggio()).isEmpty()) return fu;
        return s.impedimento(m_modello.viaggio()).orElse(
                "Crea in SAP l'ordine di trasporto con le consegne del Viaggio (o lo completa, se e' rimasto a meta')");
    }

    public String getTestoCreaOrdineTrasporto() {
        Viaggio v = m_modello.viaggio();
        boolean aMeta = v != null && v.ordineTrasporto().map(o -> o.esito()
                == it.eone.carico.core.modello.OrdineTrasporto.Esito.IN_CORSO).orElse(false);
        return aMeta ? "Completa ordine di trasporto" : "Crea ordine di trasporto";
    }

    public void onCreaOrdineTrasporto(ActionEvent ae) {
        m_confermaAnnullaFo = false;
        long id = m_modello.idViaggio();
        esegui(() -> {
            Viaggio v = ordiniTrasporto().crea(CaricoUi.get().societa(), id);
            m_modello.carica(false);
            var o = v.ordineTrasporto().orElseThrow();
            String msg = switch (o.esito()) {
                case NON_PREVISTO -> "Ordine di trasporto non previsto: nessuna consegna ha l'unita' di trasporto";
                case PARZIALE -> "Ordine di trasporto " + o.numero() + " creato senza alcune tappe: " + o.nota();
                default -> "Ordine di trasporto " + o.numero() + " creato" + (o.nota() == null ? "" : " – " + o.nota());
            };
            Statusbar.outputSuccess(msg);
        }, null);
    }

    public boolean isOrdineTrasportoAnnullabile() {
        Viaggio v = m_modello.viaggio();
        return ordiniTrasporto() != null && v != null && v.ordineTrasporto().isPresent();
    }

    public String getTestoAnnullaOrdineTrasporto() {
        return m_confermaAnnullaFo ? "Confermi l'annullamento in SAP?" : "Annulla ordine di trasporto";
    }

    public void onAnnullaOrdineTrasporto(ActionEvent ae) {
        if (!m_confermaAnnullaFo) {
            m_confermaAnnullaFo = true;
            return;
        }
        m_confermaAnnullaFo = false;
        long id = m_modello.idViaggio();
        esegui(() -> {
            ordiniTrasporto().annulla(CaricoUi.get().societa(), id);
            m_modello.carica(false);
        }, "Ordine di trasporto annullato e tolto dal Viaggio");
    }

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

    // ------------------------------------------------------------------ consegne (camion chiuso da FCS)

    public void onSpedisci(ActionEvent ae) {
        CaricoUi.Installazione i = CaricoUi.get();
        try {
            var esito = m_modello.spedisci(i.operazioni(), i.utenteCollegato().get());
            if (esito == null) return;   // la pagina chiede conferma
            String um = i.operazioni().uscitaMerciAutomatica() ? "" : ". Uscita merci da registrare in SAP (backoffice)";
            if (esito.avvisi().isEmpty()) {
                Statusbar.outputSuccess("Consegne create: " + String.join(", ", esito.consegne()) + um);
            } else {
                Statusbar.outputError("Consegne create: " + String.join(", ", esito.consegne()) + ". "
                        + String.join("; ", esito.avvisi()));
            }
            ricaricaSenzaStock();
        } catch (it.eone.carico.core.servizi.AllineamentoSap.ViaggioNonAllineato e) {
            m_modello.lasciaStareSpedizione();
            Statusbar.outputError(e.getMessage());
            ricaricaSenzaStock();
            m_modello.registraAnomalie(e.anomalie());
        } catch (RuntimeException e) {
            // SAP fermo a meta': le consegne gia' create restano sui BPM, si ripreme per le mancanti
            m_modello.lasciaStareSpedizione();
            Statusbar.outputError("Consegne non completate: " + e.getMessage());
            ricaricaSenzaStock();
        }
    }

    public void onNonSpedire(ActionEvent ae) { m_modello.lasciaStareSpedizione(); }

    public void onRiapriCamion(ActionEvent ae) {
        CaricoUi.Installazione i = CaricoUi.get();
        esegui(() -> {
            m_modello.riapriCamion(i.operazioni(), i.utenteCollegato().get());
            ricaricaSenzaStock();
        }, "Camion riaperto: FCS puo' correggere il carico, oppure prenderlo in mano con il carico manuale");
    }

    public boolean isRiapribile() { return m_modello.viaggio() != null && m_modello.isRiapribile(); }
    public boolean isSpedibile() { return m_modello.viaggio() != null && m_modello.isSpedibile(); }
    public boolean isChiediConfermaSpedizione() { return m_modello.isConfermaSpedizione(); }
    public String getTestoSpedisci() {
        return m_modello.isConfermaSpedizione() ? "Si', crea le consegne in SAP" : "Crea consegne";
    }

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
        return "Viaggio " + m_modello.idViaggio() + " – " + GestioneViaggiService.avanzamento(v).testo()
                + (v.conduzione() == it.eone.carico.core.modello.Conduzione.MANUALE ? " – carico MANUALE (ufficio)" : "");
    }

    // ------------------------------------------------------------------ indicatore di avanzamento (17/12)

    /** Un passo dell'indicatore: fatto (verde), attuale (blu, grassetto) o da fare (grigio). */
    public static class Passo implements Serializable {
        private static final long serialVersionUID = 1L;
        private final String testo;
        private final int stato;   // -1 fatto, 0 attuale, 1 da fare
        Passo(String testo, int stato) { this.testo = testo; this.stato = stato; }
        public String getTesto() { return (stato < 0 ? "\u2713 " : "") + testo; }
        public String getSfondo() { return stato < 0 ? "#C8E6C9" : stato == 0 ? "#BBDEFB" : "#EEEEEE"; }
        public String getColore() { return stato > 0 ? "#9E9E9E" : "#000000"; }
        public String getCarattere() { return stato == 0 ? "weight:bold" : null; }
    }

    private Passo passo(int i) {
        var v = m_modello.viaggio();
        if (v == null) return new Passo("", 1);
        var a = GestioneViaggiService.avanzamento(v);
        if (i <= 5) {
            String[] nomi = {"Composizione", "Prelievo", "4 Disponibile", "5 In carico", "6 Camion chiuso", "7 Consegne create"};
            String t = nomi[i];
            if (i == 1 && a.tappe() > 1) t += " " + a.tappePrelevate() + "/" + a.tappe();
            return new Passo(t, Integer.compare(i, a.passo()));
        }
        boolean spedito = a.passo() == 5;
        if (i == 6) {
            boolean umDaFare = v.bpm().stream().anyMatch(b -> b.consegna().isPresent() && !b.uscitaMerci());
            return new Passo("Uscita merci", !spedito ? 1 : umDaFare ? 0 : -1);
        }
        // il FO nasce dalle consegne: prima della spedizione e' da fare; dopo, attuale finche' non e' creato
        return new Passo("Ordine di trasporto", !spedito ? 1 : v.ordineTrasportoDaCreare() ? 0 : -1);
    }

    public Passo getP0() { return passo(0); }
    public Passo getP1() { return passo(1); }
    public Passo getP2() { return passo(2); }
    public Passo getP3() { return passo(3); }
    public Passo getP4() { return passo(4); }
    public Passo getP5() { return passo(5); }
    public Passo getP6() { return passo(6); }
    public Passo getP7() { return passo(7); }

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

    /**
     * Richiesta di trasporto al vettore (15/12): si puo' emettere da subito (non serve la merce in stock). Stessa
     * revisione se il Viaggio non e' cambiato, altrimenti la successiva.
     */
    public void onRichiestaTrasporto(ActionEvent ae) {
        long id = m_modello.idViaggio();
        stampa("Richiesta di trasporto", () -> {
            var r = CaricoUi.get().viaggi().emettiRichiestaTrasporto(CaricoUi.get().societa(), id);
            m_modello.carica(false);
            return new it.eone.carico.ui.stampe.RichiestaTrasportoPdf(new it.eone.carico.ui.stampe.CartaIntestata()).crea(r);
        });
    }

    public boolean isRichiestaTrasportoEmettibile() {
        Viaggio v = m_modello.viaggio();
        return v != null && !v.bpm().isEmpty() && v.vettore().filter(x -> !x.isBlank()).isPresent();
    }

    public String getMotivoRichiestaTrasporto() {
        Viaggio v = m_modello.viaggio();
        if (v == null) return null;
        if (v.bpm().isEmpty()) return "Il Viaggio non ha tappe";
        if (v.vettore().filter(x -> !x.isBlank()).isEmpty()) return "Indicare (e salvare) il vettore: la richiesta e' per lui";
        return "Richiesta di trasporto per il vettore, in PDF: la spedite voi (mail, fax...)";
    }

    /** "Richiesta di trasporto: rev. 2 del 15/12/2026 15:40" o, se il Viaggio e' cambiato dopo, l'invito a rimandarla. */
    public String getStatoRichiestaTrasporto() {
        Viaggio v = m_modello.viaggio();
        if (v == null || v.richiestaTrasporto().isEmpty()) return "";
        var r = v.richiestaTrasporto().get();
        String emessa = "rev. " + r.revisione() + " del "
                + r.emessaIl().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        return CaricoUi.get().viaggi().richiestaDaRimandare(v)
                .map(x -> "Viaggio modificato dopo la richiesta di trasporto " + x
                        + ": rigenerarla (sara' una revisione nuova) e rimandarla al vettore")
                .orElse("Richiesta di trasporto emessa: " + emessa);
    }

    public boolean isConStatoRichiestaTrasporto() { return !getStatoRichiestaTrasporto().isEmpty(); }

    public String getColoreRichiestaTrasporto() {
        Viaggio v = m_modello.viaggio();
        return v != null && CaricoUi.get().viaggi().richiestaDaRimandare(v).isPresent() ? "#FFF3E0" : null;
    }

    public String getOraPredefinita() {
        return CaricoUi.get().viaggi().oraCaricoPredefinita()
                .map(o -> o.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))).orElse("es. 08:00");
    }

    public String getOrePredefinite() {
        return String.valueOf(CaricoUi.get().viaggi().oreFinestraPredefinite());
    }

    /** "Finestra 8:00-10:00" calcolata, accanto ai due campi. */
    public String getFinestraCalcolata() {
        if (m_modello.viaggio() == null) return "";
        String f = CaricoUi.get().viaggi().finestraCarico(m_modello.viaggio());
        return f.isEmpty() ? "finestra da concordare" : "finestra " + f;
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

    /** "Disponibile per il carico" solo quando la transizione e' ammessa: tutti i BPM allo stato 3, senza errori (15/12). */
    public boolean isRendibileDisponibile() {
        return m_modello.viaggio() != null
                && it.eone.carico.core.modello.MacchinaStati.impedimentiDisponibilita(m_modello.viaggio()).isEmpty();
    }

    public String getMotiviNonDisponibile() {
        if (m_modello.viaggio() == null) return null;
        var motivi = it.eone.carico.core.modello.MacchinaStati.impedimentiDisponibilita(m_modello.viaggio());
        return motivi.isEmpty() ? "Rende il Viaggio disponibile per il carico" : String.join("\n", motivi);
    }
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
            // 17/12: sul BPM non piu' lo stato di composizione A/B/C (ereditato da R/3, non allineato), ma una sintesi
            if (isBpm()) {
                int n = b().righe().size();
                return n == 1 ? "1 riga" : n + " righe";
            }
            return r().descrizione() == null ? "" : r().descrizione();
        }
        /**
         * Stato della tappa (17/12): fino al prelievo il suo stato di preparazione; dopo, quello che succede alla tappa
         * nella fase del Viaggio (colli caricati, consegna, uscita merci). Lo stato del Viaggio e' nel titolo.
         */
        public String getStato() {
            if (!isBpm()) return "";
            var v = m_modello.viaggio();
            switch (v.stato()) {
                case IN_COMPOSIZIONE:
                    return GestioneViaggiService.descrivi(b().statoPreparazione());
                case DISPONIBILE:
                    return "Prelevata, pronta al carico";
                case IN_CARICO:
                case CHIUSO: {
                    long id = b().id().orElse(-1L);
                    var colli = v.colli().stream().filter(c -> c.idBpm() == id).toList();
                    if (colli.isEmpty()) return "Nessun collo caricato";
                    java.math.BigDecimal kg = colli.stream().map(it.eone.carico.core.modello.Collo::pesoLordoKg)
                            .filter(java.util.Objects::nonNull).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                    return colli.size() + (colli.size() == 1 ? " collo, " : " colli, ") + Formati.kg(kg) + " kg caricati";
                }
                default:
                    return b().consegna().map(c -> "Consegna " + c + (b().uscitaMerci() ? " · UM registrata" : " · UM da registrare"))
                            .orElse("Nessuna consegna");
            }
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

        /**
         * L'imballo si cambia dal Viaggio finche' la riga non e' trasmessa al magazzino (Viaggio in composizione e BPM
         * non ancora "da preparare") e solo dall'ufficio spedizioni (15/12). Il servizio ricontrolla comunque.
         */
        public boolean isImballoModificabile() {
            return !isBpm() && m_modello.viaggio() != null
                    && m_modello.viaggio().stato() == it.eone.carico.core.modello.StatoCarico.IN_COMPOSIZIONE
                    && b().statoPreparazione().codice() < it.eone.carico.core.modello.StatoPreparazione.DA_PREPARARE.codice()
                    && CaricoUi.get().ufficioSpedizioni();
        }

        public String getColoreImballo() { return isImballoModificabile() ? "#1565C0" : null; }

        public void onImballo(ActionEvent ae) {
            if (!isImballoModificabile()) {
                return;
            }
            CaricoUi.Installazione i = CaricoUi.get();
            ImballoEccezioneModello modello;
            try {
                modello = new ImballoEccezioneModello(i.viaggi().preparazione(), i.societa(),
                        ImballoEccezioneModello.RigaImballo.di(b(), r()));
            } catch (RuntimeException e) {
                Statusbar.outputError("Imballo non modificabile: " + e.getMessage());
                return;
            }
            ImballoEccezioneUI ui = new ImballoEccezioneUI();
            ui.prepare(modello, esito -> {
                closePopup(ui);
                if (esito != null) {
                    ricaricaSenzaStock();
                    mostra();
                    Statusbar.outputSuccess("Imballo aggiornato: " + Formati.imballo(esito.imballo()));
                }
            });
            openModalPopup(ui, "Imballo della riga", 720, 420, new ModalPopup.IModalPopupListener() {
                @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
            });
        }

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
