package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.regole.EsitoCopertura;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CruscottoServiceTest {

    private static final String SOC = "LAMP";
    private static final FiltroSchedulazioni TUTTO = new FiltroSchedulazioni(SOC, null, null, null, null, null, null, null, null);

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapFinto sap = new SapFinto();
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final CruscottoService cruscotto = new CruscottoService(repo, sap, preparazione,
            PreparazioneCaricoServiceTest.UN_DESTINATARIO);

    private static SchedulazioneAperta sched(String ordine, String sched, String dest, String data, String qta) {
        return new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", sched), "1000076", dest, "A62915",
                "1120 FT 662", new BigDecimal(qta), new BigDecimal(qta), "KG", LocalDate.parse(data), "ZOC",
                "PL01", "SP01", "ZE3", "Z1", "06", "PO-" + ordine, null, null);
    }

    private void stockE(String ordine, String partita, String qta) {
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione(ordine, "10", "0"), "A62915", partita,
                new BigDecimal(qta), "KG"));
    }

    @Test
    void rigaNonInKgSenzaPesoInventato() {
        // stesso materiale con imballo noto, ma ordinato a pezzi: 500 PZ non sono 500 kg
        sap.aperte.add(new SchedulazioneAperta(new RiferimentoSchedulazione("700", "10", "1"), "1000076", "1000076",
                "A62915", "1120 FT 662", new BigDecimal("500"), new BigDecimal("500"), "PZ", LocalDate.parse("2026-12-10"),
                "ZOC", "PL01", "SP01", "ZE3", "Z1", "06", "PO-700", null, null));

        RigaCruscotto r = cruscotto.righe(TUTTO).get(0);

        var m = org.junit.jupiter.api.Assertions.assertInstanceOf(it.eone.carico.core.modello.EsitoImballo.Mancante.class, r.imballo());
        assertTrue(m.motivo().startsWith("quantita' in PZ"), m.motivo());
        assertTrue(r.pesoLordoStimatoKg().isEmpty());

        preparazione.usaUnitaPeso(List.of("kg", "PZ"));   // configurato: PZ accettato come kg (solo per la prova)
        org.junit.jupiter.api.Assertions.assertInstanceOf(it.eone.carico.core.modello.EsitoImballo.Risolto.class, cruscotto.righe(TUTTO).get(0).imballo());
    }

    @Test
    void copreLeSchedulazioniConLoStockEEMostraLoStockLibero() {
        sap.aperte.add(sched("645", "2", "1000076", "2026-12-15", "500"));
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        stockE("645", "TEST001", "1100");
        stockE("645", "TEST002", "600");
        sap.libero.put("A62915", new BigDecimal("2500"));

        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);

        assertEquals(2, righe.size());
        assertEquals("1", righe.get(0).schedulazione().riferimento().schedulazione());
        assertEquals("TEST001", righe.get(0).copertura().proposta().orElseThrow().partita());
        assertEquals("TEST002", righe.get(1).copertura().proposta().orElseThrow().partita());
        assertEquals(new BigDecimal("2500"), righe.get(0).stockLibero());
        assertEquals("PO-645", righe.get(0).schedulazione().ordineCliente());
        // A62915 ha un imballo di prova (sacchi da 25 kg, 40 per pallet): 1000 kg = 40 sacchi su 1 pallet
        assertEquals(Integer.valueOf(1), righe.get(0).pallet().orElseThrow());
        assertTrue(righe.get(0).pesoLordoStimatoKg().orElseThrow().compareTo(new BigDecimal("1000")) > 0);
    }

    @Test
    void senzaImballoDefinitoLaStimaEVuotaMaLaRigaCompare() {
        SchedulazioneAperta s = new SchedulazioneAperta(new RiferimentoSchedulazione("800", "10", "1"), "1000076", "1000076",
                "A99999", "", new BigDecimal("100"), new BigDecimal("100"), "KG", LocalDate.parse("2026-12-10"), "ZOC",
                "PL01", "SP01", null, null, "06", null, null, null);
        sap.aperte.add(s);

        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);

        assertEquals(1, righe.size());
        assertTrue(righe.get(0).stima().isEmpty());
    }

    @Test
    void anchelERigheScoperteCompaiono() {
        sap.aperte.add(sched("700", "1", "1000076", "2026-12-10", "800"));

        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);

        assertEquals(1, righe.size());
        assertEquals(EsitoCopertura.SCOPERTA, righe.get(0).esito());
    }

    /**
     * Dal 23/12 l'unita' e' la posizione: se una schedulazione della posizione e' gia' in un Viaggio, tutta la
     * posizione e' "in coda" (prima la schedulazione 2 restava componibile, con lo stock al netto del BPM).
     */
    @Test
    void unaPosizioneGiaInUnViaggioStaInCodaConTutteLeSueRighe() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        sap.aperte.add(sched("645", "2", "1000076", "2026-12-15", "500"));
        stockE("645", "TEST001", "1100");
        stockE("645", "TEST002", "600");
        Viaggio v = preparazione.nuovoViaggio(SOC, LocalDate.parse("2026-12-10"), "1000076", "1000076");
        RigaBpm r = preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("645", "1", "1000076", "2026-12-10", "1000"));
        r.partite().add(new PartitaBpm("TEST002", new BigDecimal("400"), true));
        repo.salva(v);

        List<RigaCruscotto> tutte = cruscotto.righe(TUTTO);

        assertEquals(2, tutte.size());
        assertTrue(tutte.stream().allMatch(RigaCruscotto::isInCoda), "la posizione 645/10 e' nel Viaggio");
        RigaCruscotto coda = tutte.get(0);
        assertEquals(v.id().orElseThrow().longValue(), coda.inCoda().idViaggio());
        assertEquals(List.of("TEST002"), coda.inCoda().partite());
    }

    @Test
    void componeUnViaggioConUnBpmPerDestinatarioELePartiteProposte() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        sap.aperte.add(sched("700", "1", "1000099", "2026-12-10", "800"));
        stockE("645", "TEST001", "1100");

        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);
        Viaggio v = cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), righe);

        assertEquals(2, v.bpm().size());
        Bpm coperto = v.bpm().get(0);
        Bpm scoperto = v.bpm().get(1);
        assertEquals("1000076", coperto.destinatario());
        assertEquals("TEST001", coperto.righe().get(0).partite().get(0).partita());
        assertEquals(StatoPreparazione.COMPLETO, coperto.statoPreparazione());
        assertTrue(scoperto.righe().get(0).partite().isEmpty());
        assertEquals(StatoPreparazione.INCOMPLETO, scoperto.statoPreparazione());
        assertTrue(cruscotto.righe(TUTTO).stream().allMatch(RigaCruscotto::isInCoda),
                "le righe composte restano visibili, in coda, finche' il Viaggio e' solo creato");
    }

    @Test
    void leRigheDiUnViaggioGiaAvviatoNonSiVedonoPiu() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        Viaggio v = cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), cruscotto.righe(TUTTO));
        v.ripristinaStato(it.eone.carico.core.modello.StatoCarico.DISPONIBILE);
        repo.salva(v);

        assertTrue(cruscotto.righe(TUTTO).isEmpty(), "in coda solo i Viaggi nello stato iniziale");
    }

    @Test
    void leRigheInCodaNonSiComponganoDiNuovo() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), cruscotto.righe(TUTTO));
        List<RigaCruscotto> inCoda = cruscotto.righe(TUTTO);

        assertThrows(TransizioneNonAmmessa.class, () -> cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), inCoda));
        assertEquals(1, repo.dati.size());
    }

    /** Viaggio salvato prima del 23/12 (riga 645/10/1), SAP ora restituisce la posizione 645/10: resta in coda. */
    @Test
    void unaPosizioneGiaInUnViaggioDiPrimaNonSiRicompone() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), cruscotto.righe(TUTTO));
        sap.aperte.clear();
        sap.aperte.add(sched("645", RiferimentoSchedulazione.POSIZIONE, "1000076", "2026-12-10", "1000"));

        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);

        assertEquals(1, righe.size());
        assertTrue(righe.get(0).isInCoda(), "riconosciuta per posizione, non per schedulazione");
        var e = assertThrows(TransizioneNonAmmessa.class,
                () -> cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), righe));
        assertTrue(e.getMessage().contains("645/10"), e.getMessage());
        assertEquals(1, repo.dati.size());
    }

    @Test
    void unaConsegnaApertaFuoriFlussoSiEvidenziaEBloccaLaComposizione() {
        sap.aperte.add(sched("645", RiferimentoSchedulazione.POSIZIONE, "1000076", "2026-12-10", "1000"));
        sap.aperte.add(sched("646", RiferimentoSchedulazione.POSIZIONE, "1000076", "2026-12-10", "500"));
        sap.consegne.add(new ConnettoreSap.ConsegnaDiPosizione("80000412", "645", "10", LocalDate.parse("2026-12-20"), false));
        sap.consegne.add(new ConnettoreSap.ConsegnaDiPosizione("80000300", "646", "10", LocalDate.parse("2026-12-01"), true));

        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);

        RigaCruscotto r645 = righe.stream().filter(r -> r.schedulazione().riferimento().ordine().equals("645")).findFirst().orElseThrow();
        RigaCruscotto r646 = righe.stream().filter(r -> r.schedulazione().riferimento().ordine().equals("646")).findFirst().orElseThrow();
        assertEquals(List.of("80000412"), r645.fuoriFlusso());
        assertFalse(r645.isSelezionabile());
        assertFalse(r646.isFuoriFlusso(), "consegna chiusa: storia, gia' tolta dall'aperto");
        var e = assertThrows(TransizioneNonAmmessa.class,
                () -> cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), List.of(r645, r646)));
        assertTrue(e.getMessage().contains("645/10 (80000412)"), e.getMessage());
        assertTrue(repo.dati.isEmpty());
        cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), List.of(r646));
    }

    @Test
    void laConsegnaDiUnViaggioDelModuloNonEFuoriFlusso() {
        sap.aperte.add(sched("645", RiferimentoSchedulazione.POSIZIONE, "1000076", "2026-12-10", "1000"));
        sap.consegne.add(new ConnettoreSap.ConsegnaDiPosizione("80000777", "645", "10", LocalDate.parse("2026-12-20"), false));
        // la consegna e' di un BPM del modulo (un Viaggio su un altro ordine, per tenere 645 nel cruscotto)
        Viaggio v = preparazione.nuovoViaggio(SOC, LocalDate.parse("2026-12-10"), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("999", RiferimentoSchedulazione.POSIZIONE, "1000076", "2026-12-10", "10"));
        v.bpm().get(0).ripristinaConsegna("80000777", true);
        repo.salva(v);

        assertFalse(cruscotto.righe(TUTTO).get(0).isFuoriFlusso());
    }

    @Test
    void iTotaliDelGruppoEscludonoLeRigheInCoda() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        sap.aperte.add(sched("646", "1", "1000076", "2026-12-10", "300"));
        cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), cruscotto.righe(TUTTO).stream()
                .filter(x -> x.schedulazione().riferimento().ordine().equals("645")).toList());

        Aggregazioni.Gruppo g = Aggregazioni.perDestinatario(cruscotto.righe(TUTTO)).get(0);

        assertEquals(2, g.righe().size());
        assertEquals(new BigDecimal("300"), g.quantitaTotale());
        assertEquals(new BigDecimal("1000"), g.quantitaInCoda());
        assertEquals(1, g.inCoda().size());
    }

    @Test
    void unaRigaGiaCompostaDaUnAltroOperatoreBloccaLaComposizione() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        List<RigaCruscotto> righe = cruscotto.righe(TUTTO);
        cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), righe);

        assertThrows(TransizioneNonAmmessa.class,
                () -> cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-10"), righe));
        assertEquals(1, repo.dati.size());
    }

    @Test
    void seUnaRegolaRifiutaUnaRigaNonNasceNessunViaggio() {
        // la regola di prova vuole un solo destinatario per BPM: forziamo una riga con destinatario diverso nello stesso BPM
        CruscottoService rigido = new CruscottoService(repo, sap, preparazione, new it.eone.carico.core.porte.RegoleCompatibilita() {
            @Override
            public List<String> verificaRigaNelBpm(Bpm bpm, SchedulazioneAperta s) {
                return "700".equals(s.riferimento().ordine()) ? List.of("ordine bloccato") : List.of();
            }

            @Override
            public List<String> verificaBpmNelViaggio(Viaggio viaggio, Bpm bpm) {
                return List.of();
            }
        });
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));
        sap.aperte.add(sched("700", "1", "1000099", "2026-12-10", "800"));

        assertThrows(TransizioneNonAmmessa.class,
                () -> rigido.componiViaggio(SOC, LocalDate.parse("2026-12-10"), rigido.righe(TUTTO)));
        assertTrue(repo.dati.isEmpty());
    }

    // ------------------------------------------------------------------ estrazione (10/12)

    private static ConnettoreSap.FiltroSchedulazioni daIl(String data) {
        return new ConnettoreSap.FiltroSchedulazioni("LAMP", null, null, LocalDate.parse(data), null, null, null, null, null);
    }

    @Test
    void leSchedulazioniInRitardoFuoriFinestraSiContanoESiSegnalano() {
        sap.aperte.add(sched("640", "1", "1000076", "2026-11-01", "100"));
        sap.aperte.add(sched("641", "1", "1000076", "2026-11-20", "100"));
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "100"));

        CruscottoService.Estrazione e = cruscotto.estrai(daIl("2026-12-01"));

        assertEquals(1, e.righe().size());
        assertEquals(2, e.arretrate());
        assertEquals(LocalDate.parse("2026-11-01"), e.piuVecchia());
    }

    @Test
    void lEstrazioneRaccontaLAvanzamentoFinoAlCento() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "100"));
        sap.aperte.add(sched("646", "1", "1000076", "2026-12-11", "100"));
        List<Integer> percentuali = new java.util.ArrayList<>();

        cruscotto.estrai(daIl("2026-12-01"), (testo, percento) -> percentuali.add(percento));

        assertTrue(percentuali.size() >= 4, percentuali.toString());
        assertEquals(100, percentuali.get(percentuali.size() - 1).intValue());
        for (int i = 1; i < percentuali.size(); i++) {
            assertTrue(percentuali.get(i) >= percentuali.get(i - 1), "mai all'indietro: " + percentuali);
        }
    }

    @Test
    void lImballoArrivaNelCruscottoConLaSuaOrigine() {
        sap.aperte.add(sched("645", "1", "1000076", "2026-12-10", "1000"));

        RigaCruscotto r = cruscotto.righe(daIl("2026-12-01")).get(0);

        assertEquals("SACCO25", r.imballoRisolto().orElseThrow().imballo().codice());
        assertEquals(it.eone.carico.core.modello.EsitoImballo.Origine.GENERALE, r.imballoRisolto().get().origine());
    }

    @Test
    void unOrdineBloccatoInSapNonEntraInUnViaggio() {
        SchedulazioneAperta b = sched("645", "1", "1000076", "2026-12-10", "1000");
        sap.aperte.add(new SchedulazioneAperta(b.riferimento(), b.committente(), b.destinatario(), b.materiale(),
                b.descrizione(), b.quantitaOrdinata(), b.quantitaConfermata(), b.unitaMisura(), b.dataConsegna(),
                b.tipoOrdine(), b.stabilimento(), b.puntoSpedizione(), b.itinerario(), b.zona(),
                b.condizioneSpedizione(), b.ordineCliente(), b.pesoLordoSapKg(), "credito non approvato"));
        List<RigaCruscotto> righe = cruscotto.righe(daIl("2026-12-01"));
        assertTrue(righe.get(0).isBloccata());
        assertFalse(righe.get(0).isSelezionabile(), "29/12: l'ordine bloccato non si seleziona nel cruscotto");

        TransizioneNonAmmessa ex = assertThrows(TransizioneNonAmmessa.class,
                () -> cruscotto.componiViaggio("LAMP", LocalDate.parse("2026-12-10"), righe));
        assertTrue(ex.getMessage().contains("credito non approvato"), ex.getMessage());
    }
}
