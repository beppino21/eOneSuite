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
        @Override public List<Fornitore> fornitoriConRuoloCarrier() {
            return List.of(new Fornitore("1000123", "Trasporti Rossi Srl"), new Fornitore("1000200", "Bianchi Logistica"),
                    new Fornitore("1000300", "Verdi Autotrasporti"));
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

    @Test
    void siImportanoICarrierNonAncoraVettoriSenzaToccareGliAltri() {
        servizio.abilita("LAMP", "1000123");
        servizio.aggiorna("LAMP", "1000123", "solo groupage Nord", false);   // disattivato: non si ripropone

        var proposta = servizio.carrierDaImportare("LAMP");
        assertEquals(List.of("1000200", "1000300"), proposta.stream().map(Fornitore::codice).toList());

        assertEquals(2, servizio.importa("LAMP", proposta));
        assertEquals(3, servizio.elenco("LAMP").size());
        assertEquals("Bianchi Logistica", servizio.trova("LAMP", "1000200").orElseThrow().nome());
        assertEquals("solo groupage Nord", servizio.trova("LAMP", "1000123").orElseThrow().nota());
        assertTrue(servizio.carrierDaImportare("LAMP").isEmpty());
        assertEquals(0, servizio.importa("LAMP", proposta), "gia' presenti: nessun doppione");
    }

    @Test
    void cercaTraICarrierAncheSenzaTestoEPerCodiceONome() {
        assertEquals(3, servizio.cercaCarrier("").size(), "senza testo: tutti i Carrier");
        assertEquals(List.of("1000200"), servizio.cercaCarrier("bianchi").stream().map(Fornitore::codice).toList());
        assertEquals(List.of("1000300"), servizio.cercaCarrier("300").stream().map(Fornitore::codice).toList());
        servizio.abilita("LAMP", "1000123");
        assertEquals(3, servizio.cercaCarrier(null).size(), "anche quelli gia' vettori: la pagina li segna");
    }

    @Test
    void laFinestraPropostaSiSalvaERestaQuandoSiRiabilitaOSiCambiaLaNota() {
        servizio.abilita("LAMP", "1000123");
        servizio.aggiorna("LAMP", "1000123", "nota", true, java.time.LocalTime.of(14, 0), 3);
        servizio.aggiorna("LAMP", "1000123", "altra nota", false);
        var v = servizio.abilita("LAMP", "1000123");
        assertEquals(java.time.LocalTime.of(14, 0), v.oraCarico());
        assertEquals(Integer.valueOf(3), v.oreFinestra());
        assertEquals("altra nota", v.nota());
        assertThrows(TransizioneNonAmmessa.class,
                () -> servizio.aggiorna("LAMP", "1000123", null, true, null, 25));
    }
}
