package it.eone.carico.ui.web;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigurazioneWebTest {

    private static Properties base() {
        Properties p = new Properties();
        p.setProperty("societa", "1000");
        p.setProperty("sap.sistema", "S4TEST");
        p.setProperty("db.url", "jdbc:postgresql://localhost:5432/eone");
        p.setProperty("db.utente", "carico_app");
        return p;
    }

    @Test
    void unaPasswordNelFileFermaLAvvio() {
        Properties p = base();
        p.setProperty("db.password", "x");
        assertThrows(IllegalStateException.class, () -> ConfigurazioneWeb.da(p));
    }

    @Test
    void senzaIdentityProviderESenzaSviluppoNonSiEntra() {
        var c = ConfigurazioneWeb.da(base());
        assertFalse(c.conOidc());
        assertFalse(c.conAccessoSviluppo());
        assertEquals(5, c.dbPool());
        assertEquals(null, c.oidcClient(), "senza indicazione si usa il nome della webapp (AvvioWebCarico)");
    }

    @Test
    void conLIdentityProviderLAccessoSenzaLoginEIgnorato() {
        Properties p = base();
        p.setProperty("accesso.sviluppo", "beppe");
        assertTrue(ConfigurazioneWeb.da(p).conAccessoSviluppo());

        p.setProperty("oidc.issuer", "http://localhost:8180/realms/eone");
        var c = ConfigurazioneWeb.da(p);
        assertTrue(c.conOidc());
        assertFalse(c.conAccessoSviluppo());
    }

    @Test
    void unParametroObbligatorioMancanteSiNomina() {
        Properties p = base();
        p.remove("db.url");
        var e = assertThrows(IllegalStateException.class, () -> ConfigurazioneWeb.da(p));
        assertEquals("Parametro di configurazione mancante: db.url", e.getMessage());
    }

    @Test
    void caricoManualeSoloPerGliUtentiIndicati() {
        Properties p = base();
        assertFalse(ConfigurazioneWeb.da(p).caricoManualeAmmesso("beppe"), "senza chiave nessuno");
        p.setProperty(ConfigurazioneWeb.CARICO_MANUALE, " Beppe , mario ");
        var c = ConfigurazioneWeb.da(p);
        assertTrue(c.caricoManualeAmmesso("beppe"));
        assertTrue(c.caricoManualeAmmesso("MARIO"));
        assertFalse(c.caricoManualeAmmesso("luca"));
        assertFalse(c.caricoManualeAmmesso(null));
        p.setProperty(ConfigurazioneWeb.CARICO_MANUALE, "*");
        assertTrue(ConfigurazioneWeb.da(p).caricoManualeAmmesso("luca"));
    }

    @Test
    void finestraETipiDOrdineDelCruscotto() {
        Properties p = base();
        var vuota = ConfigurazioneWeb.da(p);
        assertEquals(null, vuota.giorniPrima());
        assertTrue(vuota.tipiOrdine().isEmpty());
        p.setProperty(ConfigurazioneWeb.GIORNI_PRIMA, "60");
        p.setProperty(ConfigurazioneWeb.GIORNI_DOPO, "10");
        p.setProperty(ConfigurazioneWeb.TIPI_ORDINE, " or , ZOR ,");
        var c = ConfigurazioneWeb.da(p);
        assertEquals(Integer.valueOf(60), c.giorniPrima());
        assertEquals(Integer.valueOf(10), c.giorniDopo());
        assertEquals(java.util.Set.of("OR", "ZOR"), c.tipiOrdine());
        p.setProperty(ConfigurazioneWeb.GIORNI_PRIMA, "-1");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ConfigurazioneWeb.da(p).giorniPrima());
    }
}
