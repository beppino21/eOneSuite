package it.eone.vendite.ui;

import it.eone.vendite.connector.fake.MaterialiFinti;
import it.eone.vendite.connector.fake.OrdiniVenditaFinto;
import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.servizi.CarrelloService;
import it.eone.vendite.core.servizi.InvioErpService;
import it.eone.vendite.core.standard.ListiniInMemoria;
import it.eone.vendite.core.standard.PassiListino;
import it.eone.vendite.ui.web.ConfigurazioneWebVendite;
import it.eone.vendite.ui.web.DatiProvvisori;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelliTest {

    final Clock orologio = Clock.fixed(Instant.parse("2027-01-15T09:00:00Z"), ZoneOffset.UTC);
    final ArchivioVendite archivio = ArchivioVendite.inMemoria();
    final OrdiniVenditaFinto erp = new OrdiniVenditaFinto();
    final AtomicInteger inviiChiesti = new AtomicInteger();
    final CarrelloService carrelli = new CarrelloService(archivio, MaterialiFinti.esempio(),
            (societa, cliente, m) -> Optional.empty(),
            PassiListino.motore(new ListiniInMemoria()
                    .prezzo("1000", "GRANULO-PE", "EUR", new BigDecimal("12.50"), null, null)
                    .sconto("1000", "C1", null, "SCONTO1", new BigDecimal("10"), "Sconto cliente", null, null)
                    .sconto("1000", "C1", null, "SCONTO2", new BigDecimal("5"), "Sconto extra", null, null)),
            orologio);
    final VenditeUi.Installazione inst = new VenditeUi.Installazione(carrelli, archivio, "1000", "EUR",
            VincoloConfezione.LIBERO, "ERP finto", () -> { }, () -> "mario", inviiChiesti::incrementAndGet);
    final InvioErpService invio = new InvioErpService(archivio, erp, orologio);

    @Test
    void nuovoOrdineDallaRigaAllaConferma() {
        NuovoOrdineModello m = new NuovoOrdineModello(inst);
        m.setCliente("c1");
        m.setMateriale("granulo-pe");
        m.setQuantita("1.234");   // senza virgola il punto e' il decimale: 1,234 kg
        m.aggiungi();
        assertTrue(m.isConCarrello());
        assertFalse(m.isClienteModificabile());
        m.setCliente("ALTRO");
        assertEquals("c1", m.getCliente(), "il cliente non cambia dopo la prima riga");
        m.setMateriale("GRANULO-PE");
        m.setQuantita("1.234,5");
        m.aggiungi();
        List<NuovoOrdineModello.RigaVista> righe = m.righe();
        assertEquals(2, righe.size());
        assertEquals("1.234,5 KG", righe.get(1).richiesta());
        assertEquals("10,6875", righe.get(1).nettoUnitario());
        // 12,50 x 1234,5 = 15431,25; -10% -1543,13 -> 13888,12; -5% -694,41 -> 13193,71
        assertEquals("13.193,71", righe.get(1).importo());
        assertEquals("Prezzo della riga 20", m.getTitoloDerivazione());
        assertEquals(List.of("Prezzo di listino", "Sconto cliente", "Sconto extra"),
                m.derivazione().stream().map(NuovoOrdineModello.PassoVista::descrizione).toList());
        assertEquals("-10%", m.derivazione().get(1).valore());

        m.conferma();
        assertEquals(1, inviiChiesti.get(), "la conferma chiede l'invio subito");
        assertFalse(m.isConCarrello(), "la pagina riparte da un ordine vuoto");

        OrdiniModello o = new OrdiniModello(inst);
        o.carica();
        assertEquals(1, o.voci().size());
        assertEquals("Da inviare", o.voci().get(0).stato());
        invio.elabora(10);
        o.carica();
        OrdiniModello.Voce v = o.voci().get(0);
        assertEquals("Creato nell'ERP", v.stato());
        assertEquals("1001", v.numeroErp());
        assertEquals("C1", v.cliente());
        assertFalse(v.daGuardare());
    }

    @Test
    void erroriLeggibili() {
        NuovoOrdineModello m = new NuovoOrdineModello(inst);
        assertEquals("Indicare il cliente", assertThrows(VenditeException.class, m::aggiungi).getMessage());
        m.setCliente("C1");
        m.setMateriale("GRANULO-PE");
        m.setQuantita("tanti");
        assertTrue(assertThrows(VenditeException.class, m::aggiungi).getMessage().startsWith("Quantita' non valida"));
        m.setQuantita("10");
        m.setMateriale("NON-ESISTE");
        assertTrue(assertThrows(VenditeException.class, m::aggiungi).getMessage().contains("inesistente"));
        assertEquals("Nessuna riga da confermare", assertThrows(VenditeException.class, m::conferma).getMessage());
    }

    @Test
    void prezzoDiversoDaGuardare() {
        erp.cambiaNetto(erp.prossimoNumero(), 10, BigDecimal.ZERO);
        NuovoOrdineModello m = new NuovoOrdineModello(inst);
        m.setCliente("C1");
        m.setMateriale("GRANULO-PE");
        m.setQuantita("100");
        m.aggiungi();
        m.conferma();
        invio.elabora(10);
        OrdiniModello o = new OrdiniModello(inst);
        o.setSoloDaGuardare(true);
        o.carica();
        assertEquals(1, o.voci().size());
        assertEquals("Prezzo diverso nell'ERP", o.voci().get(0).stato());
        assertTrue(o.voci().get(0).esito().contains("ERP 0"));
        assertEquals("1 ordini, 1 da guardare", o.getRiepilogo());
    }

    @Test
    void configurazioneEDatiProvvisori() {
        Properties p = new Properties();
        p.setProperty("societa", "VD01");
        p.setProperty("db.url", "jdbc:postgresql://localhost/eone");
        p.setProperty("db.utente", "vendite_app");
        p.setProperty("accesso.sviluppo", "beppe");
        p.setProperty("materiale.a62915", "Granulo;kg;PLASTICA;1");
        p.setProperty("listino.prezzo.A62915", "12.50");
        p.setProperty("listino.sconto.1", "SCONTO1;1000056;*;10;Sconto cliente");
        ConfigurazioneWebVendite c = ConfigurazioneWebVendite.da(p);
        assertTrue(c.erpFinto());
        assertEquals("EUR", c.valuta());
        assertEquals(VincoloConfezione.COLLI_INTERI, c.vincoloPredefinito());
        assertTrue(c.conAccessoSviluppo());
        var mat = DatiProvvisori.materiali(p).orElseThrow().materiale("VD01", "a62915").orElseThrow();
        assertEquals("KG", mat.unitaBase());
        ListiniInMemoria l = DatiProvvisori.listini(p, "VD01", "EUR", new ListiniInMemoria());
        assertEquals(new BigDecimal("12.50"), l.prezzoBase("VD01", "A62915", "EUR", java.time.LocalDate.now()).orElseThrow());
        assertEquals(1, l.sconti("VD01", "1000056", "A62915", java.time.LocalDate.now()).size());
        assertEquals(0, l.sconti("VD01", "ALTRO", "A62915", java.time.LocalDate.now()).size());

        p.setProperty("erp", "s4");
        assertThrows(IllegalStateException.class, () -> ConfigurazioneWebVendite.da(p), "s4 senza sap.sistema");
        p.setProperty("db.password", "x");
        assertThrows(IllegalStateException.class, () -> ConfigurazioneWebVendite.da(p));
    }

    @Test
    void formati() {
        assertEquals("13.558,57", Formati.importo(new BigDecimal("13558.57")));
        assertEquals("1.234", Formati.numero(new BigDecimal("1234.000")));
        assertEquals(new BigDecimal("1234.5"), Formati.leggi("1.234,5"));
        assertEquals(new BigDecimal("12.5"), Formati.leggi("12.5"));
    }
}
