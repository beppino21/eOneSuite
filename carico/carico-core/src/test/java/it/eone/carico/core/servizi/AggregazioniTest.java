package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloCopertura.Copertura;
import it.eone.carico.core.regole.CalcoloCopertura.Schedulazione;
import it.eone.carico.core.regole.EsitoCopertura;
import it.eone.carico.core.servizi.Aggregazioni.Gruppo;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AggregazioniTest {

    private static RigaCruscotto riga(String ordine, String dest, String data, String qta, String itinerario,
                                      EsitoCopertura esito) {
        return riga(ordine, dest, data, qta, itinerario, null, esito);
    }

    private static RigaCruscotto riga(String ordine, String dest, String data, String qta, String itinerario,
                                      String zona, EsitoCopertura esito) {
        SchedulazioneAperta s = new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", "1"), "1000076", dest,
                "A62915", "", new BigDecimal(qta), new BigDecimal(qta), "KG", LocalDate.parse(data), "ZOC",
                "PL01", "SP01", itinerario, zona, "06", null, null, null);
        Copertura c = new Copertura(new Schedulazione(s.riferimento(), s.dataConsegna(), s.quantitaDaCaricare()),
                esito, Optional.empty(), List.of(), BigDecimal.ZERO);
        return new RigaCruscotto(s, c, BigDecimal.ZERO, Optional.empty());
    }

    private final List<RigaCruscotto> righe = List.of(
            riga("1", "A", "2026-12-11", "500", "ZE3", EsitoCopertura.COPERTA),
            riga("2", "B", "2026-12-10", "800", "ZE3", EsitoCopertura.SCOPERTA),
            riga("3", "A", "2026-12-10", "300", null, EsitoCopertura.COPERTA),
            riga("4", "A", "2026-12-11", "200", "ZI3004", EsitoCopertura.ATTENZIONE_PIU_PARTITE));

    @Test
    void perDestinatarioSommaLeQuantitaEContaLeRigheNonCoperte() {
        List<Gruppo> g = Aggregazioni.perDestinatario(righe);

        assertEquals(2, g.size());
        assertEquals("Destinatario A", g.get(0).chiave());
        assertEquals(new BigDecimal("1000"), g.get(0).quantitaTotale());
        assertEquals(1, g.get(0).righeNonCoperte());
        assertEquals("3", g.get(0).righe().get(0).schedulazione().riferimento().ordine(), "prima la data piu' vicina");
    }

    @Test
    void perDestinatarioEDataSeparaLeDate() {
        List<Gruppo> g = Aggregazioni.perDestinatarioEData(righe);

        assertEquals(3, g.size());
        assertEquals("Destinatario A del 10/12/2026", g.get(0).chiave());
    }

    @Test
    void perItinerarioRaccoglieLeRigheSenzaItinerario() {
        List<Gruppo> g = Aggregazioni.perItinerario(righe);

        assertEquals(3, g.size());
        assertEquals(1, g.stream().filter(x -> x.chiave().equals("Itinerario (non indicato)")).count());
        assertEquals(new BigDecimal("1300"), g.stream().filter(x -> x.chiave().equals("Itinerario ZE3"))
                .findFirst().orElseThrow().quantitaTotale());
    }

    @Test
    void perZonaEDataUnGruppoPerGiornoInOgniZonaAnchePerDestinatariDiversi() {
        List<RigaCruscotto> r = List.of(
                riga("1", "A", "2026-12-10", "500", null, "ZI004", EsitoCopertura.COPERTA),
                riga("2", "B", "2026-12-10", "300", null, "ZI004", EsitoCopertura.PARZIALE),
                riga("3", "A", "2026-12-11", "200", null, "ZI004", EsitoCopertura.COPERTA),
                riga("4", "C", "2026-12-10", "100", null, "ZI008", EsitoCopertura.COPERTA));

        List<Gruppo> g = Aggregazioni.perZonaEData(r);

        assertEquals(3, g.size());
        assertEquals("Zona ZI004 del 10/12/2026", g.get(0).chiave());
        assertEquals(new BigDecimal("800"), g.get(0).quantitaTotale(), "destinatari A e B nello stesso camion");
        assertEquals(1, g.get(0).righeNonCoperte());
        assertEquals("Zona ZI008 del 10/12/2026", g.get(1).chiave());
        assertEquals("Zona ZI004 del 11/12/2026", g.get(2).chiave());
    }
}
