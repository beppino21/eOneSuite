package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.persistenza.VettoriRepository;
import it.eone.carico.core.porte.ConnettoreSap.Fornitore;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VettoriServiceTest {

    private final SapFinto sap = new SapFinto() {
        @Override public Optional<Fornitore> fornitore(String codice) {
            return "1000123".equals(codice) ? Optional.of(new Fornitore("1000123", "Trasporti Rossi Srl")) : Optional.empty();
        }
        @Override public List<Fornitore> cercaFornitori(String testo) {
            return List.of(new Fornitore("1000123", "Trasporti Rossi Srl"));
        }
    };
    private final VettoriService servizio = new VettoriService(VettoriRepository.inMemoria(), sap);

    @Test
    void siAbilitaSoloUnFornitoreCheEsisteInSap() {
        var v = servizio.abilita("LAMP", " 1000123 ");
        assertEquals("1000123 – Trasporti Rossi Srl", v.descrizione());
        assertEquals(1, servizio.attivi("LAMP").size());
        assertThrows(TransizioneNonAmmessa.class, () -> servizio.abilita("LAMP", "999"));
        assertThrows(TransizioneNonAmmessa.class, () -> servizio.cercaInSap(" "));
        assertEquals(1, servizio.cercaInSap("rossi").size());
    }

    @Test
    void disattivatoNonSiProponeERiabilitatoTieneLaNota() {
        servizio.abilita("LAMP", "1000123");
        servizio.aggiorna("LAMP", "1000123", "solo groupage Nord", false);
        assertTrue(servizio.attivi("LAMP").isEmpty());
        assertEquals(1, servizio.elenco("LAMP").size());

        var v = servizio.abilita("LAMP", "1000123");
        assertTrue(v.attivo());
        assertEquals("solo groupage Nord", v.nota());
        assertTrue(servizio.elimina("LAMP", "1000123"));
        assertTrue(servizio.elenco("LAMP").isEmpty());
    }
}
