package it.eone.carico.core.regole;

import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.regole.CalcoloCopertura.Copertura;
import it.eone.carico.core.regole.CalcoloCopertura.PartitaStockE;
import it.eone.carico.core.regole.CalcoloCopertura.Schedulazione;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalcoloCoperturaTest {

    private final CalcoloCopertura calcolo = new CalcoloCopertura();

    private static Schedulazione sched(String numero, String data, String qta) {
        return new Schedulazione(new RiferimentoSchedulazione("4500", "10", numero), LocalDate.parse(data), new BigDecimal(qta));
    }

    private static PartitaStockE partita(String codice, String qta) {
        return new PartitaStockE(codice, new BigDecimal(qta));
    }

    @Test
    void proponeLaPartitaMinimaCheCopre() {
        List<Copertura> c = calcolo.copri(
                List.of(sched("1", "2026-12-10", "2000")),
                List.of(partita("P3000", "3000"), partita("P2056", "2056"), partita("P1500", "1500")));

        assertEquals(EsitoCopertura.COPERTA, c.get(0).esito());
        assertEquals(new PartitaBpm("P2056", new BigDecimal("2000"), true), c.get(0).proposta().orElseThrow());
    }

    @Test
    void aParitaDiDisponibilitaVinceIlCodiceMinore() {
        List<Copertura> c = calcolo.copri(
                List.of(sched("1", "2026-12-10", "1000")),
                List.of(partita("B", "1200"), partita("A", "1200")));

        assertEquals("A", c.get(0).proposta().orElseThrow().partita());
    }

    @Test
    void lePrimeDateScelgonoPrimaEIlResiduoRestaDisponibile() {
        // in input la schedulazione 2 viene prima, ma ha data successiva
        List<Copertura> c = calcolo.copri(
                List.of(sched("2", "2026-12-20", "50"), sched("1", "2026-12-10", "2000")),
                List.of(partita("P2056", "2056"), partita("P900", "900")));

        assertEquals("1", c.get(0).schedulazione().riferimento().schedulazione());
        assertEquals("P2056", c.get(0).proposta().orElseThrow().partita());
        // restano 56 kg di P2056 e 900 di P900: per 50 kg la minima e' il residuo di P2056
        assertEquals("2", c.get(1).schedulazione().riferimento().schedulazione());
        assertEquals("P2056", c.get(1).proposta().orElseThrow().partita());
    }

    @Test
    void nessunaPartitaBastaDaSolaMaInsiemeSiSiPropongonoLeMenoPartite() {
        // 17/12: il minor numero di partite, le piu' capienti prima; l'ultima solo per la parte che serve
        List<Copertura> c = calcolo.copri(
                List.of(sched("1", "2026-12-10", "2000"), sched("2", "2026-12-11", "100")),
                List.of(partita("P300", "300"), partita("P1200", "1200"), partita("P900", "900")));

        assertEquals(EsitoCopertura.COPERTA, c.get(0).esito());
        assertEquals(List.of(new PartitaBpm("P1200", new BigDecimal("1200"), true),
                new PartitaBpm("P900", new BigDecimal("800"), true)), c.get(0).proposte());
        assertEquals("P1200", c.get(0).proposta().orElseThrow().partita());
        assertEquals(new BigDecimal("2400"), c.get(0).disponibile());
        // restano P300 e 100 di P900: la seconda prende la minima che basta da sola
        assertEquals(EsitoCopertura.COPERTA, c.get(1).esito());
        assertEquals(List.of(new PartitaBpm("P900", new BigDecimal("100"), true)), c.get(1).proposte());
    }

    @Test
    void stockEInsufficienteEParziale() {
        List<Copertura> c = calcolo.copri(
                List.of(sched("1", "2026-12-10", "2000")),
                List.of(partita("P1500", "1500")));

        assertEquals(EsitoCopertura.PARZIALE, c.get(0).esito());
        assertTrue(c.get(0).proposta().isEmpty());
        assertEquals(new BigDecimal("1500"), c.get(0).disponibile());
    }

    @Test
    void senzaStockEEScopertaConDisponibileZero() {
        List<Copertura> c = calcolo.copri(List.of(sched("1", "2026-12-10", "10")), List.of(partita("P0", "0")));

        assertEquals(EsitoCopertura.SCOPERTA, c.get(0).esito());
        assertEquals(BigDecimal.ZERO, c.get(0).disponibile());
        assertTrue(c.get(0).candidate().isEmpty());
    }

    @Test
    void unaPartitaUsataNonCopreLaSchedulazioneSuccessiva() {
        List<Copertura> c = calcolo.copri(
                List.of(sched("1", "2026-12-10", "2000"), sched("2", "2026-12-11", "2000")),
                List.of(partita("P2056", "2056")));

        assertEquals(EsitoCopertura.COPERTA, c.get(0).esito());
        assertEquals(EsitoCopertura.PARZIALE, c.get(1).esito(), "restano 56 kg: coperta in parte");
        assertEquals(new BigDecimal("56"), c.get(1).disponibile());
    }

    @Test
    void schedulazioniDiPosizioniDiverseSonoUnErrore() {
        Schedulazione altra = new Schedulazione(new RiferimentoSchedulazione("4500", "20", "1"),
                LocalDate.parse("2026-12-10"), BigDecimal.ONE);
        assertThrows(IllegalArgumentException.class,
                () -> calcolo.copri(List.of(sched("1", "2026-12-10", "1"), altra), List.of()));
    }
}
