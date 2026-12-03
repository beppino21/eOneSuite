package it.eone.carico.core.modello;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MacchinaStatiTest {

    private static final Imballo SACCO = new Imballo("SACCO25", new BigDecimal("25"), 40, "EPL",
            new BigDecimal("0.15"), new BigDecimal("25"));

    private static Bpm bpmConRiga(BigDecimal quantita, BigDecimal inStock, boolean imballoRisolto) {
        Bpm b = new Bpm("LAMP", "1000076", "1000076");
        b.assegnaId(1);
        RigaBpm r = new RigaBpm(10, new RiferimentoSchedulazione("625", "10", "1"), "A62915", "test",
                quantita, "KG");
        r.impostaImballo(imballoRisolto
                        ? new EsitoImballo.Risolto(SACCO, EsitoImballo.Origine.GENERALE)
                        : new EsitoImballo.Mancante("nessun imballo per A62915"),
                null);
        if (inStock.signum() > 0) {
            r.partite().add(new PartitaBpm("S7A50224", inStock, true));
        }
        b.righe().add(r);
        return b;
    }

    @Test
    void stockCompletoPortaAlloStato1() {
        Bpm b = bpmConRiga(new BigDecimal("2000"), new BigDecimal("2000"), true);
        MacchinaStati.aggiornaDaStock(b);
        assertEquals(StatoPreparazione.COMPLETO, b.statoPreparazione());
    }

    @Test
    void stockParzialeRestaAlloStato0() {
        Bpm b = bpmConRiga(new BigDecimal("2000"), new BigDecimal("1500"), true);
        MacchinaStati.aggiornaDaStock(b);
        assertEquals(StatoPreparazione.INCOMPLETO, b.statoPreparazione());
    }

    @Test
    void prelievoPreparatoRichiedeStatoCompleto() {
        Bpm b = bpmConRiga(new BigDecimal("2000"), new BigDecimal("1500"), true);
        MacchinaStati.aggiornaDaStock(b);
        assertThrows(TransizioneNonAmmessa.class, () -> MacchinaStati.segnaPrelievoPreparato(b));
    }

    @Test
    void imballoMancanteBloccaIlPrelievoEIlViaggio() {
        Bpm b = bpmConRiga(new BigDecimal("2000"), new BigDecimal("2000"), false);
        MacchinaStati.aggiornaDaStock(b);
        assertTrue(b.inErrore());
        assertThrows(TransizioneNonAmmessa.class, () -> MacchinaStati.segnaPrelievoPreparato(b));

        Viaggio v = new Viaggio("LAMP", LocalDate.now());
        v.bpm().add(b);
        assertFalse(MacchinaStati.impedimentiDisponibilita(v).isEmpty());
    }

    @Test
    void cicloCompletoDelViaggio() {
        Bpm b = bpmConRiga(new BigDecimal("2000"), new BigDecimal("2000"), true);
        MacchinaStati.aggiornaDaStock(b);
        MacchinaStati.segnaPrelievoPreparato(b);

        Viaggio v = new Viaggio("LAMP", LocalDate.now());
        v.bpm().add(b);
        MacchinaStati.rendiDisponibile(v);
        assertEquals(StatoCarico.DISPONIBILE, v.stato());

        MacchinaStati.iniziaCarico(v);
        assertThrows(TransizioneNonAmmessa.class, () -> MacchinaStati.chiudiCamion(v)); // nessun collo

        v.colli().add(new Collo("RFID-001", 1, 10, "S7A50224", new BigDecimal("1000"),
                new BigDecimal("1043.5"), Instant.now()));
        MacchinaStati.chiudiCamion(v);
        assertEquals(StatoCarico.CHIUSO, v.stato());
        assertThrows(TransizioneNonAmmessa.class, () -> MacchinaStati.riapri(v)); // da 6 non si torna indietro

        MacchinaStati.segnaSpedito(v);
        assertEquals(StatoCarico.SPEDITO, v.stato());
    }

    @Test
    void viaggioDisponibileSiPuoRiaprire() {
        Bpm b = bpmConRiga(new BigDecimal("500"), new BigDecimal("500"), true);
        MacchinaStati.aggiornaDaStock(b);
        MacchinaStati.segnaPrelievoPreparato(b);
        Viaggio v = new Viaggio("LAMP", LocalDate.now());
        v.bpm().add(b);
        MacchinaStati.rendiDisponibile(v);

        MacchinaStati.riapri(v);
        assertEquals(StatoCarico.IN_COMPOSIZIONE, v.stato());
    }

    @Test
    void riferimentoSchedulazioneSenzaZeriIniziali() {
        RiferimentoSchedulazione r = new RiferimentoSchedulazione("0000000623", "000010", "0001");
        assertEquals("623", r.ordine());
        assertEquals("10", r.posizione());
        assertEquals("1", r.schedulazione());
    }
}
