package it.eone.carico.ui;

import it.eone.carico.core.servizi.OperazioniCaricoService;
import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.RegoleCompatibilita;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.PreparazioneCaricoService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lista e dettaglio dei Viaggi senza CaptainCasa, con un nucleo vero su dati in memoria. */
class ViaggiModelliTest {

    static class Repo implements ViaggioRepository {
        final Map<Long, Viaggio> dati = new HashMap<>();
        final AtomicLong seq = new AtomicLong(100);
        final AtomicLong seqBpm = new AtomicLong(1);

        @Override public void salva(Viaggio v) {
            if (v.id().isEmpty()) v.assegnaId(seq.incrementAndGet());
            for (Bpm b : v.bpm()) {
                if (b.id().isEmpty()) b.assegnaId(seqBpm.getAndIncrement());
                b.assegnaViaggio(v.id().get());
            }
            dati.put(v.id().get(), v);
        }
        @Override public Optional<Viaggio> trova(String societa, long id) { return Optional.ofNullable(dati.get(id)); }
        @Override public List<Viaggio> perStato(String societa, StatoCarico s) {
            return dati.values().stream().filter(v -> v.stato() == s).toList();
        }
        @Override public boolean elimina(String societa, long id) { return dati.remove(id) != null; }
        @Override public List<Impegno> impegniAperti(String societa) {
            List<Impegno> out = new ArrayList<>();
            dati.values().forEach(v -> v.bpm().forEach(b -> b.righe().forEach(r -> r.partite().forEach(p ->
                    out.add(new Impegno(v.id().get(), r.schedulazione(), p.partita(), p.quantita()))))));
            return out;
        }
    }

    static class Sap implements ConnettoreSap {
        final List<StockPartita> stock = new ArrayList<>();
        final Map<String, String> condizioni = new HashMap<>();
        @Override public Map<String, String> condizioniSpedizione(java.util.Collection<String> ordini) { return condizioni; }
        @Override public List<SchedulazioneAperta> schedulazioniAperte(FiltroSchedulazioni f) { return List.of(); }
        @Override public List<StockPartita> stockSuOrdine(String o, String p) {
            return stock.stream().filter(s -> s.riferimento().ordine().equals(o)).toList();
        }
        @Override public BigDecimal stockLibero(String m, String s) { return BigDecimal.ZERO; }
        @Override public void spostaDataSchedulazione(RiferimentoSchedulazione r, LocalDate d) { }
        @Override public String creaConsegna(List<RigaConsegna> righe) { return "80000001"; }
        @Override public void registraUscitaMerci(String c) { }
        @Override public StatoConsegna statoConsegna(String c) { return StatoConsegna.USCITA_MERCI_DA_REGISTRARE; }
    }

    static final RegoleCompatibilita NESSUNA = new RegoleCompatibilita() {
        @Override public List<String> verificaRigaNelBpm(Bpm b, ConnettoreSap.SchedulazioneAperta s) { return List.of(); }
        @Override public List<String> verificaBpmNelViaggio(Viaggio v, Bpm b) { return List.of(); }
    };

    private final Repo repo = new Repo();
    private final Sap sap = new Sap();
    private final PreparazioneCaricoService prep = new PreparazioneCaricoService(repo, sap,
            (soc, cli, mat) -> new EsitoImballo.Risolto(new Imballo("SAC25", new BigDecimal("25"), 40, "EPAL",
                    new BigDecimal("0.15"), new BigDecimal("22")), EsitoImballo.Origine.GENERALE),
            NESSUNA, new CalcoloStima());
    private final GestioneViaggiService gestione = new GestioneViaggiService(repo, prep);

    private Viaggio viaggio(String ordine, String kg) {
        Viaggio v = prep.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 10), "1000076", "1000076");
        v.impostaVettori("22", null);
        prep.aggiungiSchedulazione(v, v.bpm().get(0), new ConnettoreSap.SchedulazioneAperta(
                new RiferimentoSchedulazione(ordine, "10", "1"), "1000076", "1000076", "A62915", "1120 FT 662",
                new BigDecimal(kg), new BigDecimal(kg), "KG", LocalDate.of(2026, 12, 10), "OR", "PL01", "SP01",
                null, "ZI004", "06", null, null, null));
        repo.salva(v);
        return v;
    }

    @Test
    void laListaSegnalaRigheScoperteEMezzoMancante() {
        viaggio("637", "200");
        ViaggiModello m = new ViaggiModello(gestione, "LAMP");
        m.carica();

        assertEquals(1, m.righe().size());
        ViaggiModello.Sintesi s = m.righe().get(0);
        assertEquals(0, s.righeCoperte());
        assertTrue(s.avvisi().contains("1 righe non coperte"));
        assertTrue(s.avvisi().contains("mezzo non indicato"));
        assertTrue(s.saturazionePerc().isEmpty());
    }

    @Test
    void ilDettaglioRileggeLoStockEMostraLaCoperturaDelBpm() {
        Viaggio v = viaggio("637", "200");
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("637", "10", "0"), "A62915",
                "TEST004", new BigDecimal("300"), "KG"));
        ViaggioModello m = new ViaggioModello(gestione, "LAMP", v.id().get());
        m.carica(true);

        Bpm b = m.viaggio().bpm().get(0);
        assertEquals("Completo", m.coperturaBpm(b));
        RigaBpm r = b.righe().get(0);
        assertEquals("TEST004", r.partite().get(0).partita());
        assertEquals(2, m.voci().size(), "una voce per il BPM, una per la riga");
    }

    @Test
    void laTestataAccettaINumeriScrittiAllItaliana() {
        Viaggio v = viaggio("637", "200");
        ViaggioModello m = new ViaggioModello(gestione, "LAMP", v.id().get());
        m.carica(false);
        m.setMezzo("BILICO");
        m.setPortataKg("28.000");
        m.setPostiPallet("33");
        m.setVgmKg("14.500,5");
        m.setSigilli("S1; S2 ,");
        m.salvaTestata();

        assertEquals(0, new BigDecimal("28000").compareTo(m.viaggio().mezzo().orElseThrow().portataKg()));
        assertEquals(0, new BigDecimal("14500.5").compareTo(m.viaggio().datiCamion().pesoVgmKg()));
        assertEquals(List.of("S1", "S2"), m.viaggio().datiCamion().sigilli());
        assertEquals("28000", m.getPortataKg());

        m.setPortataKg("ventotto");
        assertThrows(TransizioneNonAmmessa.class, m::salvaTestata);
        m.setPortataKg("");
        assertThrows(TransizioneNonAmmessa.class, m::salvaTestata, "mezzo senza portata");
    }

    @Test
    void lAnnullamentoChiedeConfermaAlPrimoClic() {
        Viaggio v = viaggio("637", "200");
        ViaggioModello m = new ViaggioModello(gestione, "LAMP", v.id().get());
        m.carica(false);

        assertFalse(m.annulla());
        assertTrue(m.isConfermaAnnullamento());
        assertTrue(repo.trova("LAMP", v.id().get()).isPresent());

        assertTrue(m.annulla());
        assertTrue(repo.trova("LAMP", v.id().get()).isEmpty());
    }

    // ------------------------------------------------------------------ carico manuale (9/12)

    /** Viaggio con riga coperta, portato a DISPONIBILE. */
    private Viaggio disponibile() {
        Viaggio v = viaggio("645", "200");
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("645", "10", "0"), "A62915",
                "P300", new BigDecimal("300"), "KG"));
        gestione.aggiornaDaStock(v);
        long idBpm = v.bpm().get(0).id().orElseThrow();
        gestione.avviaPreparazione("LAMP", v.id().get(), idBpm);
        gestione.prelievoEffettuato("LAMP", v.id().get(), idBpm);
        gestione.rendiDisponibile("LAMP", v.id().get());
        return v;
    }

    @Test
    void ilCaricoManualeChiedeConfermaPoiConfermaTuttoChiudeESpedisceInDueClic() {
        Viaggio v = disponibile();
        OperazioniCaricoService op = new OperazioniCaricoService(repo, sap);
        ViaggioModello vm = new ViaggioModello(gestione, "LAMP", v.id().get());
        vm.carica(false);
        assertTrue(vm.isCaricoManualePossibile());

        assertFalse(vm.avviaCaricoManuale(op, "beppe"), "il primo clic chiede conferma");
        assertTrue(vm.isConfermaCaricoManuale());
        assertTrue(vm.avviaCaricoManuale(op, "beppe"));
        assertTrue(vm.isInCaricoManuale());

        CaricoManualeModello m = new CaricoManualeModello(op, () -> "beppe", "LAMP", v.id().get());
        m.carica();
        assertEquals(1, m.righe().size());
        CaricoManualeModello.Riga r = m.righe().get(0);
        assertEquals("P300", r.getPartita());
        assertEquals("200", r.getQuantita());
        assertFalse(r.getPesoKg().isEmpty(), "peso proposto dalla stima");

        r.setPesoKg("1.234,5");
        m.conferma(r);
        assertTrue(m.isTutteConfermate());
        assertEquals(0, new BigDecimal("1234.5").compareTo(m.pesoConfermatoKg()));

        m.chiudiCamion();
        assertTrue(m.isChiuso());
        assertFalse(m.spedisci(), "il primo clic chiede conferma");
        assertTrue(m.spedisci());
        assertEquals(List.of("80000001"), m.consegne());
        assertEquals(StatoCarico.SPEDITO, m.viaggio().stato());
    }

    @Test
    void ilViaggioChiusoDaFcsSiSpedisceDallaPaginaDelViaggioInDueClic() {
        Viaggio v = disponibile();
        OperazioniCaricoService op = new OperazioniCaricoService(repo, sap);
        long id = v.id().get();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        op.iniziaCarico("LAMP", id);
        op.registraCollo("LAMP", id, new it.eone.carico.core.modello.Collo("E2801", idBpm, v.bpm().get(0).righe().get(0).riga(), "P300",
                new BigDecimal("200"), new BigDecimal("213"), java.time.Instant.now()));
        ViaggioModello vm = new ViaggioModello(gestione, "LAMP", id);
        vm.carica(false);
        assertFalse(vm.isSpedibile(), "in carico: non ancora");

        op.chiudiCamion("LAMP", id);
        vm.carica(false);
        assertTrue(vm.isRiapribile());
        vm.riapriCamion(op, "beppe");
        assertEquals(StatoCarico.IN_CARICO, vm.viaggio().stato(), "riaperto: FCS puo' correggere");
        op.chiudiCamion("LAMP", id);
        vm.carica(false);
        assertTrue(vm.isSpedibile());
        assertEquals(null, vm.spedisci(op, "beppe"));
        assertTrue(vm.isConfermaSpedizione(), "il primo clic chiede conferma");
        var esito = vm.spedisci(op, "beppe");
        assertEquals(List.of("80000001"), esito.consegne());
        vm.carica(false);
        assertEquals(StatoCarico.SPEDITO, vm.viaggio().stato());
        assertFalse(vm.isSpedibile());
        assertFalse(vm.isRiapribile());
    }

    @Test
    void oraEAmpiezzaDellaFinestraSiScrivonoComeVieneComodo() {
        assertEquals(java.time.LocalTime.of(8, 0), ViaggioModello.ora("8"));
        assertEquals(java.time.LocalTime.of(8, 30), ViaggioModello.ora("8:30"));
        assertEquals(java.time.LocalTime.of(8, 30), ViaggioModello.ora("8.30"));
        assertEquals(java.time.LocalTime.of(13, 15), ViaggioModello.ora("1315"));
        assertEquals(null, ViaggioModello.ora(" "));
        assertThrows(IllegalArgumentException.class, () -> ViaggioModello.ora("mattina"));
        assertEquals(Integer.valueOf(2), ViaggioModello.ore("2"));
        assertEquals(null, ViaggioModello.ore(""));
        assertThrows(IllegalArgumentException.class, () -> ViaggioModello.ore("0"));
    }

    @Test
    void unaQuantitaScrittaMaleNonArrivaAlNucleo() {
        Viaggio v = disponibile();
        OperazioniCaricoService op = new OperazioniCaricoService(repo, sap);
        op.avviaCaricoManuale("LAMP", v.id().get(), "beppe");
        CaricoManualeModello m = new CaricoManualeModello(op, () -> "beppe", "LAMP", v.id().get());
        m.carica();
        CaricoManualeModello.Riga r = m.righe().get(0);
        r.setQuantita("duecento");
        assertThrows(TransizioneNonAmmessa.class, () -> m.conferma(r));
        assertTrue(m.viaggio().colli().isEmpty());
    }

    // ------------------------------------------------------------------ 18/12

    @Test
    void leModificheAlTrasportoNonSalvateSiVedonoESopravvivonoAllaRilettura() {
        Viaggio v = viaggio("637", "200");
        ViaggioModello m = new ViaggioModello(gestione, "LAMP", v.id().get());
        m.carica(false);
        assertFalse(m.isTestataModificata());

        m.setTarga(null);   // vuoto e null sono la stessa cosa
        m.setNoteTrasporto("  ");
        assertFalse(m.isTestataModificata());

        m.setTarga("AB123CD");
        assertTrue(m.isTestataModificata());

        // un'azione su una tappa rilegge il Viaggio: la targa scritta resta
        m.carica(false);
        assertEquals("AB123CD", m.getTarga());
        assertTrue(m.isTestataModificata());

        m.salvaTestata();
        assertFalse(m.isTestataModificata());
        assertEquals("AB123CD", repo.trova("LAMP", v.id().get()).orElseThrow().datiCamion().targa());

        m.setTarga("ZZ999ZZ");
        m.annullaModificheTestata();
        assertFalse(m.isTestataModificata());
        assertEquals("AB123CD", m.getTarga());
    }

    @Test
    void unaTappaConCondizioniDiSpedizioneDiverseSiSegnalaNelViaggio() {
        Viaggio v = viaggio("687", "200");
        prep.aggiungiSchedulazione(v, v.bpm().get(0), new ConnettoreSap.SchedulazioneAperta(
                new RiferimentoSchedulazione("688", "10", "1"), "1000076", "1000076", "A62915", "1120 FT 662",
                new BigDecimal("100"), new BigDecimal("100"), "KG", LocalDate.of(2026, 12, 10), "OR", "PL01", "SP01",
                null, "ZI004", "06", null, null, null));
        repo.salva(v);
        sap.condizioni.put("687", "01");
        sap.condizioni.put("688", "02");

        ViaggioModello m = new ViaggioModello(gestione, "LAMP", v.id().get());
        m.carica(false);
        String avviso = m.avvisoCondizioni();
        assertTrue(avviso.contains("Tappa 1") && avviso.contains("condizione 01: ordini 687")
                && avviso.contains("condizione 02: ordini 688"), avviso);

        sap.condizioni.put("688", "01");
        m.carica(false);
        assertEquals("", m.avvisoCondizioni());
    }
}
