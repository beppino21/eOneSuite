package it.eone.vendite.core;

import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.modello.Quantita;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.prezzi.ContestoPrezzo;
import it.eone.vendite.core.prezzi.MotorePrezzi;
import it.eone.vendite.core.prezzi.PrezzoRiga;
import it.eone.vendite.core.prezzi.TipoComponente;
import it.eone.vendite.core.standard.ListiniInMemoria;
import it.eone.vendite.core.standard.PassiListino;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static it.eone.vendite.core.CalcoloConfezioneTest.bd;
import static it.eone.vendite.core.CalcoloConfezioneTest.uguale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MotorePrezziTest {

    static final LocalDate OGGI = LocalDate.of(2027, 1, 15);
    static final Materiale PIASTRELLA = new Materiale("PIASTRELLA-60X60", "Gres 60x60", "M2", "CERAMICA", bd("20"));

    static ListiniInMemoria listino() {
        return new ListiniInMemoria()
                .prezzo("1000", "PIASTRELLA-60X60", "EUR", bd("20.00"), LocalDate.of(2027, 1, 1), null)
                .sconto("1000", "C1", null, "SCONTO_CLIENTE", bd("10"), "Sconto cliente", null, null)
                .sconto("1000", "C1", "PIASTRELLA-60X60", "SCONTO_EXTRA", bd("5"), "Sconto extra", null, null);
    }

    static ContestoPrezzo contesto(String cliente, LocalDate data) {
        return new ContestoPrezzo("1000", cliente, PIASTRELLA, new Quantita(bd("100.44"), bd("93"), null),
                VincoloConfezione.COLLI_INTERI, data, "EUR");
    }

    @Test
    void scontiInCascata() {
        PrezzoRiga p = PassiListino.motore(listino()).calcola(contesto("C1", OGGI));
        // 20 - 10% = 18; 18 - 5% = 17,10
        uguale("17.10", p.nettoUnitario());
        assertEquals(3, p.componenti().size());
        assertEquals(TipoComponente.PREZZO, p.componenti().get(0).tipo());
        assertEquals("SCONTO_CLIENTE", p.componenti().get(1).codice());
        uguale("-2", p.componenti().get(1).effettoUnitario());
        uguale("-0.9", p.componenti().get(2).effettoUnitario());
        uguale("1717.52", p.importo(bd("100.44")));   // 17,10 x 100,44 = 1717,524
    }

    @Test
    void altroClienteSoloPrezzoBase() {
        PrezzoRiga p = PassiListino.motore(listino()).calcola(contesto("C2", OGGI));
        uguale("20", p.nettoUnitario());
        assertEquals(1, p.componenti().size());
    }

    @Test
    void senzaPrezzoValidoErrore() {
        VenditeException e = assertThrows(VenditeException.class,
                () -> PassiListino.motore(listino()).calcola(contesto("C1", LocalDate.of(2026, 12, 31))));
        assertEquals(true, e.getMessage().contains("Nessun prezzo di listino"));
    }

    @Test
    void passoDelVerticaleSiAggiunge() {
        // es. addebito per scatole parziali: un passo in piu' dopo quelli standard
        ListiniInMemoria l = listino();
        MotorePrezzi m = new MotorePrezzi(List.of(PassiListino.prezzoBase(l), PassiListino.scontiInCascata(l),
                c -> c.importo("ADDEBITO_PARZIALE", new BigDecimal("0.50"), "Scatole parziali")));
        uguale("17.60", m.calcola(contesto("C1", OGGI)).nettoUnitario());
    }

    @Test
    void prezzoNonPositivoRifiutato() {
        MotorePrezzi m = new MotorePrezzi(List.of(c -> c.prezzo("BASE", bd("1"), null),
                c -> c.importo("SCONTO", bd("-1"), null)));
        assertThrows(VenditeException.class, () -> m.calcola(contesto("C1", OGGI)));
    }

    @Test
    void scontoSenzaPrezzoRifiutato() {
        MotorePrezzi m = new MotorePrezzi(List.of(c -> c.percentuale("SCONTO", bd("-10"), null)));
        assertThrows(VenditeException.class, () -> m.calcola(contesto("C1", OGGI)));
    }

    @Test
    void importoComeErpCondizionePerCondizione() {
        // ordine 726 del tenant di test (spike 4): netto SAP 13.558,57
        MotorePrezzi m = new MotorePrezzi(List.of(c -> c
                .prezzo("BASE", bd("12.50"), null)
                .percentuale("SCONTO1", bd("-10"), null)
                .percentuale("SCONTO2", bd("-5"), null)
                .importo("TRASPORTO", bd("0.30"), null)));
        PrezzoRiga p = m.calcola(contesto("C1", OGGI));
        uguale("10.9875", p.nettoUnitario());
        uguale("13558.57", p.importo(bd("1234")));   // 1234 x 10,9875 = 13.558,575: sarebbe 13.558,58
    }
}
