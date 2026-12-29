package it.eone.carico.ui;

import it.eone.anagrafiche.imballi.ImballiException;
import it.eone.anagrafiche.imballi.ImballiRepository;
import it.eone.anagrafiche.imballi.ImballiService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ImballiModelloTest {

    private final ImballiService servizio = new ImballiService(ImballiRepository.inMemoria());
    private final ImballiModello m = new ImballiModello(servizio, Map.of("A100", "PLAST")::get, "1000");

    private void caricaColloESupporto() {
        m.setVista(ImballiModello.Vista.COLLI);
        m.setCodice("sac25"); m.setDescrizione("Sacco 25 kg"); m.setTara("0,15");
        assertEquals("Collo SAC25 salvato", m.salva());
        m.setVista(ImballiModello.Vista.SUPPORTI);
        m.setCodice("EPAL"); m.setTara("25"); m.setLunghezza("120"); m.setLarghezza("80");
        m.salva();
        assertEquals("120", m.getLunghezza());
        m.setVista(ImballiModello.Vista.REGOLE);
    }

    @Test
    void schedaDaTestoConVirgolaDecimale() {
        caricaColloESupporto();
        m.setGruppo("plast"); m.setCollo("SAC25"); m.setQuantitaPerCollo("25"); m.setSupporto("EPAL"); m.setColliPerSupporto("40");
        assertEquals("Regola salvata (gruppo merci)", m.salva());
        assertEquals(1, m.regole().size());
        assertFalse(m.isNuovo(), "dopo il salvataggio la scheda resta sulla regola");

        m.setFiltro("plas");
        assertEquals(1, m.regole().size());
        m.setFiltro("nulla");
        assertTrue(m.regole().isEmpty());
    }

    @Test
    void provaLeggeIlGruppoMerciDallErp() {
        caricaColloESupporto();
        m.setGruppo("PLAST"); m.setCollo("SAC25"); m.setQuantitaPerCollo("25"); m.setSupporto(""); m.salva();

        m.setProvaMateriale("A100");
        m.prova();
        assertTrue(m.getEsitoProva().startsWith("Vince la regola gruppo merci (gruppo merci PLAST letto dall'ERP)"), m.getEsitoProva());
        assertTrue(m.getEsitoProva().contains("colli sfusi"), m.getEsitoProva());

        m.setProvaMateriale("B200");
        m.prova();
        assertTrue(m.getEsitoProva().startsWith("Nessun imballo"), m.getEsitoProva());
    }

    @Test
    void numeriNonValidiEQuantitaObbligatoria() {
        caricaColloESupporto();
        m.setMateriale("A100"); m.setCollo("SAC25");
        assertThrows(ImballiException.class, m::salva, "quantita' per collo mancante");
        m.setQuantitaPerCollo("venti");
        ImballiException e = assertThrows(ImballiException.class, m::salva);
        assertTrue(e.getMessage().startsWith("Quantita' per collo"));
    }

    @Test
    void cambiareVistaSvuotaLaScheda() {
        caricaColloESupporto();
        m.setCliente("10001");
        m.setVista(ImballiModello.Vista.COLLI);
        m.setVista(ImballiModello.Vista.REGOLE);
        assertEquals("", m.getCliente());
        assertTrue(m.isNuovo());
    }
}
