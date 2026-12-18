package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.regole.EsitoCopertura;
import it.eone.carico.core.servizi.GestioneViaggiService.FiltroViaggi;
import it.eone.carico.core.servizi.GestioneViaggiService.Testata;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GestioneViaggiServiceTest {

    private static final String SOC = "LAMP";
    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapFinto sap = new SapFinto();
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final GestioneViaggiService gestione = new GestioneViaggiService(repo, preparazione);

    private static SchedulazioneAperta sched(String ordine, String sched, String kg, String destinatario) {
        return new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", sched), "1000076", destinatario,
                "A62915", "1120 FT 662", new BigDecimal(kg), new BigDecimal(kg), "KG", LocalDate.of(2026, 12, 10),
                "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null);
    }

    private void stockE(String ordine, String partita, String kg) {
        sap.stock.add(new ConnettoreSap.StockPartita(new RiferimentoSchedulazione(ordine, "10", "0"), "A62915",
                partita, new BigDecimal(kg), "KG"));
    }

    /** Viaggio con un BPM e le schedulazioni date, gia' salvato. */
    private Viaggio viaggio(LocalDate data, String destinatario, SchedulazioneAperta... righe) {
        Viaggio v = preparazione.nuovoViaggio("LAMP", data, "1000076", destinatario);
        for (SchedulazioneAperta s : righe) {
            preparazione.aggiungiSchedulazione(v, v.bpm().get(0), s);
        }
        repo.salva(v);
        return v;
    }

    private static long id(Viaggio v) {
        return v.id().orElseThrow();
    }

    private static long idBpm(Viaggio v) {
        return v.bpm().get(0).id().orElseThrow();
    }

    @Test
    void lAggiornamentoDaStockProponeUnaPartitaPerRigaENonTuttoLoStock() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"),
                sched("637", "2", "300", "1000076"));
        stockE("637", "P300", "300");
        stockE("637", "P250", "250");

        Map<RiferimentoSchedulazione, EsitoCopertura> esiti = gestione.aggiornaDaStock(v);

        List<RigaBpm> righe = v.bpm().get(0).righe();
        assertEquals("P250", righe.get(0).partite().get(0).partita(), "la minima che copre 200");
        assertEquals("P300", righe.get(1).partite().get(0).partita());
        assertEquals(1, righe.get(0).partite().size());
        assertEquals(0, new BigDecimal("200").compareTo(righe.get(0).partite().get(0).quantita()),
                "si propone la quantita' della riga, non la partita intera");
        assertTrue(esiti.values().stream().allMatch(e -> e == EsitoCopertura.COPERTA));
        assertEquals(StatoPreparazione.COMPLETO, v.bpm().get(0).statoPreparazione());
    }

    @Test
    void lePartiteProposteInUnAltroViaggioNonSiRiusano() {
        Viaggio primo = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));
        stockE("637", "TEST004", "300");
        gestione.aggiornaDaStock(primo);

        Viaggio secondo = viaggio(LocalDate.of(2026, 12, 11), "1000076", sched("637", "2", "150", "1000076"));
        Map<RiferimentoSchedulazione, EsitoCopertura> esiti = gestione.aggiornaDaStock(secondo);

        assertEquals(EsitoCopertura.PARZIALE, esiti.values().iterator().next(), "restano 100 kg su 150");
        assertTrue(secondo.bpm().get(0).righe().get(0).partite().isEmpty());
        assertEquals(StatoPreparazione.INCOMPLETO, secondo.bpm().get(0).statoPreparazione());
    }

    @Test
    void ilViaggioHaUnSoloAvanzamentoFinoAlPrelievoQuelloDellaTappaPiuIndietro() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));
        var secondo = preparazione.aggiungiBpm(v, "1000077", "1000077");
        preparazione.aggiungiSchedulazione(v, secondo, sched("638", "1", "100", "1000077"));
        repo.salva(v);
        stockE("637", "TEST004", "300");
        stockE("638", "TEST004", "300");
        gestione.aggiornaDaStock(v);

        var a = GestioneViaggiService.avanzamento(v);
        assertEquals(0, a.passo(), "nessuna tappa in prelievo: composizione");
        assertEquals("1 Completo, preparazione possibile", a.testo());

        gestione.avviaPreparazione("LAMP", id(v), idBpm(v));
        gestione.prelievoEffettuato("LAMP", id(v), idBpm(v));
        a = GestioneViaggiService.avanzamento(v);
        assertEquals(1, a.passo(), "una tappa prelevata, l'altra no: il Viaggio e' in prelievo");
        assertEquals("1 Completo, preparazione possibile · 1 di 2 tappe prelevate", a.testo());

        long id2 = v.bpm().get(1).id().orElseThrow();
        gestione.avviaPreparazione("LAMP", id(v), id2);
        gestione.prelievoEffettuato("LAMP", id(v), id2);
        gestione.rendiDisponibile("LAMP", id(v));
        a = GestioneViaggiService.avanzamento(v);
        assertEquals(2, a.passo());
        assertEquals("4 disponibile per il carico", a.testo());
        assertEquals(2, a.tappePrelevate());
    }

    @Test
    void unaRigaCopertaDaPiuPartiteNonBloccaIlPrelievo() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("687", "1", "2000", "1000076"));
        stockE("687", "A01", "1200");
        stockE("687", "A02", "900");
        gestione.aggiornaDaStock(v);

        var r = v.bpm().get(0).righe().get(0);
        assertEquals(2, r.partite().size(), "nessuna basta da sola: le due piu' capienti");
        assertEquals("A01", r.partite().get(0).partita());
        assertEquals(0, new BigDecimal("800").compareTo(r.partite().get(1).quantita()));
        assertEquals(StatoPreparazione.COMPLETO, v.bpm().get(0).statoPreparazione());
        gestione.avviaPreparazione("LAMP", id(v), idBpm(v));
        assertEquals(StatoPreparazione.DA_PREPARARE, v.bpm().get(0).statoPreparazione());
    }

    @Test
    void statiDelBpmAvantiEIndietroComeInR3() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));
        assertThrows(TransizioneNonAmmessa.class, () -> gestione.avviaPreparazione("LAMP", id(v), idBpm(v)),
                "senza stock E il BPM e' allo stato 0: niente prelievo");

        stockE("637", "TEST004", "300");
        gestione.aggiornaDaStock(v);
        gestione.avviaPreparazione("LAMP", id(v), idBpm(v));
        assertEquals(StatoPreparazione.DA_PREPARARE, v.bpm().get(0).statoPreparazione());

        gestione.prelievoEffettuato("LAMP", id(v), idBpm(v));
        gestione.rendiDisponibile("LAMP", id(v));
        assertEquals(StatoCarico.DISPONIBILE, v.stato());
        assertThrows(TransizioneNonAmmessa.class, () -> gestione.retrocedi("LAMP", id(v), idBpm(v)),
                "da disponibile si riapre il Viaggio prima");

        gestione.riapri("LAMP", id(v));
        gestione.retrocedi("LAMP", id(v), idBpm(v));
        assertEquals(StatoPreparazione.COMPLETO, v.bpm().get(0).statoPreparazione());
    }

    @Test
    void togliereLUltimaRigaToglieIlBpmMaNonIlViaggio() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"),
                sched("637", "2", "300", "1000076"));
        int prima = v.bpm().get(0).righe().get(0).riga();
        int seconda = v.bpm().get(0).righe().get(1).riga();
        gestione.togliRiga("LAMP", id(v), idBpm(v), prima);
        assertEquals(1, v.bpm().get(0).righe().size());

        gestione.togliRiga("LAMP", id(v), idBpm(v), seconda);
        assertTrue(v.bpm().isEmpty());
        assertTrue(repo.trova("LAMP", id(v)).isPresent());
    }

    @Test
    void conIlBpmConfermatoOInPreparazioneLeRigheNonSiToccano() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));
        stockE("637", "TEST004", "300");
        gestione.aggiornaDaStock(v);

        gestione.impostaComposizione("LAMP", id(v), idBpm(v), StatoComposizione.C);
        int riga = v.bpm().get(0).righe().get(0).riga();
        assertThrows(TransizioneNonAmmessa.class, () -> gestione.togliRiga("LAMP", id(v), idBpm(v), riga));
        gestione.impostaComposizione("LAMP", id(v), idBpm(v), StatoComposizione.B);

        gestione.avviaPreparazione("LAMP", id(v), idBpm(v));
        assertThrows(TransizioneNonAmmessa.class, () -> gestione.togliRiga("LAMP", id(v), idBpm(v), riga));
        assertThrows(TransizioneNonAmmessa.class, () -> gestione.annulla("LAMP", id(v)));
    }

    @Test
    void annullareCancellaIlViaggioELeRigheTornanoLibere() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));

        gestione.annulla("LAMP", id(v));

        assertTrue(repo.trova("LAMP", id(v)).isEmpty());
        assertTrue(repo.impegniAperti("LAMP").isEmpty());
    }

    @Test
    void laTestataSiModificaFinoAlCaricoEPoiNo() {
        Viaggio v = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));
        Testata t = new Testata(LocalDate.of(2026, 12, 9), "200045", " ", new Mezzo("BILICO", new BigDecimal("28000"), 33),
                new DatiCamion("AB123CD", null, null, List.of("S1"), new BigDecimal("14500")));

        gestione.aggiornaTestata("LAMP", id(v), t);

        assertEquals(LocalDate.of(2026, 12, 9), v.dataCarico().orElseThrow());
        assertEquals("200045", v.vettore().orElseThrow());
        assertTrue(v.vettore2().isEmpty(), "uno spazio non e' un vettore");
        assertEquals("AB123CD", v.datiCamion().targa());

        v.ripristinaStato(StatoCarico.CHIUSO);
        assertThrows(TransizioneNonAmmessa.class, () -> gestione.aggiornaTestata("LAMP", id(v), t));
    }

    @Test
    void lElencoFiltraPerDataEDestinatarioEDiNormaNonMostraGliSpediti() {
        Viaggio a = viaggio(LocalDate.of(2026, 12, 10), "1000076", sched("637", "1", "200", "1000076"));
        Viaggio b = viaggio(LocalDate.of(2026, 12, 12), "1000056", sched("638", "1", "200", "1000056"));
        Viaggio c = viaggio(LocalDate.of(2026, 12, 11), "1000076", sched("639", "1", "200", "1000076"));
        c.ripristinaStato(StatoCarico.SPEDITO);

        assertEquals(List.of(id(a), id(b)), gestione.elenco(FiltroViaggi.aperti("LAMP")).stream()
                .map(GestioneViaggiServiceTest::id).toList());
        assertEquals(List.of(id(b)), gestione.elenco(new FiltroViaggi("LAMP", LocalDate.of(2026, 12, 11), null, null,
                null, null)).stream().map(GestioneViaggiServiceTest::id).toList());
        assertEquals(List.of(id(a), id(c)), gestione.elenco(new FiltroViaggi("LAMP", null, null,
                EnumSet.allOf(StatoCarico.class), null, "1000076")).stream().map(GestioneViaggiServiceTest::id).toList());
    }

    @Test
    void laSequenzaDelleTappeSiCambiaFinoADisponibile() {
        Viaggio v = new Viaggio(SOC, java.time.LocalDate.parse("2026-12-15"));
        v.bpm().add(new it.eone.carico.core.modello.Bpm(SOC, "1000076", "1000076"));
        v.bpm().add(new it.eone.carico.core.modello.Bpm(SOC, "1000076", "1000099"));
        v.bpm().add(new it.eone.carico.core.modello.Bpm(SOC, "1000076", "1000111"));
        repo.salva(v);
        long id = v.id().orElseThrow();
        long terzo = v.bpm().get(2).id().orElseThrow();

        Viaggio s = gestione.spostaTappa(SOC, id, terzo, -1);
        assertEquals(java.util.List.of("1000076", "1000111", "1000099"), s.bpm().stream().map(it.eone.carico.core.modello.Bpm::destinatario).toList());
        assertEquals(2, GestioneViaggiService.tappa(s, s.bpm().get(1)));

        gestione.spostaTappa(SOC, id, terzo, -1);
        s = gestione.spostaTappa(SOC, id, terzo, -1);   // gia' prima: resta dov'e'
        assertEquals("1000111", s.bpm().get(0).destinatario());

        s.ripristinaStato(it.eone.carico.core.modello.StatoCarico.IN_CARICO);
        repo.salva(s);
        assertThrows(it.eone.carico.core.modello.TransizioneNonAmmessa.class, () -> gestione.spostaTappa(SOC, id, terzo, 1));
    }
}
