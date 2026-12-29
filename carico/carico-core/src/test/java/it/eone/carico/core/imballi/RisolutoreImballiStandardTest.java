package it.eone.carico.core.imballi;

import it.eone.anagrafiche.imballi.Collo;
import it.eone.anagrafiche.imballi.ImballiRepository;
import it.eone.anagrafiche.imballi.ImballiService;
import it.eone.anagrafiche.imballi.RegolaImballo;
import it.eone.anagrafiche.imballi.Supporto;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.regole.CalcoloStima;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RisolutoreImballiStandardTest {

    private final ImballiService imballi = new ImballiService(ImballiRepository.inMemoria());
    private final List<List<String>> chiamate = new ArrayList<>();
    private final RisolutoreImballiStandard r = new RisolutoreImballiStandard(imballi, "LAMP", m -> {
        chiamate.add(List.copyOf(m));
        return m.contains("A99999") ? Map.of("A99999", "PLAST") : Map.of();
    });

    RisolutoreImballiStandardTest() {
        imballi.salva("LAMP", new Collo("SACCO25", null, new BigDecimal("0.150"), true));
        imballi.salva("LAMP", new Supporto("EPAL", null, new BigDecimal("25"), true));
        imballi.salva("LAMP", new RegolaImballo(null, null, null, "PLAST", "SACCO25", new BigDecimal("25"), "EPAL", 40, null, true));
        imballi.salva("LAMP", new RegolaImballo(null, "1000099", "A62915", null, "SACCO25", new BigDecimal("25"), null, null, null, true));
    }

    @Test
    void perFamigliaConIlGruppoMerciDellErpETenutoInMemoria() {
        var e = assertInstanceOf(EsitoImballo.Risolto.class, r.risolvi("LAMP", "1000076", "A99999"));
        assertEquals(EsitoImballo.Origine.GRUPPO, e.origine());
        assertEquals("SACCO25EPAL", e.imballo().codice());
        assertEquals(40, e.imballo().imballiPerPallet());
        r.risolvi("LAMP", "1000076", "A99999");
        assertEquals(1, chiamate.size(), "il gruppo merci si legge una volta");

        var stima = new CalcoloStima().stima(e.imballo(), new BigDecimal("2000"));
        assertEquals(80, stima.imballi());
        assertEquals(2, stima.pallet());
        assertEquals(0, new BigDecimal("2062.000").compareTo(stima.pesoLordoKg().orElseThrow()), "2000 + 80 x 0,15 + 2 x 25");
    }

    @Test
    void colliSfusiSenzaPallet() {
        var e = assertInstanceOf(EsitoImballo.Risolto.class, r.risolvi("LAMP", "1000099", "A62915"));
        assertEquals(EsitoImballo.Origine.SPECIFICO, e.origine());
        assertTrue(e.imballo().sfuso());
        var stima = new CalcoloStima().stima(e.imballo(), new BigDecimal("500"));
        assertEquals(20, stima.imballi());
        assertEquals(0, stima.pallet());
        assertEquals(0, new BigDecimal("503.000").compareTo(stima.pesoLordoKg().orElseThrow()));
    }

    @Test
    void senzaRegolaEMancanteEPreparaLeggeTuttoInUnColpo() {
        r.prepara(List.of("A1", "A2", "A99999", "A1"));
        assertEquals(1, chiamate.size());
        assertEquals(3, chiamate.get(0).size());
        var m = assertInstanceOf(EsitoImballo.Mancante.class, r.risolvi("LAMP", "1", "A1"));
        assertTrue(m.motivo().contains("gruppo merci non noto"), m.motivo());
        assertEquals(1, chiamate.size(), "anche 'non noto' resta in memoria");
    }

    @Test
    void colliEBancaliPerLEccezione() {
        assertEquals(List.of("SACCO25"), r.colli());
        assertEquals(List.of("EPAL"), r.bancali());
        var e = assertInstanceOf(EsitoImballo.Risolto.class, r.componi("SACCO25", "EPAL", new BigDecimal("25"), 30));
        assertEquals(30, e.imballo().imballiPerPallet());
        assertInstanceOf(EsitoImballo.Mancante.class, r.componi("X", "EPAL", new BigDecimal("25"), 30));
    }

    @Test
    void lErpCheNonRispondeNonBlocca() {
        var giu = new RisolutoreImballiStandard(imballi, "LAMP", m -> { throw new RuntimeException("timeout"); });
        assertInstanceOf(EsitoImballo.Risolto.class, giu.risolvi("LAMP", "1000099", "A62915"), "per materiale si trova");
        assertInstanceOf(EsitoImballo.Mancante.class, giu.risolvi("LAMP", "1", "A99999"));
    }
}
