package it.eone.anagrafiche.imballi;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stesse prove del servizio sull'archivio PostgreSQL (database eone_test, R10). Si salta senza
 * EONE_CARICO_TEST_DB_URL / _USER / _PASSWD (l'utente e' un ruolo applicativo, es. carico_app).
 */
class JdbcImballiPostgresTest {

    static DataSource dataSource() {
        String url = System.getenv("EONE_CARICO_TEST_DB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "database di prova non configurato");
        String u = System.getenv("EONE_CARICO_TEST_DB_USER"), p = System.getenv("EONE_CARICO_TEST_DB_PASSWD");
        return new DataSource() {
            @Override public Connection getConnection() throws SQLException { return DriverManager.getConnection(url, u, p); }
            @Override public Connection getConnection(String a, String b) throws SQLException { return DriverManager.getConnection(url, a, b); }
            @Override public PrintWriter getLogWriter() { return null; }
            @Override public void setLogWriter(PrintWriter out) { }
            @Override public void setLoginTimeout(int seconds) { }
            @Override public int getLoginTimeout() { return 0; }
            @Override public Logger getParentLogger() { return null; }
            @Override public <T> T unwrap(Class<T> iface) { return null; }
            @Override public boolean isWrapperFor(Class<?> iface) { return false; }
        };
    }

    @Test
    void ricercaEManutenzioneSulDatabase() throws Exception {
        DataSource ds = dataSource();
        String soc = "T" + (System.nanoTime() % 100000000);
        JdbcImballi archivio = new JdbcImballi(ds);
        ImballiService s = ImballiServiceTest.conDatiPer(archivio, soc);
        try {
            assertEquals(Livello.CLIENTE_MATERIALE, ((Risoluzione.Trovata) s.risolvi(soc, "1000099", "A62915", "PLAST")).livello());
            assertEquals(Livello.MATERIALE, ((Risoluzione.Trovata) s.risolvi(soc, "1000076", "A62915", "PLAST")).livello());
            assertEquals(Livello.CLIENTE_GRUPPO, ((Risoluzione.Trovata) s.risolvi(soc, "1000076", "A99999", "PLAST")).livello());
            assertEquals(Livello.GRUPPO, ((Risoluzione.Trovata) s.risolvi(soc, "1", "A99999", "PLAST")).livello());
            assertInstanceOf(Risoluzione.Mancante.class, s.risolvi(soc, "1", "A99999", "ALTRO"));

            var sup = archivio.supporto(soc, "EPAL").orElseThrow();
            assertEquals(Integer.valueOf(120), sup.lunghezzaCm());
            var sfusa = archivio.regole(soc).stream().filter(r -> r.sfusa()).findFirst().orElseThrow();
            assertEquals("corriere, sfusi", sfusa.nota());
            archivio.salva(soc, new RegolaImballo(sfusa.id(), sfusa.cliente(), sfusa.materiale(), null, "SACCO25",
                    new BigDecimal("20"), "EPAL", 50, null, true));
            assertEquals(0, new BigDecimal("20").compareTo(archivio.regole(soc).stream()
                    .filter(r -> r.id().equals(sfusa.id())).findFirst().orElseThrow().quantitaPerCollo()));

            var e = assertThrows(ImballiException.class, () -> archivio.salva(soc,
                    new RegolaImballo(null, null, "A62915", null, "BIGBAG", BigDecimal.TEN, null, null, null, true)));
            assertTrue(e.getMessage().contains("Esiste gia'"), e.getMessage());
            assertThrows(ImballiException.class, () -> archivio.eliminaCollo(soc, "SACCO25"));
        } finally {
            for (var r : archivio.regole(soc)) archivio.eliminaRegola(soc, r.id());
            for (var c : archivio.colli(soc)) archivio.eliminaCollo(soc, c.codice());
            for (var x : archivio.supporti(soc)) archivio.eliminaSupporto(soc, x.codice());
        }
        assertTrue(archivio.colli(soc).isEmpty());
    }
}
