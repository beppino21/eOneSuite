package it.eone.carico.ui;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ImballoEccezioneModelloTest {

    @Test
    void numeriScrittiAllItalianaOAllInglese() {
        assertEquals(new BigDecimal("1200"), ImballoEccezioneModello.leggi("1.200"));
        assertEquals(new BigDecimal("1200.5"), ImballoEccezioneModello.leggi("1.200,5"));
        assertEquals(new BigDecimal("1200.5"), ImballoEccezioneModello.leggi("1200,5"));
        assertEquals(new BigDecimal("1200.5"), ImballoEccezioneModello.leggi("1200.5"));
        assertEquals(new BigDecimal("25"), ImballoEccezioneModello.leggi(" 25 "));
        assertEquals(new BigDecimal("1.5"), ImballoEccezioneModello.leggi("1.5"));
    }
}
