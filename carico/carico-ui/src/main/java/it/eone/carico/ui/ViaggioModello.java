package it.eone.carico.ui;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Conduzione;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.regole.EsitoCopertura;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.GestioneViaggiService.Testata;
import it.eone.carico.core.servizi.OperazioniCaricoService;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Logica del dettaglio di un Viaggio, senza CaptainCasa: testata del trasporto come testi modificabili,
 * BPM e righe in un'unica lista (come i gruppi del cruscotto), azioni con i controlli di stato del nucleo.
 */
public class ViaggioModello implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Una voce della lista: testata di un BPM, oppure una sua riga. */
    public record Voce(Bpm bpm, RigaBpm riga) implements Serializable {
        public boolean isBpm() { return riga == null; }
    }

    private transient GestioneViaggiService servizio;
    private final String societa;
    private final long idViaggio;
    private Viaggio viaggio;
    private Map<RiferimentoSchedulazione, EsitoCopertura> esiti = new HashMap<>();
    /** Anomalie di allineamento con SAP per BPM e riga ("idBpm/riga"); testo se il controllo non e' riuscito. */
    private Map<String, String> anomalie = new HashMap<>();
    /** Indirizzi dei destinatari, letti con lo stock all'apertura e con "Rileggi". */
    private Map<String, it.eone.carico.core.porte.ConnettoreSap.IndirizzoSpedizione> indirizzi = new HashMap<>();
    private String controlloNonRiuscito;
    private boolean confermaAnnullamento;
    private boolean confermaCaricoManuale;
    private boolean confermaSpedizione;

    // testata in modifica (testi come li scrive l'operatore)
    private LocalDate dataCarico;
    private String vettore, vettore2, mezzo, portataKg, postiPallet, targa, targaRimorchio, container, sigilli, vgmKg;
    private String oraCarico, oreFinestra, noteTrasporto, paeseTarga;

    public ViaggioModello(GestioneViaggiService servizio, String societa, long idViaggio) {
        this.servizio = servizio;
        this.societa = societa;
        this.idViaggio = idViaggio;
    }

    private GestioneViaggiService servizio() {
        if (servizio == null) {
            servizio = CaricoUi.get().viaggi();
        }
        return servizio;
    }

    /** Rilegge il Viaggio; con {@code daStock} rilegge anche lo stock E e riapplica la copertura. */
    public void carica(boolean daStock) {
        avvisoTrasporto = null;
        avvisoCondizioni = null;
        avvisoBlocchi = null;
        tappeFuoriTrasporto = 0;
        viaggio = servizio().dettaglio(societa, idViaggio);
        if (daStock) {
            esiti = new HashMap<>(servizio().aggiornaDaStock(viaggio));
            verificaAllineamento();
            leggiIndirizzi();
        }
        // 18/12: le modifiche al trasporto non ancora salvate sopravvivono alla rilettura (azione su una tappa,
        // salvataggio rifiutato...): si riportano sopra i valori appena letti
        Object[] inModifica = isTestataModificata() ? campiTestata() : null;
        Object[] primaSalvata = testataSalvata;
        copiaTestata();
        if (inModifica != null && isTestataModificabile()) {
            Object[] nuovi = campiTestata();
            for (int i = 0; i < nuovi.length; i++) {
                if (!uguali(inModifica[i], primaSalvata[i])) nuovi[i] = inModifica[i];
            }
            impostaCampiTestata(nuovi);
        }
        confermaAnnullamento = false;
        confermaCaricoManuale = false;
        confermaSpedizione = false;
    }

    /**
     * Controllo di allineamento con SAP (righe lavorate fuori dal flusso). Se SAP non risponde il Viaggio si mostra
     * lo stesso, con l'avviso: i passaggi in avanti rifaranno il controllo e lo rifiuteranno se serve.
     */
    public void verificaAllineamento() {
        try {
            registraAnomalie(servizio().anomalie(viaggio));
            controlloNonRiuscito = null;
        } catch (RuntimeException e) {
            anomalie = new HashMap<>();
            controlloNonRiuscito = "Controllo di allineamento con SAP non riuscito: " + e.getMessage();
        }
    }

    private void leggiIndirizzi() {
        try {
            indirizzi = new HashMap<>(servizio().indirizzi(viaggio));
        } catch (RuntimeException e) {
            indirizzi = new HashMap<>();   // la pagina mostra il solo codice
        }
    }

    /** "Nome – Via Roma 1, 42015 Correggio (RE) IT", o vuoto se non noto. */
    public String indirizzo(Bpm b) {
        var i = indirizzi.get(b.destinatario());
        if (i == null) return "";
        String t = i.testo();
        return (i.nome() == null || i.nome().isBlank() ? "" : i.nome().trim() + (t.isEmpty() ? "" : " – ")) + t;
    }

    /** Anomalie arrivate da un passaggio rifiutato: si mostrano subito sulle righe. */
    public void registraAnomalie(List<it.eone.carico.core.servizi.AllineamentoSap.Anomalia> lista) {
        Map<String, String> m = new HashMap<>();
        lista.forEach(a -> m.put(a.idBpm() + "/" + a.riga(), a.testo()));
        anomalie = m;
    }

    /** Anomalia della riga, o null. */
    public String anomalia(Bpm b, RigaBpm r) {
        return anomalie.get(b.id().orElse(null) + "/" + r.riga());
    }

    /** Il BPM ha almeno una riga non allineata. */
    public boolean bpmConAnomalie(Bpm b) {
        return b.righe().stream().anyMatch(r -> anomalia(b, r) != null);
    }

    /** "2 righe non piu' allineate con SAP: ..." per la testata della pagina, o vuoto. */
    public String avvisoAllineamento() {
        if (controlloNonRiuscito != null) {
            return controlloNonRiuscito;
        }
        if (anomalie.isEmpty()) {
            return "";
        }
        int n = anomalie.size();
        return (n == 1 ? "1 riga non piu' allineata" : n + " righe non piu' allineate") + " con SAP (lavorate fuori dal flusso):"
                + " il Viaggio non puo' andare avanti. Togliere le righe segnalate o annullare il Viaggio.";
    }

    private void copiaTestata() {
        dataCarico = viaggio.dataCarico().orElse(null);
        vettore = viaggio.vettore().orElse("");
        vettore2 = viaggio.vettore2().orElse("");
        Optional<Mezzo> m = viaggio.mezzo();
        mezzo = m.map(Mezzo::codice).orElse("");
        portataKg = m.map(x -> x.portataKg().stripTrailingZeros().toPlainString()).orElse("");
        postiPallet = m.map(x -> String.valueOf(x.postiPallet())).orElse("");
        DatiCamion d = viaggio.datiCamion();
        targa = testo(d.targa());
        targaRimorchio = testo(d.targaRimorchio());
        paeseTarga = testo(d.paeseTarga());
        container = testo(d.container());
        sigilli = String.join(", ", d.sigilli());
        vgmKg = d.pesoVgmKg() == null ? "" : d.pesoVgmKg().stripTrailingZeros().toPlainString();
        oraCarico = viaggio.oraCarico().map(o -> o.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))).orElse("");
        oreFinestra = viaggio.oreFinestra().map(String::valueOf).orElse("");
        noteTrasporto = viaggio.noteTrasporto().orElse("");
        testataSalvata = campiTestata();
    }

    // ------------------------------------------------------------------ modifiche non salvate (18/12)

    /** Campi del trasporto come erano all'ultima lettura o all'ultimo salvataggio. */
    private Object[] testataSalvata;

    private Object[] campiTestata() {
        return new Object[]{dataCarico, vettore, vettore2, mezzo, portataKg, postiPallet, targa, targaRimorchio,
                container, sigilli, vgmKg, oraCarico, oreFinestra, noteTrasporto, paeseTarga};
    }

    private void impostaCampiTestata(Object[] c) {
        dataCarico = (LocalDate) c[0];
        vettore = (String) c[1];
        vettore2 = (String) c[2];
        mezzo = (String) c[3];
        portataKg = (String) c[4];
        postiPallet = (String) c[5];
        targa = (String) c[6];
        targaRimorchio = (String) c[7];
        container = (String) c[8];
        sigilli = (String) c[9];
        vgmKg = (String) c[10];
        oraCarico = (String) c[11];
        oreFinestra = (String) c[12];
        noteTrasporto = (String) c[13];
        paeseTarga = (String) c[14];
    }

    /** Vuoto e null sono la stessa cosa, e gli spazi in testa e in coda non contano. */
    private static boolean uguali(Object a, Object b) {
        Object x = a instanceof String t ? t.trim() : a;
        Object y = b instanceof String t ? t.trim() : b;
        if ("".equals(x)) x = null;
        if ("".equals(y)) y = null;
        return Objects.equals(x, y);
    }

    /** Vero se l'operatore ha cambiato qualche dato del trasporto senza salvarlo. */
    public boolean isTestataModificata() {
        if (testataSalvata == null || viaggio == null) return false;
        Object[] ora = campiTestata();
        for (int i = 0; i < ora.length; i++) {
            if (!uguali(ora[i], testataSalvata[i])) return true;
        }
        return false;
    }

    /** Toglie le modifiche non salvate: tornano i dati del trasporto salvati. */
    public void annullaModificheTestata() {
        if (testataSalvata != null) impostaCampiTestata(testataSalvata.clone());
    }

    /** Salva la testata; i numeri si controllano qui, gli stati nel nucleo. */
    public void salvaTestata() {
        Mezzo m = null;
        if (!vuoto(mezzo)) {
            BigDecimal portata = numero(portataKg, "Portata");
            if (portata == null) {
                throw new TransizioneNonAmmessa("Con il mezzo serve la portata in kg");
            }
            BigDecimal posti = numero(postiPallet, "Posti pallet");
            m = new Mezzo(mezzo.trim(), portata, posti == null ? 0 : posti.intValue());
        }
        List<String> s = vuoto(sigilli) ? List.of()
                : Arrays.stream(sigilli.split("[,;]")).map(String::trim).filter(x -> !x.isEmpty()).toList();
        String paese = nulla(paeseTarga);
        if (paese != null && !paese.trim().matches("[A-Za-z]{2,3}")) {
            throw new IllegalArgumentException("Paese della targa: codice ISO di 2 lettere (IT, RO, PL...)");
        }
        DatiCamion d = new DatiCamion(nulla(targa), nulla(targaRimorchio), nulla(container), s, numero(vgmKg, "Peso VGM"),
                paese);
        viaggio = servizio().aggiornaTestata(societa, idViaggio, new Testata(dataCarico, vettore, vettore2, m, d,
                ora(oraCarico), ore(oreFinestra), noteTrasporto == null ? "" : noteTrasporto));
        copiaTestata();
    }

    // ------------------------------------------------------------------ lista BPM e righe

    public List<Voce> voci() {
        List<Voce> out = new ArrayList<>();
        for (Bpm b : viaggio.bpm()) {
            out.add(new Voce(b, null));
            b.righe().forEach(r -> out.add(new Voce(b, r)));
        }
        return out;
    }

    /** Esito di copertura della riga, se lo stock e' stato riletto; altrimenti dalle partite proposte. */
    public EsitoCopertura esito(RigaBpm r) {
        EsitoCopertura e = esiti.get(r.schedulazione());
        if (e != null) {
            return e;
        }
        return GestioneViaggiService.coperta(r) ? EsitoCopertura.COPERTA : EsitoCopertura.SCOPERTA;
    }

    /** Copertura del BPM a tre livelli: tutte le righe coperte, nessuna, oppure in parte. */
    public String coperturaBpm(Bpm b) {
        long coperte = b.righe().stream().filter(GestioneViaggiService::coperta).count();
        if (coperte == 0) return "Scoperto";
        return coperte == b.righe().size() ? "Completo" : "Parziale " + coperte + "/" + b.righe().size();
    }

    // ------------------------------------------------------------------ azioni

    public void togliRiga(Bpm b, RigaBpm r) {
        viaggio = servizio().togliRiga(societa, idViaggio, id(b), r.riga());
    }

    public void conferma(Bpm b) {
        viaggio = servizio().impostaComposizione(societa, idViaggio, id(b), StatoComposizione.C);
    }

    public void riapriComposizione(Bpm b) {
        viaggio = servizio().impostaComposizione(societa, idViaggio, id(b), StatoComposizione.B);
    }

    public void avviaPreparazione(Bpm b) {
        viaggio = servizio().avviaPreparazione(societa, idViaggio, id(b));
    }

    public void prelievoEffettuato(Bpm b) {
        viaggio = servizio().prelievoEffettuato(societa, idViaggio, id(b));
    }

    /** Sposta la tappa di un posto: -1 verso la prima, +1 verso l'ultima. */
    public void spostaTappa(Bpm b, int direzione) {
        viaggio = servizio().spostaTappa(societa, idViaggio, id(b), direzione);
    }

    public boolean isTappeModificabili() {
        return viaggio != null && GestioneViaggiService.tappeModificabili(viaggio) && viaggio.bpm().size() > 1;
    }

    public int tappa(Bpm b) {
        return GestioneViaggiService.tappa(viaggio, b);
    }

    public int numeroTappe() {
        return viaggio == null ? 0 : viaggio.bpm().size();
    }

    public void retrocedi(Bpm b) {
        viaggio = servizio().retrocedi(societa, idViaggio, id(b));
    }

    public void rendiDisponibile() {
        viaggio = servizio().rendiDisponibile(societa, idViaggio);
    }

    public void riapri() {
        viaggio = servizio().riapri(societa, idViaggio);
    }

    /** Primo clic: chiede conferma; secondo clic: annulla. true = Viaggio annullato. */
    public boolean annulla() {
        if (!confermaAnnullamento) {
            confermaAnnullamento = true;
            return false;
        }
        servizio().annulla(societa, idViaggio);
        return true;
    }

    public void lasciaStareAnnullamento() { confermaAnnullamento = false; }

    /**
     * Presa in mano del carico da parte dell'ufficio (FCS non disponibile). Primo clic: chiede conferma, perche'
     * da quel momento FCS non puo' piu' scrivere sul Viaggio; secondo clic: avvia. true = carico manuale avviato.
     */
    public boolean avviaCaricoManuale(OperazioniCaricoService operazioni, String utente) {
        if (!confermaCaricoManuale) {
            confermaCaricoManuale = true;
            return false;
        }
        confermaCaricoManuale = false;
        viaggio = operazioni.avviaCaricoManuale(societa, idViaggio, utente);
        return true;
    }

    public void lasciaStareCaricoManuale() { confermaCaricoManuale = false; }

    /**
     * Crea le consegne in SAP di un Viaggio caricato da FCS e chiuso (17/12: la consegna la crea l'ufficio, non FCS;
     * il carico manuale ha lo stesso pulsante nella sua pagina). Primo clic: chiede conferma; secondo: crea.
     * null = in attesa di conferma. Ripetibile se SAP si ferma a meta': riparte dal BPM senza consegna.
     */
    public OperazioniCaricoService.EsitoSpedizione spedisci(OperazioniCaricoService operazioni, String utente) {
        if (!confermaSpedizione) {
            confermaSpedizione = true;
            return null;
        }
        confermaSpedizione = false;
        return operazioni.spedisci(societa, idViaggio, utente, it.eone.carico.core.persistenza.Registro.Origine.UI);
    }

    public void lasciaStareSpedizione() { confermaSpedizione = false; }
    public boolean isConfermaSpedizione() { return confermaSpedizione; }

    public void riapriCamion(OperazioniCaricoService operazioni, String utente) {
        viaggio = operazioni.riapriCamion(societa, idViaggio, utente);
    }

    /** Camion chiuso da FCS e nessuna consegna ancora creata: si puo' riaprire. */
    public boolean isRiapribile() {
        return isSpedibile() && viaggio.bpm().stream().noneMatch(b -> b.consegna().isPresent());
    }

    /** Camion chiuso da FCS: l'ufficio crea le consegne. */
    public boolean isSpedibile() {
        return viaggio.conduzione() == Conduzione.FCS && viaggio.stato() == StatoCarico.CHIUSO;
    }

    // ------------------------------------------------------------------ cosa si puo' fare adesso

    public boolean isInComposizione() { return viaggio.stato() == StatoCarico.IN_COMPOSIZIONE; }
    public boolean isTestataModificabile() { return viaggio.stato() != StatoCarico.CHIUSO && viaggio.stato() != StatoCarico.SPEDITO; }
    public boolean isDisponibile() { return viaggio.stato() == StatoCarico.DISPONIBILE; }
    public boolean isConfermaAnnullamento() { return confermaAnnullamento; }
    public boolean isConfermaCaricoManuale() { return confermaCaricoManuale; }

    /** FCS conduce il Viaggio, pronto o gia' in carico: l'ufficio puo' prenderlo in mano. */
    public boolean isCaricoManualePossibile() {
        return viaggio.conduzione() == Conduzione.FCS
                && (viaggio.stato() == StatoCarico.DISPONIBILE || viaggio.stato() == StatoCarico.IN_CARICO);
    }

    /** Il Viaggio e' condotto a mano e non ancora spedito: si apre la schermata del carico manuale. */
    public boolean isInCaricoManuale() {
        return viaggio.conduzione() == Conduzione.MANUALE
                && (viaggio.stato() == StatoCarico.IN_CARICO || viaggio.stato() == StatoCarico.CHIUSO);
    }

    public static boolean righeModificabili(Bpm b) {
        return b.statoComposizione() != StatoComposizione.C
                && b.statoPreparazione().codice() < StatoPreparazione.DA_PREPARARE.codice();
    }

    // ------------------------------------------------------------------ dati

    public Viaggio viaggio() { return viaggio; }
    public long idViaggio() { return idViaggio; }

    public LocalDate getDataCarico() { return dataCarico; }
    public void setDataCarico(LocalDate v) { dataCarico = v; }
    public String getVettore() { return vettore; }
    /**
     * Vettore scelto (26/12): ora e ampiezza della finestra si riempiono con quelle che il vettore propone (le sue,
     * altrimenti quelle del file), ma solo dove sono vuote o ancora uguali alla proposta del vettore di prima. Un
     * valore scritto a mano resta.
     */
    public void setVettore(String v) {
        String nuovo = v == null ? "" : v.trim();
        String prima = vettore == null ? "" : vettore.trim();
        vettore = v;
        if (nuovo.equals(prima) || viaggio == null) return;
        try {
            var vecchia = servizio().finestraProposta(societa, prima);
            var proposta = servizio().finestraProposta(societa, nuovo);
            if (vuotoOUguale(oraCarico, testoOra(vecchia.ora()))) oraCarico = testoOra(proposta.ora());
            if (vuotoOUguale(oreFinestra, String.valueOf(vecchia.ore()))) oreFinestra = String.valueOf(proposta.ore());
        } catch (RuntimeException e) {
            // senza proposta restano i valori scritti: si possono sempre inserire a mano
        }
    }

    private static boolean vuotoOUguale(String campo, String proposta) {
        String c = campo == null ? "" : campo.trim();
        return c.isEmpty() || c.equals(proposta);
    }

    private static String testoOra(java.time.LocalTime o) {
        return o == null ? "" : o.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
    }
    public String getVettore2() { return vettore2; }
    public void setVettore2(String v) { vettore2 = v; }
    public String getMezzo() { return mezzo; }
    /**
     * Mezzo scelto dall'elenco: portata e posti pallet si prendono dall'anagrafica (si possono ancora correggere
     * per un camion particolare). Un codice che non e' in anagrafica lascia i valori scritti a mano.
     */
    public void setMezzo(String v) {
        String nuovo = v == null ? "" : v.trim();
        boolean cambiato = !nuovo.equals(mezzo == null ? "" : mezzo.trim());
        mezzo = nuovo;
        if (cambiato && !nuovo.isEmpty()) {
            try {
                servizio().mezzi().trova(societa, nuovo).ifPresent(a -> {
                    portataKg = a.portataKg().stripTrailingZeros().toPlainString();
                    postiPallet = String.valueOf(a.postiPallet());
                });
            } catch (RuntimeException e) {
                // anagrafica non leggibile: restano i valori scritti
            }
        }
    }

    /** Avviso tappe senza freight unit, calcolato una volta per lettura del Viaggio (null = da calcolare). */
    private String avvisoTrasporto;
    private int tappeFuoriTrasporto;

    /** Avviso se alcune tappe non avranno la freight unit (condizione di spedizione non rilevante per il trasporto). */
    public String avvisoTrasporto() {
        if (avvisoTrasporto == null) {
            java.util.List<String> t;
            try {
                t = servizio().tappeSenzaTrasporto(viaggio());
            } catch (RuntimeException e) {
                t = java.util.List.of();
            }
            tappeFuoriTrasporto = t.size();
            avvisoTrasporto = t.isEmpty() ? "" : "Senza freight unit, quindi fuori dall'ordine di trasporto: "
                    + String.join("; ", t) + ". Condizione di spedizione da correggere sull'ordine prima della consegna.";
        }
        return avvisoTrasporto;
    }

    private String avvisoCondizioni;
    private String avvisoBlocchi;

    /**
     * Avviso se un ordine ancora da consegnare e' bloccato in SAP (19/12): il fido cambia nel tempo, e accorgersene
     * a camion carico vuol dire consegne rifiutate. Calcolato una volta per lettura (una chiamata a SAP).
     */
    public String avvisoBlocchi() {
        if (avvisoBlocchi == null) {
            java.util.Map<String, String> b;
            try {
                b = viaggio() == null || viaggio().stato() == StatoCarico.SPEDITO ? java.util.Map.of()
                        : servizio().ordiniBloccati(viaggio());
            } catch (RuntimeException e) {
                b = java.util.Map.of();
            }
            java.util.List<String> elenco = new java.util.ArrayList<>();
            b.forEach((o, m) -> elenco.add(o + " (" + m + ")"));
            avvisoBlocchi = elenco.isEmpty() ? "" : "Ordini bloccati in SAP: " + String.join(", ", elenco)
                    + ". Le consegne non si creano finche' non vengono sbloccati (fido: decisioni di credito documentate"
                    + " o limite del cliente).";
        }
        return avvisoBlocchi;
    }

    /**
     * Avviso se una tappa ha ordini con condizioni di spedizione diverse (18/12): SAP farebbe piu' consegne. Solo
     * finche' il Viaggio non e' spedito. Calcolato una volta per lettura.
     */
    public String avvisoCondizioni() {
        if (avvisoCondizioni == null) {
            java.util.List<String> t;
            try {
                t = viaggio() == null || viaggio().stato() == StatoCarico.SPEDITO ? java.util.List.of()
                        : servizio().tappeConCondizioniDiverse(viaggio());
            } catch (RuntimeException e) {
                t = java.util.List.of();
            }
            avvisoCondizioni = t.isEmpty() ? "" : "Condizioni di spedizione diverse nella stessa tappa (SAP farebbe piu'"
                    + " consegne): " + String.join(" | ", t) + ". Allineare la condizione sugli ordini in SAP prima di"
                    + " rendere il Viaggio disponibile.";
        }
        return avvisoCondizioni;
    }

    /** Vero se nessuna tappa avra' la freight unit: l'ordine di trasporto non avrebbe niente da contenere. */
    public boolean nessunaTappaNelTrasporto() {
        avvisoTrasporto();
        long tappe = viaggio() == null ? 0 : viaggio().bpm().stream().filter(b -> !b.righe().isEmpty()).count();
        return tappeFuoriTrasporto > 0 && tappeFuoriTrasporto >= tappe;
    }

    /** Ruolo Carrier gia' letto per vettore (Boolean.TRUE/FALSE; assente = non letto o non si sa). */
    private final java.util.Map<String, Boolean> carrierLetto = new java.util.HashMap<>();

    /**
     * Avviso se il vettore (o il vettore 2) scelto non ha il ruolo Carrier in SAP: il Viaggio si fa lo stesso, ma non
     * si potra' creare l'ordine di trasporto. Vuoto se e' Carrier, se non c'e' vettore o se SAP non risponde.
     */
    public String avvisoCarrier() {
        StringBuilder sb = new StringBuilder();
        for (String v : new String[]{vettore, vettore2}) {
            if (v == null || v.isBlank()) continue;
            String c = v.trim();
            Boolean ok = carrierLetto.get(c);
            if (ok == null) {
                try {
                    var s = servizio().vettori().carrier(java.util.List.of(c));
                    if (s.isPresent()) {
                        ok = s.get().contains(c);
                        carrierLetto.put(c, ok);
                    }
                } catch (RuntimeException e) {
                    // anagrafica vettori non attiva: nessun avviso
                }
            }
            if (Boolean.FALSE.equals(ok)) {
                if (sb.length() > 0) sb.append(" ");
                sb.append("Il vettore ").append(c).append(" non ha il ruolo Carrier in SAP: il Viaggio si fa,")
                        .append(" ma non si potra' creare l'ordine di trasporto finche' il ruolo non viene aggiunto.");
            }
        }
        return sb.toString();
    }

    /** Vettori proponibili: gli attivi abilitati, piu' quello gia' nel Viaggio. Codice e "codice – nome". */
    public java.util.LinkedHashMap<String, String> vettoriProponibili(String attuale) {
        java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<>();
        out.put("", "");
        try {
            servizio().vettori().attivi(societa).forEach(v -> out.put(v.fornitore(), v.descrizione()));
        } catch (RuntimeException e) {
            // senza anagrafica si sceglie solo il vettore gia' indicato
        }
        if (attuale != null && !attuale.isBlank()) out.putIfAbsent(attuale.trim(), attuale.trim());
        return out;
    }

    /** Mezzi proponibili: gli attivi dell'anagrafica, piu' quello del Viaggio se non c'e' piu'. Codice e descrizione. */
    public java.util.LinkedHashMap<String, String> mezziProponibili() {
        java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<>();
        out.put("", "");
        try {
            servizio().mezzi().attivi(societa).forEach(a -> out.put(a.codice(), a.codice()
                    + (a.descrizione() == null ? "" : " – " + a.descrizione())
                    + " (" + a.portataKg().stripTrailingZeros().toPlainString() + " kg, " + a.postiPallet() + " pallet)"));
        } catch (RuntimeException e) {
            // senza anagrafica si sceglie solo il mezzo gia' indicato
        }
        if (mezzo != null && !mezzo.isBlank()) out.putIfAbsent(mezzo.trim(), mezzo.trim());
        return out;
    }

    /** "BILICO: 8.808 di 28.000 kg (31,5%), 15 di 33 pallet" o vuoto senza mezzo. */
    public String capienza() {
        if (viaggio == null || viaggio.mezzo().isEmpty()) return "";
        var m = viaggio.mezzo().get();
        var s = new it.eone.carico.core.regole.CalcoloSaturazione().calcola(viaggio);
        String kg = s.pesoLordoKg().map(p -> Formati.kg(p) + " di " + Formati.kg(m.portataKg()) + " kg"
                + s.percentualePeso().map(x -> " (" + x.toPlainString().replace('.', ',') + "%)").orElse(""))
                .orElse("peso lordo incompleto su " + Formati.kg(m.portataKg()) + " kg");
        String pallet = m.postiPallet() > 0 ? ", " + s.pallet() + " di " + m.postiPallet() + " pallet" : ", " + s.pallet() + " pallet";
        return "Mezzo " + m.codice() + ": " + kg + pallet;
    }

    /** Il carico stimato supera portata o posti pallet del mezzo. */
    public boolean oltreCapienza() {
        if (viaggio == null || viaggio.mezzo().isEmpty()) return false;
        var s = new it.eone.carico.core.regole.CalcoloSaturazione().calcola(viaggio);
        return s.superaPortata() || (viaggio.mezzo().get().postiPallet() > 0 && s.superaPosti());
    }
    public String getPortataKg() { return portataKg; }
    public void setPortataKg(String v) { portataKg = v; }
    public String getPostiPallet() { return postiPallet; }
    public void setPostiPallet(String v) { postiPallet = v; }
    public String getOraCarico() { return oraCarico; }
    public void setOraCarico(String v) { oraCarico = v; }
    public String getOreFinestra() { return oreFinestra; }
    public void setOreFinestra(String v) { oreFinestra = v; }

    /** "8", "8:30", "08:30", "830" -> ora; vuoto -> null (quella predefinita). */
    static java.time.LocalTime ora(String s) {
        if (vuoto(s)) return null;
        String t = s.trim().replace('.', ':');
        if (t.matches("\\d{1,2}")) t = t + ":00";
        if (t.matches("\\d{3,4}")) t = t.substring(0, t.length() - 2) + ":" + t.substring(t.length() - 2);
        if (t.matches("\\d:\\d{2}")) t = "0" + t;
        try {
            return java.time.LocalTime.parse(t);
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Ora di carico: scrivere ad esempio 08:00");
        }
    }

    /** Ampiezza della finestra in ore; vuoto -> null (quella predefinita). */
    static Integer ore(String s) {
        if (vuoto(s)) return null;
        try {
            int n = Integer.parseInt(s.trim());
            if (n >= 1 && n <= 24) return n;
        } catch (NumberFormatException e) {
            // sotto
        }
        throw new IllegalArgumentException("Ampiezza della finestra: un numero di ore da 1 a 24");
    }
    public String getNoteTrasporto() { return noteTrasporto; }
    public void setNoteTrasporto(String v) { noteTrasporto = v; }
    public String getTarga() { return targa; }
    public void setTarga(String v) { targa = v; }
    public String getPaeseTarga() { return paeseTarga; }
    public void setPaeseTarga(String v) { paeseTarga = v; }
    public String getTargaRimorchio() { return targaRimorchio; }
    public void setTargaRimorchio(String v) { targaRimorchio = v; }
    public String getContainer() { return container; }
    public void setContainer(String v) { container = v; }
    public String getSigilli() { return sigilli; }
    public void setSigilli(String v) { sigilli = v; }
    public String getVgmKg() { return vgmKg; }
    public void setVgmKg(String v) { vgmKg = v; }

    private static long id(Bpm b) {
        return b.id().orElseThrow(() -> new IllegalStateException("BPM non salvato"));
    }

    private static boolean vuoto(String s) { return s == null || s.isBlank(); }
    private static String nulla(String s) { return vuoto(s) ? null : s.trim(); }
    private static String testo(String s) { return s == null ? "" : s; }

    /** Numero scritto dall'operatore: accetta la virgola decimale e i punti delle migliaia. */
    static BigDecimal numero(String s, String campo) {
        if (vuoto(s)) {
            return null;
        }
        String t = s.trim().replace(" ", "");
        if (t.contains(",")) {
            t = t.replace(".", "").replace(',', '.');
        } else if (t.matches("\\d{1,3}(\\.\\d{3})+")) {
            t = t.replace(".", ""); // "28.000" scritto all'italiana sono ventottomila
        }
        try {
            BigDecimal n = new BigDecimal(t);
            if (n.signum() < 0) {
                throw new TransizioneNonAmmessa(campo + ": il valore non puo' essere negativo");
            }
            return n;
        } catch (NumberFormatException e) {
            throw new TransizioneNonAmmessa(campo + ": '" + s + "' non e' un numero");
        }
    }
}
