package it.eone.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityHeadersFilterTest {

    @Test
    void leOriginiNonValideSiScartano() {
        assertEquals("http://localhost:51000 https://a.b.it",
                SecurityHeadersFilter.origins("http://localhost:51000, javascript:alert(1) https://a.b.it ftp://x"));
        assertEquals("", SecurityHeadersFilter.origins(null));
    }

    @Test
    void leImpostazioniSiLegonoConIlPrefissoDellaWebapp() {
        SecurityHeadersFilter f = new SecurityHeadersFilter();
        Map<String, String> env = Map.of("CARICO_WEB_FRAME_ALLOWED", "http://localhost:51000",
                "EWF_SECURITY_HEADERS", "false");
        f.configura("CARICO_WEB", env::get);
        assertTrue(f.abilitato(), "l'impostazione di un'altra webapp non conta");
        assertEquals("http://localhost:51000", f.frameAllowed());

        f.configura("EWF", env::get);
        assertFalse(f.abilitato());
    }

    @Test
    void ilTestoNellaPaginaDiErroreVieneNeutralizzato() {
        assertEquals("&lt;b&gt; &amp; &quot;", OidcServlet.esc("<b> & \""));
    }
}
