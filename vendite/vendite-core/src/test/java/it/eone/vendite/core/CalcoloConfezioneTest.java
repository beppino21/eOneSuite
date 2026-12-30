package it.eone.vendite.core;

import it.eone.vendite.core.modello.CalcoloConfezione;
import it.eone.vendite.core.modello.Confezione;
import it.eone.vendite.core.modello.Quantita;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Regole di Vendite - Impostazione, cap. 5: per eccesso, sempre dalla richiesta, mai sotto. */
class CalcoloConfezioneTest {

    /** Scatola da 1,08 m2, 40 scatole per pallet (43,2 m2). */
    static final Confezione SCATOLA = new Confezione(new BigDecimal("1.08"), 40);

    static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    static void uguale(String atteso, BigDecimal valore) {
        assertEquals(0, bd(atteso).compareTo(valore), "atteso " + atteso + ", trovato " + valore);
    }

    @Test
    void colliInteriPerEccesso() {
        Quantita q = CalcoloConfezione.confeziona(bd("100"), SCATOLA, VincoloConfezione.COLLI_INTERI);
        uguale("93", q.colli());          // 100 / 1,08 = 92,59 -> 93
        uguale("100.44", q.quantita());   // 93 x 1,08
        uguale("2.325", q.supporti());    // 93 / 40
    }

    @Test
    void multiploEsattoNonArrotonda() {
        Quantita q = CalcoloConfezione.confeziona(bd("108"), SCATOLA, VincoloConfezione.COLLI_INTERI);
        uguale("100", q.colli());
        uguale("108", q.quantita());
    }

    @Test
    void supportiInteri() {
        Quantita q = CalcoloConfezione.confeziona(bd("100"), SCATOLA, VincoloConfezione.SUPPORTI_INTERI);
        uguale("3", q.supporti());        // 100 / 43,2 = 2,31 -> 3
        uguale("120", q.colli());
        uguale("129.6", q.quantita());
    }

    @Test
    void liberoNonArrotonda() {
        Quantita q = CalcoloConfezione.confeziona(bd("100"), SCATOLA, VincoloConfezione.LIBERO);
        uguale("100", q.quantita());
        uguale("92.593", q.colli());
    }

    @Test
    void senzaConfezioneSoloLibero() {
        Quantita q = CalcoloConfezione.confeziona(bd("12.5"), null, VincoloConfezione.LIBERO);
        uguale("12.5", q.quantita());
        assertNull(q.colli());
        assertThrows(VenditeException.class,
                () -> CalcoloConfezione.confeziona(bd("12.5"), null, VincoloConfezione.COLLI_INTERI));
    }

    @Test
    void supportiInteriSenzaSupportoRifiutato() {
        Confezione sfusa = new Confezione(bd("25"), null);
        assertThrows(VenditeException.class,
                () -> CalcoloConfezione.confeziona(bd("100"), sfusa, VincoloConfezione.SUPPORTI_INTERI));
        Quantita q = CalcoloConfezione.confeziona(bd("101"), sfusa, VincoloConfezione.COLLI_INTERI);
        uguale("5", q.colli());
        assertNull(q.supporti());
    }

    @Test
    void sempreDallaRichiesta() {
        // la partita cambia la scatola: 7 pezzi invece di 6 -> 1,26 m2. Si ricalcola dai 100 richiesti, non dai 100,44
        Confezione nuova = new Confezione(bd("1.26"), 40);
        Quantita q = CalcoloConfezione.confeziona(bd("100"), nuova, VincoloConfezione.COLLI_INTERI);
        uguale("80", q.colli());          // 100 / 1,26 = 79,37 -> 80
        uguale("100.8", q.quantita());
    }

    @Test
    void inserimentoInColliESupporti() {
        uguale("10.8", SCATOLA.inUnitaBase(UnitaInserimento.COLLO, bd("10")));
        uguale("86.4", SCATOLA.inUnitaBase(UnitaInserimento.SUPPORTO, bd("2")));
        uguale("5", SCATOLA.inUnitaBase(UnitaInserimento.BASE, bd("5")));
    }

    @Test
    void quantitaNonPositivaRifiutata() {
        assertThrows(VenditeException.class,
                () -> CalcoloConfezione.confeziona(BigDecimal.ZERO, SCATOLA, VincoloConfezione.COLLI_INTERI));
    }
}
