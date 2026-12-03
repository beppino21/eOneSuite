package it.eone.carico.core.regole;

import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.StimaCarico;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalcoloStimaTest {

    private final CalcoloStima calcolo = new CalcoloStima();

    @Test
    void duemilaKgInSacchiDa25SuPalletDa30Sacchi() {
        // 2.000 kg / 25 kg = 80 sacchi; 80 / 30 = 3 pallet (2 pieni + 1 parziale)
        Imballo sacco = new Imballo("SACCO25", new BigDecimal("25"), 30, "EPL",
                new BigDecimal("0.150"), new BigDecimal("25"));
        StimaCarico s = calcolo.stima(sacco, new BigDecimal("2000"));

        assertEquals(80, s.imballi());
        assertEquals(3, s.pallet());
        assertEquals(new BigDecimal("2000.000"), s.pesoNettoKg());
        // lordo = 2000 + 80 * 0,150 + 3 * 25 = 2087
        assertEquals(new BigDecimal("2087.000"), s.pesoLordoKg().orElseThrow());
    }

    @Test
    void quantitaNonMultiplaArrotondaPerEccesso() {
        Imballo fusto = new Imballo("FUSTO200", new BigDecimal("200"), 4, "EPL", null, null);
        StimaCarico s = calcolo.stima(fusto, new BigDecimal("1010"));

        assertEquals(6, s.imballi());   // 5,05 -> 6 fusti
        assertEquals(2, s.pallet());    // 6 / 4 -> 2 pallet
    }

    @Test
    void senzaTareIlLordoNonVieneInventato() {
        Imballo bigbag = new Imballo("BB1000", new BigDecimal("1000"), 1, "EPL", null, null);
        StimaCarico s = calcolo.stima(bigbag, new BigDecimal("3000"));

        assertEquals(3, s.pallet());
        assertTrue(s.pesoLordoKg().isEmpty());
    }
}
