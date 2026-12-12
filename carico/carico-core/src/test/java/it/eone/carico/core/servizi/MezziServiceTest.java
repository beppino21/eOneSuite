package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.AnagraficaMezzo;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.persistenza.MezziRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MezziServiceTest {

    private final MezziService servizio = new MezziService(MezziRepository.inMemoria());

    private static AnagraficaMezzo mezzo(String codice, String portata, int posti, boolean attivo) {
        return new AnagraficaMezzo(codice, " Bilico centinato ", new BigDecimal(portata), posti, null, "", attivo);
    }

    @Test
    void ilCodiceSiScriveInMaiuscoloELaDescrizioneSenzaSpazi() {
        AnagraficaMezzo m = servizio.salva("LAMP", mezzo(" bilico ", "28000", 33, true));
        assertEquals("BILICO", m.codice());
        assertEquals("Bilico centinato", m.descrizione());
        assertEquals(null, m.mezzoTm());
        assertEquals(new BigDecimal("28000"), servizio.trova("LAMP", "BILICO").orElseThrow().portataKg());
        assertEquals(new BigDecimal("28000"), m.perViaggio().portataKg());
    }

    @Test
    void portataEPostiDevonoAvereSenso() {
        assertThrows(TransizioneNonAmmessa.class, () -> servizio.salva("LAMP", mezzo("X", "0", 33, true)));
        assertThrows(TransizioneNonAmmessa.class, () -> servizio.salva("LAMP", mezzo("X", "1000", -1, true)));
        assertThrows(TransizioneNonAmmessa.class, () -> servizio.salva("LAMP", mezzo(" ", "1000", 1, true)));
        assertThrows(TransizioneNonAmmessa.class, () -> servizio.salva("LAMP",
                new AnagraficaMezzo("X", null, new BigDecimal("1000"), 1, BigDecimal.ZERO, null, true)));
    }

    @Test
    void nellaSceltaDelViaggioSoloGliAttivi() {
        servizio.salva("LAMP", mezzo("BILICO", "28000", 33, true));
        servizio.salva("LAMP", mezzo("MOTRICE", "12000", 16, false));
        assertEquals(2, servizio.elenco("LAMP").size());
        assertEquals(1, servizio.attivi("LAMP").size());
        assertTrue(servizio.elimina("LAMP", "MOTRICE"));
        assertEquals(1, servizio.elenco("LAMP").size());
    }
}
