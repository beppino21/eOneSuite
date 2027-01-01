package it.eone.vendite.core;

import it.eone.connect.db.SimpleDataSource;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import it.eone.vendite.core.modello.StatoCarrello;
import it.eone.vendite.core.modello.StatoInvio;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.persistenza.JdbcArchivioVendite;
import it.eone.vendite.core.servizi.CarrelloService;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static it.eone.vendite.core.CalcoloConfezioneTest.bd;
import static it.eone.vendite.core.CalcoloConfezioneTest.uguale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Archivio Vendite su PostgreSQL (database eone_test, R10), con lo schema 0.1 e i permessi di
 * vendite_grants_app.sql. Si salta senza EONE_VENDITE_TEST_DB_URL / _USER / _PASSWD (utente: vendite_app).
 */
class JdbcArchivioVenditePostgresTest {

    static DataSource dataSource() {
        String url = System.getenv("EONE_VENDITE_TEST_DB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "database di prova non configurato");
        return new SimpleDataSource(url, System.getenv("EONE_VENDITE_TEST_DB_USER"),
                System.getenv("EONE_VENDITE_TEST_DB_PASSWD"));
    }

    @Test
    void carrelloRigheConfermaERichiesta() {
        JdbcArchivioVendite archivio = new JdbcArchivioVendite(dataSource());
        CarrelloService s = CarrelloServiceTest.servizio(archivio);
        Carrello c = s.nuovo("1000", "C1", "EUR", "mario");
        RigaCarrello scritta = s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE, bd("100"),
                VincoloConfezione.COLLI_INTERI);
        s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE, bd("12.5"), VincoloConfezione.LIBERO);

        Carrello letto = s.carrello(c.id());
        assertEquals(2, letto.righe().size());
        RigaCarrello r = letto.righe().get(0);
        assertEquals(scritta.numero(), r.numero());
        uguale("100.44", r.confezionata().quantita());
        uguale("93", r.confezionata().colli());
        uguale("1.08", r.confezione().quantitaPerCollo());
        assertEquals(Integer.valueOf(40), r.confezione().colliPerSupporto());
        assertEquals(3, r.prezzo().componenti().size());
        assertEquals("SCONTO_EXTRA", r.prezzo().componenti().get(2).codice());
        uguale("17.10", r.prezzo().nettoUnitario());
        uguale("1717.52", r.importo());

        s.rimuoviRiga(c.id(), 20);
        assertEquals(1, s.carrello(c.id()).righe().size());

        RichiestaInvio rich = s.conferma(c.id(), "mario");
        assertEquals(StatoCarrello.CONFERMATO, s.carrello(c.id()).stato());
        assertThrows(VenditeException.class, () -> s.conferma(c.id(), "mario"));
        assertThrows(VenditeException.class, () -> archivio.salvaBozza(new Carrello(c.id(), "1000", "C1", "EUR",
                "mario", Instant.now())));

        List<RichiestaInvio> dovute = archivio.daElaborare(CarrelloServiceTest.OROLOGIO.instant().plusSeconds(60), 1000);
        assertTrue(dovute.stream().anyMatch(x -> x.id().equals(rich.id())));

        Instant t = Instant.now();
        archivio.aggiorna(rich.con(StatoInvio.ALLINEATA, 0, t, "Ordine 1001: netto uguale", "1001", t), "1001");
        assertEquals("1001", s.carrello(c.id()).ordineErp());
        RichiestaInvio dopo = archivio.richieste(c.id()).get(0);
        assertEquals(StatoInvio.ALLINEATA, dopo.stato());
        assertEquals("1001", dopo.numeroErp());
        assertTrue(archivio.daElaborare(CarrelloServiceTest.OROLOGIO.instant().plusSeconds(60), 1000).stream()
                .noneMatch(x -> x.id().equals(rich.id())));
        assertNull(archivio.carrello("inesistente").orElse(null));
    }
}
