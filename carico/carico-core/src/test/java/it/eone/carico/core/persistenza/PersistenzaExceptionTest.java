package it.eone.carico.core.persistenza;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersistenzaExceptionTest {

    @Test
    void ilMessaggioPortaLaCausaEIlSuggerimentoPerLoSchemaNonAggiornato() {
        var e = new PersistenzaException("Lettura dei vettori fallita",
                new SQLException("ERROR: relation \"vettore\" does not exist\n  Position: 15", "42P01"));
        assertTrue(e.getMessage().startsWith("Lettura dei vettori fallita – ERROR: relation \"vettore\" does not exist"));
        assertTrue(e.getMessage().contains("eseguire gli script di migrazione"));
        assertEquals("Lettura dei vettori fallita", e.messaggioOperazione());
    }

    @Test
    void permessiEConnessioneHannoIlLoroSuggerimento() {
        assertTrue(new PersistenzaException("x", new SQLException("permission denied for table mezzo", "42501"))
                .getMessage().contains("carico_grants_app.sql"));
        assertTrue(new PersistenzaException("x", new RuntimeException(new SQLException("Connection refused", "08001")))
                .getMessage().contains("non raggiungibile"));
        assertEquals("x", new PersistenzaException("x", null).getMessage());
    }
}
