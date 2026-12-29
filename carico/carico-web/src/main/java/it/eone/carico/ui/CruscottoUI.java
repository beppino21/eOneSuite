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
    /** Righe gia' in un Viaggio solo creato: sfondo della riga e, piu' carico, della copertura. */
    private static final String FUORI_FLUSSO = "#E1BEE7";
    private static final String IN_CODA = "#FFF3E0";
    private static final String BLOCCATA = "#FFCDD2";
    private static final String IN_CODA_FORTE = "#FFCC80";

    /** La webapp decide cosa fare dopo: tornare al menu, aprire il Viaggio appena creato. */
    public interface IListener extends Serializable {
        void tornaAlMenu();

        void viaggioCreato(Viaggio viaggio);

        /** Apre la pagina del Viaggio; al ritorno la webapp richiama {@link #ricaricaMantenendoPosizione()}. */
        default void apriViaggio(long idViaggio) { }
    }

    /**
     * Griglia che ordina con il modello (15/12): l'ordinamento standard di CaptainCasa mescolerebbe le righe di
     * gruppo con quelle di dettaglio. Il clic sull'intestazione arriva qui con il nome della proprieta'.
     */
    public class Griglia extends FIXGRIDListBinding<Riga> {
        private static final long serialVersionUID = 1L;

        @Override
        protected void sortGrid(String sortReference, String objectBindingString, boolean ascending) {
            CruscottoModello.Colonna c = switch (sortReference == null ? "" : sortReference) {
                case "consegnaOrdinamento" -> CruscottoModello.Colonna.CONSEGNA;
                case "ordine" -> CruscottoModello.Colonna.ORDINE;
                case "ordineCliente" -> CruscottoModello.Colonna.ORDINE_CLIENTE;
                case "destinatario" -> CruscottoModello.Colonna.DESTINATARIO;
                case "zona" -> CruscottoModello.Colonna.ZONA;
                case "materiale" -> CruscottoModello.Colonna.MATERIALE;
                case "kgOrdinamento" -> CruscottoModello.Colonna.KG;
                default -> null;
            };
            if (c == null) {
                super.sortGrid(sortReference, objectBindingString, ascending);
                return;
            }
            m_modello.ordina(c, ascending);
            mostra();
        }

        /** Terzo clic sull'intestazione (se attivo): si torna all'ordine predefinito. */
        @Override
        protected void sortGridByOriginalIndex() {
            m_modello.ordina(null, true);
            mostra();
        }
    }

    private final CruscottoModello m_modello;
    private final Griglia m_griglia = new Griglia();
    /** Ultimo Viaggio composto da questa pagina, per il bottone "Apri Viaggio". */
    private Long m_ultimoViaggio;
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
        // si parte raggruppati per destinatario e data (15/12); i bottoni "Raggruppa" lo cambiano
        m_modello.setRaggruppamento(Raggruppamento.DESTINATARIO_DATA);
        ricarica();
    }

    private void ricarica() {
        ricarica(false);
    }

    /** Al ritorno dalla pagina del Viaggio: rilegge da SAP e resta dove si era nella lista. */
    public void ricaricaMantenendoPosizione() {
        ricarica(true);
    }

    private void ricarica(boolean mantieniPosizione) {
        try {
            // Barra di avanzamento nel "blocker" del client (WebSocket CaptainCasa, attivo di default).
            // Se il canale non c'e', la chiamata non fa nulla e resta la ruota che gira.
            m_modello.carica((testo, percento) -> org.eclnt.jsfserver.defaultscreens.BlockerInfo
                    .sendProgressToClient(testo, Math.max(1, Math.min(100, percento))));
            mostra(mantieniPosizione);
            m_stato = stato();
        } catch (RuntimeException e) {
            m_griglia.getItems().clear();
            m_stato = "";
            Statusbar.outputError("Lettura da SAP non riuscita: " + e.getMessage());
        }
    }

    /** "40 schedulazioni da caricare, 6 in coda nei Viaggi appena creati". */
    private String stato() {
        long coda = m_modello.righeInCoda();
        long daCaricare = m_modello.righe().size() - coda;
        int visibili = m_modello.visibili().size();
        return daCaricare + " schedulazioni da caricare" + (coda == 0 ? "" : ", " + coda + " in coda nei Viaggi appena creati")
                + (visibili == m_modello.righe().size() ? "" : " – il filtro ne mostra " + visibili);
    }

    /**
     * Ricostruisce le righe della griglia dal modello (dopo una lettura o un cambio di raggruppamento).
     * Non dopo una spunta: le righe leggono la selezione dal modello a ogni ridisegno, e ricostruirle
     * riportava la griglia all'inizio (11/12).
     */
    private void mostra() {
        mostra(false);
    }

    /**
     * Con {@code mantieniPosizione} la griglia resta alla riga in cima che si stava guardando (15/12): dopo la
     * composizione di un Viaggio, un cambio d'imballo o il ritorno dal Viaggio le righe restano al loro posto.
     */
    private void mostra(boolean mantieniPosizione) {
        int inCima = mantieniPosizione ? m_griglia.getSbvalue() : 0;
        m_griglia.getItems().clear();
        for (Voce v : m_modello.voci()) {
            m_griglia.getItems().add(new Riga(v));
        }
        int n = m_griglia.getItems().size();
        m_griglia.setSbvalue(n == 0 ? 0 : Math.max(0, Math.min(inCima, n - 1)));
    }

    // ------------------------------------------------------------------ azioni

    public void onMenu(ActionEvent ae) { if (m_listener != null) m_listener.tornaAlMenu(); }
    public void onCerca(ActionEvent ae) { ricarica(); }
    public void onNessuno(ActionEvent ae) { raggruppa(Raggruppamento.NESSUNO); }
    public void onPerDestinatario(ActionEvent ae) { raggruppa(Raggruppamento.DESTINATARIO); }
    public void onPerDestinatarioEData(ActionEvent ae) { raggruppa(Raggruppamento.DESTINATARIO_DATA); }
    public void onPerZona(ActionEvent ae) { raggruppa(Raggruppamento.ZONA); }
    public void onPerZonaEData(ActionEvent ae) { raggruppa(Raggruppamento.ZONA_DATA); }
    public void onDeselezionaTutto(ActionEvent ae) { m_modello.deselezionaTutto(); mostra(true); }

    // filtro sulle righe gia' lette (15/12): non rilegge SAP
    public String getFiltroTesto() { return m_modello.getFiltroTesto(); }
    public void setFiltroTesto(String v) { m_modello.setFiltroTesto(v); }
    public void onFiltra(ActionEvent ae) { mostra(); m_stato = stato(); }
    public void onTogliFiltro(ActionEvent ae) { m_modello.setFiltroTesto(null); mostra(); m_stato = stato(); }
    public boolean isConFiltro() { return m_modello.getFiltroTesto() != null; }

    // consegne fuori flusso (24/12): avviso in testata e filtro
    public String getAvvisoFuoriFlusso() { return m_modello.avvisoFuoriFlusso(); }
    public boolean isConFuoriFlusso() { return m_modello.righeFuoriFlusso() > 0; }
    public boolean isSoloFuoriFlusso() { return m_modello.isSoloFuoriFlusso(); }
    public void setSoloFuoriFlusso(boolean v) { m_modello.setSoloFuoriFlusso(v); }
    public void onSoloFuoriFlusso(ActionEvent ae) { mostra(); m_stato = stato(); }

    public boolean isConUltimoViaggio() { return m_ultimoViaggio != null; }
    public String getTestoUltimoViaggio() { return m_ultimoViaggio == null ? "" : "Apri Viaggio " + m_ultimoViaggio; }
    public void onApriUltimoViaggio(ActionEvent ae) { apriViaggio(m_ultimoViaggio); }

    private void apriViaggio(Long id) {
        if (id != null && m_listener != null) m_listener.apriViaggio(id);
    }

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
                mostra(true);
                m_stato = stato();
                m_ultimoViaggio = esito.id().orElse(null);
                Statusbar.outputSuccess("Viaggio " + esito.id().map(String::valueOf).orElse("") + " creato con "
                        + esito.bpm().size() + " BPM");
                if (m_listener != null) m_listener.viaggioCreato(esito);
            }
        });
        openModalPopup(ui, "Componi Viaggio", 640, 420, new ModalPopup.IModalPopupListener() {
            @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
        });
    }

    // ------------------------------------------------------------------ imballo di eccezione (12/12)

    private void apriImballo(it.eone.carico.core.servizi.RigaCruscotto riga) {
        CaricoUi.Installazione i = CaricoUi.get();
        if (!i.ufficioSpedizioni()) {
            Statusbar.outputError("L'imballo lo cambia solo l'ufficio spedizioni");
            return;
        }
        ImballoEccezioneModello modello;
        try {
            modello = new ImballoEccezioneModello(i.viaggi().preparazione(), i.societa(), riga);
        } catch (RuntimeException e) {
            Statusbar.outputError("Imballo non modificabile: " + e.getMessage());
            return;
        }
        ImballoEccezioneUI ui = new ImballoEccezioneUI();
        ui.prepare(modello, esito -> {
            closePopup(ui);
            if (esito != null) {
                m_modello.aggiornaImballo(riga.schedulazione().riferimento(), esito.imballo(), esito.stima());
                mostra(true);
                Statusbar.outputSuccess("Imballo aggiornato: " + Formati.imballo(esito.imballo())
                        + (riga.isInCoda() ? " (anche nel Viaggio " + riga.inCoda().idViaggio() + ")" : ""));
            }
        });
        openModalPopup(ui, "Imballo della riga", 720, 420, new ModalPopup.IModalPopupListener() {
            @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
        });
    }

    // ------------------------------------------------------------------ dettaglio della posizione (23/12)

    private void apriDettaglio(it.eone.carico.core.modello.RiferimentoSchedulazione rif) {
        DettaglioPosizioneUI ui = new DettaglioPosizioneUI();
        ui.prepare(rif, () -> closePopup(ui));
        openModalPopup(ui, "Schedulazioni della posizione " + rif, 640, 380, new ModalPopup.IModalPopupListener() {
            @Override public void reactOnPopupClosedByUser() { closePopup(ui); }
        });
    }

    // ------------------------------------------------------------------ binding pagina

    public Griglia getGriglia() { return m_griglia; }
    public String getStato() { return m_stato; }
    public String getAvvisoArretrate() { return m_modello.avvisoArretrate(); }
    public boolean isConArretrate() { return !m_modello.avvisoArretrate().isEmpty(); }
    public CruscottoModello getFiltri() { return m_modello; }

    public String getRiepilogo() {
        Riepilogo r = m_modello.riepilogo();
        if (r.righe() == 0) return "Nessuna riga selezionata";
        String lordo = r.lordoStimatoKg().map(l -> " | lordo stimato " + Formati.kg(l) + " kg").orElse(" | lordo stimato incompleto");
        String scoperte = r.nonCoperte() > 0 ? " | " + r.nonCoperte() + " non coperte" : "";
        long nascoste = m_modello.selezionateNascoste();
        return r.righe() + " righe | " + Formati.kg(r.kg()) + " kg | " + r.pallet() + " pallet" + lordo + scoperte
                + (nascoste == 0 ? "" : " | di cui " + nascoste + " nascoste dal filtro");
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

        /**
         * Spunta: niente da ricostruire. Anche per un gruppo le sue righe rileggono la selezione dal modello
         * al ridisegno, e la griglia resta dov'era.
         */
        public void onSelezione(ActionEvent ae) { }

        /** Le righe in coda e i gruppi fatti solo di righe in coda non hanno la spunta attiva. */
        public boolean isSelezionabile() {
            return isGruppo() ? m_modello.isGruppoSelezionabile(g()) : r().isSelezionabile();
        }

        public boolean isInCoda() { return !isGruppo() && r().isInCoda(); }

        public String getSfondo() {
            if (isGruppo()) return "#ECEFF1";
            if (r().isInCoda()) return IN_CODA;
            return isSelezionata() ? "#E3F2FD" : null;
        }
        public String getCarattere() { return isGruppo() ? "weight:bold" : null; }
        /**
         * Cella Ordine/pos: viola chiaro se la posizione ha consegne fuori flusso (24/12), rosso chiaro se l'ordine
         * e' bloccato in SAP (29/12).
         */
        public String getColoreOrdine() {
            if (isGruppo()) return getSfondo();
            if (r().isFuoriFlusso()) return FUORI_FLUSSO;
            if (r().isBloccata()) return BLOCCATA;
            return getSfondo();
        }
        public String getAvvisoOrdine() {
            if (isGruppo()) return null;
            if (!r().isFuoriFlusso() && r().isBloccata()) {
                return "Ordine bloccato in SAP (" + r().schedulazione().blocco()
                        + "): non si seleziona finche' non viene sbloccato, poi aggiornare";
            }
            if (!r().isFuoriFlusso()) return null;
            return (r().fuoriFlusso().size() == 1 ? "Consegna " : "Consegne ") + String.join(", ", r().fuoriFlusso())
                    + " aperta in SAP, creata fuori dal flusso: registrare l'uscita merci o cancellarla, poi aggiornare";
        }

        public String getConsegna() {
            if (!isGruppo()) {
                var s = r().schedulazione();
                // 23/12: la riga e' la posizione; con piu' schedulazioni "prima → ultima" (la data della riga e' l'ultima)
                return s.piuDate() ? Formati.data(s.dataPrima()) + " → " + Formati.data(s.dataConsegna())
                        : Formati.data(s.dataConsegna());
            }
            return g().chiave() + " (" + g().daCaricare().size() + ")";
        }

        /** Gruppo con righe in coda: "di cui in coda 2 righe, 1.200 kg" (escluse dai totali del gruppo). */
        public String getDiCuiInCoda() {
            if (!isGruppo() || g().inCoda().isEmpty()) return "";
            return "in coda: " + g().inCoda().size() + (g().inCoda().size() == 1 ? " riga, " : " righe, ")
                    + Formati.kg(g().quantitaInCoda()) + " kg";
        }
        public long getConsegnaOrdinamento() {
            return isGruppo() || r().schedulazione().dataConsegna() == null ? 0 : r().schedulazione().dataConsegna().toEpochDay();
        }
        public String getOrdine() {
            if (isGruppo()) return "";
            return r().schedulazione().riferimento().toString();
        }
        /** Clic sulla data: popup con le schedulazioni della posizione (23/12). */
        public void onDettaglio(ActionEvent ae) {
            if (!isGruppo()) apriDettaglio(r().schedulazione().riferimento());
        }
        /** Link al dettaglio solo con piu' schedulazioni (24/12): con una sola la data dice gia' tutto. */
        public boolean isConDettaglio() { return !isGruppo() && r().schedulazione().piuDate(); }
        public boolean isSenzaDettaglio() { return !isConDettaglio(); }
        public String getDettaglioConsegna() {
            if (!isConDettaglio()) return null;
            return r().schedulazione().dettaglio().size() + " schedulazioni: la data della riga e' l'ultima."
                    + " Clic per il dettaglio";
        }
        /** Quantita' aperta non confermata da SAP: resta residuo da consegnare, si avvisa (23/12). */
        public String getAvvisoKg() {
            if (isGruppo() || r().schedulazione().nonConfermataSap().signum() == 0) return null;
            return "Di cui " + Formati.kg(r().schedulazione().nonConfermataSap()) + " kg non confermati da SAP";
        }
        public String getColoreKg() {
            return isGruppo() || r().schedulazione().nonConfermataSap().signum() == 0 ? getSfondo() : "#FFF3E0";
        }
        public String getOrdineCliente() { return isGruppo() ? "" : testo(r().schedulazione().ordineCliente()); }
        public String getCommittente() { return isGruppo() ? "" : testo(r().schedulazione().committente()); }
        public String getDestinatario() { return isGruppo() ? "" : testo(r().schedulazione().destinatario()); }
        /** Nome del destinatario come tooltip sul codice (18/12). */
        public String getNomeDestinatario() {
            return isGruppo() ? null : m_modello.nomeDestinatario(r().schedulazione().destinatario());
        }
        public String getZona() { return isGruppo() ? "" : testo(r().schedulazione().zona()); }
        public String getMateriale() { return isGruppo() ? "" : testo(r().schedulazione().materiale()); }
        /** Sul gruppo, la colonna mostra le righe in coda escluse dai totali. */
        /**
         * Sul gruppo per destinatario, la colonna mostra il suo nome (18/12) e le righe in coda escluse dai totali;
         * sulla schedulazione la descrizione del materiale.
         */
        public String getDescrizione() {
            if (!isGruppo()) return testo(r().schedulazione().descrizione());
            String nome = m_modello.nomeDestinatario(g());
            String coda = getDiCuiInCoda();
            if (nome.isEmpty()) return coda;
            return coda.isEmpty() ? nome : nome + " · " + coda;
        }
        public String getKg() { return Formati.kg(isGruppo() ? g().quantitaTotale() : r().quantita()); }
        public String getLordoSap() { return isGruppo() ? "" : Formati.kg(r().schedulazione().pesoLordoSapKg()); }
        public String getLordoStimato() { return Formati.kg(isGruppo() ? g().pesoLordoStimatoKg() : r().pesoLordoStimatoKg()); }
        public String getPallet() {
            if (isGruppo()) return String.valueOf(g().pallet());
            return r().pallet().map(String::valueOf).orElse("");
        }
        public String getCopertura() {
            if (isGruppo()) return g().righeNonCoperte() == 0 ? "" : g().righeNonCoperte() + " non coperte";
            if (r().isInCoda()) return "In coda – Viaggio " + r().inCoda().idViaggio();
            String testo = Formati.copertura(r().esito());
            // in parte coperta: quanto c'e' in stock E rispetto al fabbisogno (es. "Parziale 190/200")
            return r().esito() == it.eone.carico.core.regole.EsitoCopertura.PARZIALE
                    ? testo + " " + Formati.kg(r().copertura().disponibile()) + "/" + Formati.kg(r().quantita())
                    : testo;
        }
        /** "101" sulle righe in coda: link alla pagina del Viaggio (15/12). */
        public String getViaggio() { return isInCoda() ? String.valueOf(r().inCoda().idViaggio()) : ""; }
        public void onViaggio(ActionEvent ae) { if (isInCoda()) apriViaggio(r().inCoda().idViaggio()); }
        public java.math.BigDecimal getKgOrdinamento() { return isGruppo() ? null : r().quantita(); }

        public String getColoreCopertura() {
            if (isGruppo()) return null;
            return r().isInCoda() ? IN_CODA_FORTE : Formati.coloreCopertura(r().esito());
        }
        public String getPartita() {
            if (isGruppo()) return "";
            if (r().isInCoda()) return String.join(", ", r().inCoda().partite());
            // senza proposta si mostrano tra parentesi le partite in stock E della posizione
            if (!r().copertura().proposte().isEmpty()) {
                return String.join(" + ", r().copertura().proposte().stream().map(p -> p.partita()).toList());
            }
            return r().copertura().proposta().map(p -> p.partita()).orElseGet(() -> {
                var c = r().copertura().candidate();
                return c.isEmpty() ? "" : "(" + String.join(", ", c.stream().map(p -> p.partita()).toList()) + ")";
            });
        }
        /** Residuo di una consegna parziale (18/12): kg gia' consegnati della schedulazione, vuoto se intera. */
        public String getGiaSpedito() {
            if (isGruppo()) return "";
            var g = r().schedulazione().giaConsegnata();
            return g.signum() > 0 ? Formati.kg(g) : "";
        }
        public String getColoreGiaSpedito() {
            return !isGruppo() && r().schedulazione().giaConsegnata().signum() > 0 ? "#FFE0B2" : getSfondo();
        }
        public String getDettaglioGiaSpedito() {
            if (isGruppo() || r().schedulazione().giaConsegnata().signum() == 0) return null;
            var s = r().schedulazione();
            return "Residuo di una consegna parziale: posizione da " + Formati.kg(s.quantitaOrdinata()) + " kg, gia' consegnati "
                    + Formati.kg(s.giaConsegnata()) + " kg, restano " + Formati.kg(s.quantitaDaCaricare()) + " kg";
        }
        public String getStockLibero() { return isGruppo() ? "" : Formati.kg(r().stockLibero()); }
        public String getImballo() {
            if (isGruppo()) return "";
            String t = Formati.imballo(r().imballo());
            return t.isEmpty() ? "imposta…" : t;
        }

        /** Tooltip: composizione dell'imballo, parti dell'eccezione o motivo per cui manca. */
        public String getDettaglioImballo() {
            if (isGruppo()) return "";
            String d = Formati.dettaglioImballo(r().imballo());
            return (d.isEmpty() ? "" : d + "\n") + "S = specifico per il cliente, G = generale, E = eccezione. Clic per cambiarlo.";
        }

        public String getColoreImballo() {
            if (isGruppo()) return null;
            return Formati.imballo(r().imballo()).startsWith("Da rivedere") ? "#B00020" : null;
        }

        /** Clic sull'imballo: popup per cambiarlo, anche su piu' imballi. */
        public void onImballo(ActionEvent ae) {
            if (!isGruppo()) apriImballo(r());
        }
        public String getBlocco() { return isGruppo() ? "" : testo(r().schedulazione().blocco()); }
        public String getColoreBlocco() { return isGruppo() || !r().schedulazione().bloccata() ? getSfondo() : "#FFCDD2"; }
        public String getImballoMancante() {
            return isGruppo() || r().stima().isPresent() ? "" : "Imballo non definito";
        }

        private String testo(String s) { return s == null ? "" : s; }
    }
}
