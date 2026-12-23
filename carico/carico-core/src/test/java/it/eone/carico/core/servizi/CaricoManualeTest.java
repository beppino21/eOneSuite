package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.Conduzione;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.Registro;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.RigaConsegna;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.OperazioniCaricoService.RigaManuale;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Continuita' operativa: l'ufficio prende in mano il carico quando FCS non e' disponibile. */
class CaricoManualeTest {

    /** SAP che conta le chiamate e puo' rifiutare l'uscita merci una volta. */
    static class SapContato extends SapFinto {
        final List<List<RigaConsegna>> consegneCreate = new ArrayList<>();
        final List<String> usciteMerci = new ArrayList<>();
        final java.util.Map<String, StatoConsegna> stati = new java.util.HashMap<>();
        boolean rifiutaProssimaUscita;
        final java.util.Map<String, String> blocchi = new java.util.HashMap<>();
        /** Ordine la cui consegna SAP rifiuta (credito bloccato), finche' non si toglie. */
        String ordineBloccato;
        /** Il rifiuto lascia anche il blocco leggibile sull'ordine (come quando scatta alla scrittura del vettore). */
        boolean bloccoLeggibile;

        final java.util.Map<String, String> condizioni = new java.util.HashMap<>();
        /** Aperto per posizione in SAP (23/12); null = il connettore non lo sa leggere. */
        java.util.Map<RiferimentoSchedulazione, BigDecimal> aperte;
        final java.util.Map<String, BigDecimal> inConsegna = new java.util.HashMap<>();
        final java.util.Map<RiferimentoSchedulazione, SchedulazioneAperta> posizioni = new java.util.HashMap<>();

        @Override
        public java.util.Optional<SchedulazioneAperta> posizione(RiferimentoSchedulazione p) {
            return java.util.Optional.ofNullable(posizioni.get(p));
        }

        @Override
        public java.util.Map<RiferimentoSchedulazione, BigDecimal> quantitaAncoraAperte(
                java.util.Collection<RiferimentoSchedulazione> schedulazioni) {
            if (aperte == null) return null;
            java.util.Map<RiferimentoSchedulazione, BigDecimal> out = new java.util.HashMap<>();
            schedulazioni.forEach(r -> { if (aperte.containsKey(r)) out.put(r, aperte.get(r)); });
            return out;
        }

        @Override
        public java.util.Map<String, BigDecimal> quantitaInConsegna(String consegna) {
            return inConsegna;
        }

        @Override
        public java.util.Map<String, String> condizioniSpedizione(java.util.Collection<String> ordini) {
            return condizioni;
        }

        @Override
        public java.util.Map<String, String> blocchiOrdini(java.util.Collection<String> ordini) {
            java.util.Map<String, String> out = new java.util.HashMap<>(blocchi);
            out.keySet().retainAll(ordini);
            return out;
        }

        @Override
        public StatoConsegna statoConsegna(String consegna) {
            return stati.getOrDefault(consegna, StatoConsegna.USCITA_MERCI_DA_REGISTRARE);
        }

        @Override
        public String creaConsegna(List<RigaConsegna> righe) {
            if (ordineBloccato != null && righe.stream().anyMatch(r -> r.riferimento().ordine().equals(ordineBloccato))) {
                if (bloccoLeggibile) blocchi.put(ordineBloccato, "credito non approvato");
                throw new IllegalStateException("Consegna REJECTED: V1/154 ordine " + ordineBloccato + " bloccato per credito");
            }
            consegneCreate.add(righe);
            return "8000030" + consegneCreate.size();
        }

        @Override
        public void registraUscitaMerci(String consegna) {
            if (rifiutaProssimaUscita) {
                rifiutaProssimaUscita = false;
                throw new IllegalStateException("Uscita merci consegna " + consegna + " REJECTED: periodo chiuso");
            }
            usciteMerci.add(consegna);
        }
    }

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapContato sap = new SapContato();
    private final List<String> registro = new ArrayList<>();
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final GestioneViaggiService gestione = new GestioneViaggiService(repo, preparazione);
    private final OperazioniCaricoService operazioni = new OperazioniCaricoService(repo, sap,
            (soc, idV, idBpm, op, dettaglio, utente, origine) -> registro.add(op + "|" + utente + "|" + origine
                    + "|" + dettaglio));

    private static SchedulazioneAperta sched(String ordine, String sched, String kg) {
        return new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", sched), "1000076", "1000076",
                "A62915", "1120 FT 662", new BigDecimal(kg), new BigDecimal(kg), "KG", LocalDate.of(2026, 12, 10),
                "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null);
    }

    /** Viaggio disponibile per il carico: una riga da 200 kg coperta dalla partita P300. */
    private Viaggio disponibile() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 10), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("645", "1", "200"));
        v.impostaVettori("22", null);   // senza vettore niente consegne (14/12)
        repo.salva(v);
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("645", "10", "0"), "A62915",
                "P300", new BigDecimal("300"), "KG"));
        gestione.aggiornaDaStock(v);
        long idBpm = v.bpm().get(0).id().orElseThrow();
        gestione.avviaPreparazione("LAMP", v.id().orElseThrow(), idBpm);
        gestione.prelievoEffettuato("LAMP", v.id().orElseThrow(), idBpm);
        gestione.rendiDisponibile("LAMP", v.id().orElseThrow());
        return v;
    }

    @Test
    void conPresaInManoLeApiDiFcsNonScrivonoPiu() {
        Viaggio v = disponibile();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();

        operazioni.avviaCaricoManuale("LAMP", id, "beppe");

        assertEquals(StatoCarico.IN_CARICO, v.stato());
        assertEquals(Conduzione.MANUALE, v.conduzione());
        assertTrue(operazioni.viaggiCaricabili("LAMP").isEmpty(), "FCS non lo vede piu' tra i caricabili");
        Collo daFcs = new Collo("RFID1", idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("215"), Instant.now());
        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.registraCollo("LAMP", id, daFcs));
        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.chiudiCamion("LAMP", id));
        assertThrows(TransizioneNonAmmessa.class,
                () -> operazioni.spedisci("LAMP", id, OperazioniCaricoService.UTENTE_FCS, Registro.Origine.WMS));
        assertTrue(registro.get(registro.size() - 1).startsWith("CARICO_MANUALE_AVVIATO|beppe|UI"));
    }

    @Test
    void lePropostePartonoDallaPartitaEDallaStimaELaConfermaDiventaUnColloDichiarato() {
        Viaggio v = disponibile();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.avviaCaricoManuale("LAMP", id, "beppe");

        List<RigaManuale> proposte = OperazioniCaricoService.righeManuali(v);
        assertEquals(1, proposte.size());
        RigaManuale p = proposte.get(0);
        assertEquals("P300", p.partita());
        assertEquals(0, new BigDecimal("200").compareTo(p.quantita()));
        BigDecimal stimato = v.bpm().get(0).righe().get(0).stima().orElseThrow().pesoLordoKg().orElseThrow();
        assertEquals(0, stimato.compareTo(p.pesoLordoKg()), "peso proposto = lordo stimato della riga");
        assertFalse(p.confermata());

        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("212.4"), "beppe");
        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("213"), "beppe");

        assertEquals(1, v.colli().size(), "la seconda conferma corregge la prima");
        assertTrue(v.colli().get(0).pesoDichiarato());
        RigaManuale confermata = OperazioniCaricoService.righeManuali(v).get(0);
        assertTrue(confermata.confermata() && confermata.pesoDichiarato());
        assertEquals(0, new BigDecimal("213").compareTo(confermata.pesoLordoKg()));
        assertTrue(registro.stream().anyMatch(r -> r.startsWith("RIGA_MANUALE_CORRETTA|beppe|UI|")
                && r.contains("peso lordo dichiarato 213 kg")), registro.toString());

        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300",
                new BigDecimal("200"), BigDecimal.ZERO, "beppe"), "senza peso niente conferma: va sulla consegna");
    }

    /** Viaggio caricato a mano e chiuso, pronto per la spedizione. */
    private Viaggio chiusoAMano() {
        Viaggio v = disponibile();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.avviaCaricoManuale("LAMP", id, "beppe");
        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("213"), "beppe");
        operazioni.chiudiCamionManuale("LAMP", id, "beppe");
        return v;
    }

    @Test
    void laSpedizioneCreaLeConsegneELUscitaMerciLaRegistraIlBackoffice() {
        Viaggio v = chiusoAMano();
        long id = v.id().orElseThrow();

        var esito = operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI);

        assertEquals(List.of("80000301"), esito.consegne());
        assertTrue(esito.avvisi().isEmpty());
        assertTrue(sap.usciteMerci.isEmpty(), "nessuna uscita merci dall'app");
        assertEquals(StatoCarico.SPEDITO, v.stato());
        assertTrue(GestioneViaggiService.uscitaMerciDaRegistrare(v));
        assertEquals(List.of(v), repo.conUscitaMerciDaRegistrare("LAMP"), "lista di lavoro del backoffice");
        assertEquals("P300", sap.consegneCreate.get(0).get(0).partite().get(0).partita());
        assertEquals(0, new BigDecimal("213").compareTo(sap.consegneCreate.get(0).get(0).partite().get(0).pesoLordoKg()));

        sap.stati.put("80000301", ConnettoreSap.StatoConsegna.USCITA_MERCI_REGISTRATA);
        operazioni.allineaConSap("LAMP", id, "backoffice");

        assertTrue(v.bpm().get(0).uscitaMerci());
        assertFalse(GestioneViaggiService.uscitaMerciDaRegistrare(v));
        assertTrue(repo.conUscitaMerciDaRegistrare("LAMP").isEmpty());
        assertTrue(registro.stream().anyMatch(r -> r.startsWith("USCITA_MERCI_IN_SAP|backoffice")), registro.toString());
    }

    @Test
    void consegnaCancellataInSapRiportaIlViaggioACamionChiusoESiRispedisce() {
        Viaggio v = chiusoAMano();
        long id = v.id().orElseThrow();
        operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI);

        sap.stati.put("80000301", ConnettoreSap.StatoConsegna.INESISTENTE);
        operazioni.allineaConSap("LAMP", id, "beppe");

        assertEquals(StatoCarico.CHIUSO, v.stato());
        assertTrue(v.bpm().get(0).consegna().isEmpty());
        operazioni.riapriCamionManuale("LAMP", id, "beppe");   // si puo' anche correggere
        operazioni.chiudiCamionManuale("LAMP", id, "beppe");

        assertEquals(List.of("80000302"), operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI).consegne());
    }

    @Test
    void conUscitaMerciAutomaticaUnErroreDiventaAvvisoELaSpedizioneResta() {
        Viaggio v = chiusoAMano();
        long id = v.id().orElseThrow();
        OperazioniCaricoService automatica = new OperazioniCaricoService(repo, sap, Registro.NESSUNO, true);
        sap.rifiutaProssimaUscita = true;

        var esito = automatica.spedisci("LAMP", id, "beppe", Registro.Origine.UI);

        assertEquals(List.of("80000301"), esito.consegne());
        assertEquals(1, esito.avvisi().size());
        assertTrue(esito.avvisi().get(0).contains("registrarla in SAP"), esito.avvisi().toString());
        assertEquals(StatoCarico.SPEDITO, v.stato());
        assertTrue(GestioneViaggiService.uscitaMerciDaRegistrare(v));
        assertEquals(1, sap.consegneCreate.size());
    }

    @Test
    void daFcsFermoAMetaSiProsegueAManoESiRestituisceSoloSenzaRigheManuali() {
        Viaggio v = disponibile();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.iniziaCarico("LAMP", id);
        operazioni.registraCollo("LAMP", id, new Collo("RFID1", idBpm, riga, "P300", new BigDecimal("100"),
                new BigDecimal("107"), Instant.now()));

        operazioni.avviaCaricoManuale("LAMP", id, "beppe");
        assertEquals(1, v.colli().size(), "il collo pesato da FCS resta");
        assertTrue(registro.stream().anyMatch(r -> r.contains("1 colli gia' comunicati da FCS")), registro.toString());

        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("100"), new BigDecimal("106"), "beppe");
        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.restituisciAFcs("LAMP", id, "beppe"));

        operazioni.annullaRigaManuale("LAMP", id, idBpm, riga, "P300", "beppe");
        operazioni.restituisciAFcs("LAMP", id, "beppe");
        assertEquals(Conduzione.FCS, v.conduzione());
        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.registraCollo("LAMP", id,
                new Collo("MAN-1-1", idBpm, riga, "P300", BigDecimal.ONE, BigDecimal.ONE, Instant.now())),
                "FCS non puo' usare gli id riservati al manuale");
    }

    @Test
    void nonSiConfermaPiuDelloStockEESiRiapreIlCamionPerCorreggere() {
        Viaggio v = disponibile();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.avviaCaricoManuale("LAMP", id, "beppe");

        TransizioneNonAmmessa e = assertThrows(TransizioneNonAmmessa.class, () -> operazioni.confermaRigaManuale(
                "LAMP", id, idBpm, riga, "P300", new BigDecimal("310"), new BigDecimal("330"), "beppe"));
        assertTrue(e.getMessage().contains("in stock E 300"), e.getMessage());

        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("300"), new BigDecimal("320"), "beppe");
        operazioni.chiudiCamionManuale("LAMP", id, "beppe");
        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.confermaRigaManuale(
                "LAMP", id, idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("213"), "beppe"));

        operazioni.riapriCamionManuale("LAMP", id, "beppe");
        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("213"), "beppe");
        assertEquals(StatoCarico.IN_CARICO, v.stato());
        assertEquals(0, new BigDecimal("200").compareTo(v.colli().get(0).quantita()));

        operazioni.chiudiCamionManuale("LAMP", id, "beppe");
        v.bpm().get(0).registraConsegna("80000399");
        assertThrows(TransizioneNonAmmessa.class, () -> operazioni.riapriCamionManuale("LAMP", id, "beppe"),
                "con una consegna gia' in SAP il camion non si riapre");
    }

    @Test
    void senzaVettoreLaConsegnaNonSiCrea() {
        Viaggio v = chiusoAMano();
        long id = v.id().orElseThrow();
        Viaggio letto = repo.trova("LAMP", id).orElseThrow();
        letto.impostaVettori(null, null);
        repo.salva(letto);
        var e = assertThrows(it.eone.carico.core.modello.TransizioneNonAmmessa.class,
                () -> operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI));
        assertTrue(e.getMessage().contains("vettore"), e.getMessage());
    }

    @Test
    void unOrdineBloccatoInSapNelFrattempoFermaIlPassaggioADisponibile() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 10), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("645", "1", "200"));
        repo.salva(v);
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("645", "10", "0"), "A62915",
                "P300", new BigDecimal("300"), "KG"));
        gestione.aggiornaDaStock(v);
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        gestione.avviaPreparazione("LAMP", id, idBpm);
        gestione.prelievoEffettuato("LAMP", id, idBpm);
        sap.blocchi.put("645", "credito non approvato");
        sap.blocchi.put("999", "blocco consegna 01");   // di un altro Viaggio: non conta

        var e = assertThrows(TransizioneNonAmmessa.class, () -> gestione.rendiDisponibile("LAMP", id));
        assertEquals("Ordini bloccati in SAP, da sbloccare prima di caricare: 645 (credito non approvato)", e.getMessage());
        assertTrue(repo.trova("LAMP", id).orElseThrow().stato() != StatoCarico.DISPONIBILE);

        sap.blocchi.clear();   // sbloccato in SAP
        gestione.rendiDisponibile("LAMP", id);
        assertEquals(StatoCarico.DISPONIBILE, repo.trova("LAMP", id).orElseThrow().stato());
    }

    /** Viaggio con due tappe (ordini 645 e 646), caricato a mano e chiuso: pronto per la spedizione. */
    private long viaggioDueTappeChiuso() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 10), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("645", "1", "200"));
        var secondo = preparazione.aggiungiBpm(v, "1000077", "1000077");
        preparazione.aggiungiSchedulazione(v, secondo, new SchedulazioneAperta(new RiferimentoSchedulazione("646", "10", "1"),
                "1000077", "1000077", "A62915", "1120 FT 662", new BigDecimal("100"), new BigDecimal("100"), "KG",
                LocalDate.of(2026, 12, 10), "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null));
        v.impostaVettori("22", null);
        repo.salva(v);
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("645", "10", "0"), "A62915",
                "P300", new BigDecimal("300"), "KG"));
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("646", "10", "0"), "A62915",
                "P400", new BigDecimal("100"), "KG"));
        gestione.aggiornaDaStock(v);
        long id = v.id().orElseThrow();
        for (var b : v.bpm()) {
            gestione.avviaPreparazione("LAMP", id, b.id().orElseThrow());
            gestione.prelievoEffettuato("LAMP", id, b.id().orElseThrow());
        }
        gestione.rendiDisponibile("LAMP", id);
        operazioni.avviaCaricoManuale("LAMP", id, "beppe");
        Viaggio letto = repo.trova("LAMP", id).orElseThrow();
        operazioni.confermaRigaManuale("LAMP", id, letto.bpm().get(0).id().orElseThrow(),
                letto.bpm().get(0).righe().get(0).riga(), "P300", new BigDecimal("200"), new BigDecimal("213"), "beppe");
        operazioni.confermaRigaManuale("LAMP", id, letto.bpm().get(1).id().orElseThrow(),
                letto.bpm().get(1).righe().get(0).riga(), "P400", new BigDecimal("100"), new BigDecimal("107"), "beppe");
        operazioni.chiudiCamionManuale("LAMP", id, "beppe");

        return id;
    }

    @Test
    void consegnaRifiutataPerUnaTappaSiRipremeSpedisciDopoLoSblocco() {
        long id = viaggioDueTappeChiuso();
        sap.ordineBloccato = "646";   // il credito si e' bloccato dopo la composizione
        var e = assertThrows(IllegalStateException.class, () -> operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI));
        assertTrue(e.getMessage().contains("646"), e.getMessage());
        Viaggio dopoErrore = repo.trova("LAMP", id).orElseThrow();
        assertEquals(StatoCarico.CHIUSO, dopoErrore.stato(), "resta a camion chiuso, Spedisci si ripreme");
        assertEquals("80000301", dopoErrore.bpm().get(0).consegna().orElseThrow(), "la prima consegna resta");
        assertTrue(dopoErrore.bpm().get(1).consegna().isEmpty());

        sap.ordineBloccato = null;    // sbloccato in SAP; nessun Rileggi
        var esito = operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI);

        assertEquals(List.of("80000301", "80000302"), esito.consegne());
        assertEquals(2, sap.consegneCreate.size(), "la prima tappa non si riconsegna");
        assertEquals(StatoCarico.SPEDITO, repo.trova("LAMP", id).orElseThrow().stato());
    }

    @Test
    void condizioniDiSpedizioneDiverseNellaTappaFermanoIlPassaggioADisponibile() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 10), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("687", "1", "100"));
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("688", "1", "100"));
        repo.salva(v);
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("687", "10", "0"), "A62915",
                "P1", new BigDecimal("300"), "KG"));
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione("688", "10", "0"), "A62915",
                "P2", new BigDecimal("300"), "KG"));
        gestione.aggiornaDaStock(v);
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        gestione.avviaPreparazione("LAMP", id, idBpm);
        gestione.prelievoEffettuato("LAMP", id, idBpm);
        sap.condizioni.put("687", "01");
        sap.condizioni.put("688", "02");

        var e = assertThrows(TransizioneNonAmmessa.class, () -> gestione.rendiDisponibile("LAMP", id));
        assertTrue(e.getMessage().contains("condizione 01: ordini 687") && e.getMessage().contains("condizione 02: ordini 688"),
                e.getMessage());
        assertTrue(repo.trova("LAMP", id).orElseThrow().stato() != StatoCarico.DISPONIBILE);

        sap.condizioni.put("688", "01");   // corretta sull'ordine in SAP
        gestione.rendiDisponibile("LAMP", id);
        assertEquals(StatoCarico.DISPONIBILE, repo.trova("LAMP", id).orElseThrow().stato());
    }

    @Test
    void unOrdineGiaBloccatoFermaLaSpedizionePrimaDiToccareSapENominaLOrdine() {
        long id = viaggioDueTappeChiuso();
        sap.blocchi.put("646", "credito non approvato");

        var e = assertThrows(TransizioneNonAmmessa.class, () -> operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI));
        assertTrue(e.getMessage().contains("646 (credito non approvato)") && !e.getMessage().contains("645"), e.getMessage());
        assertTrue(sap.consegneCreate.isEmpty(), "nessuna consegna: si ferma prima di SAP");
        assertTrue(gestione.ordiniBloccati(repo.trova("LAMP", id).orElseThrow()).containsKey("646"));
    }

    @Test
    void unBloccoCheScattaAllaCreazioneSiNominaConLaRispostaDiSap() {
        long id = viaggioDueTappeChiuso();
        sap.ordineBloccato = "646";
        sap.bloccoLeggibile = true;

        var e = assertThrows(TransizioneNonAmmessa.class, () -> operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI));
        assertTrue(e.getMessage().contains("646 (credito non approvato)") && e.getMessage().contains("Risposta di SAP"),
                e.getMessage());
        assertEquals("80000301", repo.trova("LAMP", id).orElseThrow().bpm().get(0).consegna().orElseThrow(),
                "la tappa libera ha la sua consegna");
        assertTrue(gestione.ordiniBloccati(repo.trova("LAMP", id).orElseThrow()).keySet().equals(java.util.Set.of("646")),
                "si guardano solo gli ordini senza consegna");
    }

    // ------------------------------------------------------------------ gestione per posizione (23/12)

    /** Viaggio disponibile con la posizione intera 645/10 (200 kg) coperta dalla partita P300. */
    private Viaggio disponibilePerPosizione() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 10), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("645", RiferimentoSchedulazione.POSIZIONE, "200"));
        v.impostaVettori("22", null);
        repo.salva(v);
        sap.stock.add(new ConnettoreSap.StockPartita(RiferimentoSchedulazione.posizione("645", "10"), "A62915",
                "P300", new BigDecimal("300"), "KG"));
        gestione.aggiornaDaStock(v);
        long idBpm = v.bpm().get(0).id().orElseThrow();
        gestione.avviaPreparazione("LAMP", v.id().orElseThrow(), idBpm);
        gestione.prelievoEffettuato("LAMP", v.id().orElseThrow(), idBpm);
        gestione.rendiDisponibile("LAMP", v.id().orElseThrow());
        return v;
    }

    @Test
    void nonSiChiudeIlCamionSeSiCaricaPiuDiQuantoResteInOrdine() {
        sap.aperte = new java.util.HashMap<>(java.util.Map.of(RiferimentoSchedulazione.posizione("645", "10"),
                new BigDecimal("200")));
        Viaggio v = disponibilePerPosizione();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.avviaCaricoManuale("LAMP", id, "beppe");
        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("250"), new BigDecimal("265"), "beppe");

        var e = assertThrows(TransizioneNonAmmessa.class, () -> operazioni.chiudiCamionManuale("LAMP", id, "beppe"));
        assertTrue(e.getMessage().contains("645/10: caricati 250, in ordine restano 200"), e.getMessage());
        assertEquals(StatoCarico.IN_CARICO, repo.trova("LAMP", id).orElseThrow().stato());

        // il backoffice adegua l'ordine alla quantita' caricata
        sap.aperte.put(RiferimentoSchedulazione.posizione("645", "10"), new BigDecimal("250"));
        operazioni.chiudiCamionManuale("LAMP", id, "beppe");
        assertEquals(StatoCarico.CHIUSO, repo.trova("LAMP", id).orElseThrow().stato());
    }

    @Test
    void ancheLaChiusuraDalMagazzinoSiFermaSullEccesso() {
        sap.aperte = new java.util.HashMap<>(java.util.Map.of(RiferimentoSchedulazione.posizione("645", "10"),
                new BigDecimal("200")));
        Viaggio v = disponibilePerPosizione();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.iniziaCarico("LAMP", id);
        operazioni.registraCollo("LAMP", id, new Collo("RFID1", idBpm, riga, "P300", new BigDecimal("120"),
                new BigDecimal("128"), Instant.now()));
        operazioni.registraCollo("LAMP", id, new Collo("RFID2", idBpm, riga, "P300", new BigDecimal("120"),
                new BigDecimal("128"), Instant.now()));

        var e = assertThrows(TransizioneNonAmmessa.class, () -> operazioni.chiudiCamion("LAMP", id));
        assertTrue(e.getMessage().contains("caricati 240, in ordine restano 200"), e.getMessage());
    }

    @Test
    void seSapMetteInConsegnaMenoDelCaricatoSiAvvisa() {
        sap.aperte = new java.util.HashMap<>(java.util.Map.of(RiferimentoSchedulazione.posizione("645", "10"),
                new BigDecimal("200")));
        Viaggio v = disponibilePerPosizione();
        long id = v.id().orElseThrow();
        long idBpm = v.bpm().get(0).id().orElseThrow();
        int riga = v.bpm().get(0).righe().get(0).riga();
        operazioni.avviaCaricoManuale("LAMP", id, "beppe");
        operazioni.confermaRigaManuale("LAMP", id, idBpm, riga, "P300", new BigDecimal("200"), new BigDecimal("213"), "beppe");
        operazioni.chiudiCamionManuale("LAMP", id, "beppe");
        sap.inConsegna.put("645/10", new BigDecimal("150"));

        var esito = operazioni.spedisci("LAMP", id, "beppe", Registro.Origine.UI);
        assertEquals(1, esito.consegne().size());
        assertTrue(esito.avvisi().stream().anyMatch(a -> a.contains("posizione 645/10: SAP ha messo 150 invece dei 200")),
                esito.avvisi().toString());
    }

    @Test
    void ilDettaglioDistribuisceLoStockDellaPosizioneSulleSchedulazioniPerData() {
        var dettaglio = java.util.List.of(
                new ConnettoreSap.DettaglioSchedulazione("1", LocalDate.of(2026, 12, 16), new BigDecimal("1100"),
                        BigDecimal.ZERO, new BigDecimal("1100")),
                new ConnettoreSap.DettaglioSchedulazione("2", LocalDate.of(2027, 1, 1), new BigDecimal("900"),
                        BigDecimal.ZERO, new BigDecimal("900")));
        var pos = new SchedulazioneAperta(RiferimentoSchedulazione.posizione("709", "10"), "1000056", "1000056",
                "A62915", "1120 FT 662", new BigDecimal("2000"), new BigDecimal("2000"), "KG", LocalDate.of(2027, 1, 1),
                "OR", "PL01", "SP01", null, "ZI008", "06", "SSS7", null, null, LocalDate.of(2026, 12, 16), dettaglio,
                new BigDecimal("2000"));
        sap.posizioni.put(RiferimentoSchedulazione.posizione("709", "10"), pos);
        sap.stock.add(new ConnettoreSap.StockPartita(RiferimentoSchedulazione.posizione("709", "10"), "A62915",
                "A01", new BigDecimal("1500"), "KG"));

        var d = gestione.dettaglioPosizione(RiferimentoSchedulazione.posizione("709", "10"));
        assertEquals(2, d.righe().size());
        assertEquals(it.eone.carico.core.regole.EsitoCopertura.COPERTA, d.righe().get(0).copertura(), "la piu' vicina");
        assertEquals(it.eone.carico.core.regole.EsitoCopertura.PARZIALE, d.righe().get(1).copertura(), "restano 400 su 900");
        assertEquals(0, new BigDecimal("1500").compareTo(d.stockE()));
        assertTrue(pos.piuDate());
        assertEquals("709/10", pos.riferimento().toString());
    }
}
