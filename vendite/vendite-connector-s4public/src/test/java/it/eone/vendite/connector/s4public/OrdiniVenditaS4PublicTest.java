package it.eone.vendite.connector.s4public;

import it.eone.connect.json.Json;
import it.eone.connector.s4public.RecordedTransport;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.Transport;
import it.eone.vendite.core.porte.EsitoScrittura;
import it.eone.vendite.core.porte.LetturaOrdine;
import it.eone.vendite.core.porte.OrdineDaCreare;
import it.eone.vendite.core.porte.Ricerca;
import it.eone.vendite.core.prezzi.ComponentePrezzo;
import it.eone.vendite.core.prezzi.TipoComponente;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrdiniVenditaS4PublicTest {

    static Properties base() {
        Properties p = new Properties();
        p.setProperty("vendite.s4.tipoOrdine", "TA");
        p.setProperty("vendite.s4.organizzazione", "1710");
        p.setProperty("vendite.s4.canale", "10");
        p.setProperty("vendite.s4.settore", "00");
        p.setProperty("vendite.s4.campoIdEsterno", "YY1_IdCarrello_SDH");
        p.setProperty("vendite.s4.strategia", "COMPONENTI");
        p.setProperty("vendite.s4.condizione.BASE", "PMP0");
        p.setProperty("vendite.s4.condizione.SCONTO1", "ZS01");
        p.setProperty("vendite.s4.condizione.TRASPORTO", "ZTRA");
        return p;
    }

    static OrdineDaCreare ordine() {
        List<ComponentePrezzo> c = List.of(
                new ComponentePrezzo("BASE", TipoComponente.PREZZO, new BigDecimal("12.50"), new BigDecimal("12.50"), "Listino"),
                new ComponentePrezzo("SCONTO1", TipoComponente.PERCENTUALE, new BigDecimal("-10"), new BigDecimal("-1.25"), "Sconto"),
                new ComponentePrezzo("TRASPORTO", TipoComponente.IMPORTO, new BigDecimal("0.30"), new BigDecimal("0.30"), "Trasporto"));
        return new OrdineDaCreare("c0ffee00-0000-0000-0000-000000000001", "1710", "17100001", "EUR", List.of(
                new OrdineDaCreare.Posizione(10, "TG11", new BigDecimal("10.000"), "PC", c, new BigDecimal("11.5500"))));
    }

    private static OrdiniVenditaS4Public connettore(RecordedTransport t, Properties p) {
        return new OrdiniVenditaS4Public(new S4System("TEST", "https://x", t), ConfigurazioneS4Vendite.da(p));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> corpoInviato(RecordedTransport t) {
        Transport.Request post = t.received().stream().filter(r -> r.method().equals("POST")).findFirst().orElseThrow();
        return (Map<String, Object>) Json.parse(post.body());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> results(Object o) {
        return (List<Map<String, Object>>) ((Map<String, Object>) o).get("results");
    }

    @Test
    void creaConComponentiMappatiInCondizioniManuali() {
        RecordedTransport t = new RecordedTransport().csrf("tok")
                .on("POST", "A_SalesOrder", 201, "{\"d\":{\"SalesOrder\":\"4711\"}}");
        EsitoScrittura e = connettore(t, base()).crea(ordine());
        assertEquals(new EsitoScrittura.Fatto("4711"), e);

        Map<String, Object> c = corpoInviato(t);
        assertEquals("TA", c.get("SalesOrderType"));
        assertEquals("17100001", c.get("SoldToParty"));
        assertEquals("C0FFEE00-0000-0000-0000-000000000001", c.get("YY1_IdCarrello_SDH"));
        Map<String, Object> pos = results(c.get("to_Item")).get(0);
        assertEquals("10", pos.get("SalesOrderItem"));
        assertEquals("10.000", pos.get("RequestedQuantity"));
        assertEquals("PC", pos.get("RequestedQuantityUnit"));
        List<Map<String, Object>> cond = results(pos.get("to_PricingElement"));
        assertEquals(3, cond.size());
        assertEquals(Map.of("ConditionType", "PMP0", "ConditionRateValue", "12.50", "ConditionCurrency", "EUR"), cond.get(0));
        assertEquals(Map.of("ConditionType", "ZS01", "ConditionRateValue", "-10"), cond.get(1));
        assertEquals(Map.of("ConditionType", "ZTRA", "ConditionRateValue", "0.30", "ConditionCurrency", "EUR"), cond.get(2));
    }

    @Test
    void nettoETesto() {
        Properties p = base();
        p.setProperty("vendite.s4.strategia", "NETTO_TESTO");
        p.setProperty("vendite.s4.condizioneNetto", "PMP0");
        p.setProperty("vendite.s4.testo.id", "0001");
        RecordedTransport t = new RecordedTransport().csrf("tok")
                .on("POST", "A_SalesOrder", 201, "{\"d\":{\"SalesOrder\":\"4712\"}}");
        connettore(t, p).crea(ordine());

        Map<String, Object> pos = results(corpoInviato(t).get("to_Item")).get(0);
        assertEquals(List.of(Map.of("ConditionType", "PMP0", "ConditionRateValue", "11.5500", "ConditionCurrency", "EUR")),
                results(pos.get("to_PricingElement")));
        Map<String, Object> testo = results(pos.get("to_Text")).get(0);
        assertEquals("IT", testo.get("Language"));
        assertEquals("Listino 12.50; Sconto -10%; Trasporto 0.30; netto 11.5500", testo.get("LongText"));
    }

    @Test
    void componenteSenzaCondizioneERespintoSenzaChiamareSap() {
        Properties p = base();
        p.remove("vendite.s4.condizione.TRASPORTO");
        RecordedTransport t = new RecordedTransport().csrf("tok");
        EsitoScrittura e = connettore(t, p).crea(ordine());
        assertTrue(((EsitoScrittura.Respinto) e).motivo().contains("vendite.s4.condizione.TRASPORTO"));
        assertTrue(t.received().isEmpty());
    }

    @Test
    void rifiutoDiSapERespinto() {
        RecordedTransport t = new RecordedTransport().csrf("tok").on("POST", "A_SalesOrder", 400,
                "{\"error\":{\"code\":\"V1/320\",\"message\":{\"lang\":\"it\",\"value\":\"Cliente 17100001 non definito\"}}}");
        EsitoScrittura e = connettore(t, base()).crea(ordine());
        assertTrue(((EsitoScrittura.Respinto) e).motivo().contains("Cliente 17100001 non definito"));
    }

    @Test
    void reteCadutaOErroreDelServizioSonoIncerti() {
        RecordedTransport rete = new RecordedTransport().csrf("tok").networkErrorOn("POST", "A_SalesOrder");
        assertInstanceOf(EsitoScrittura.Incerto.class, connettore(rete, base()).crea(ordine()));
        RecordedTransport errore = new RecordedTransport().csrf("tok").on("POST", "A_SalesOrder", 500, "{}");
        assertInstanceOf(EsitoScrittura.Incerto.class, connettore(errore, base()).crea(ordine()));
    }

    @Test
    void rispostaSenzaNumeroEIncerta() {
        RecordedTransport t = new RecordedTransport().csrf("tok").on("POST", "A_SalesOrder", 201, "");
        assertInstanceOf(EsitoScrittura.Incerto.class, connettore(t, base()).crea(ordine()));
    }

    @Test
    void ricercaPerIdEsterno() {
        String id = "c0ffee00-0000-0000-0000-000000000001";
        RecordedTransport nessuno = new RecordedTransport().on("GET", "A_SalesOrder?", 200, "{\"d\":{\"results\":[]}}");
        assertEquals(new Ricerca.NonTrovato(), connettore(nessuno, base()).cercaPerIdEsterno("1710", id));
        assertTrue(nessuno.received().get(0).url().contains("YY1_IdCarrello_SDH%20eq%20%27" + id.toUpperCase() + "%27"));

        RecordedTransport uno = new RecordedTransport().on("GET", "A_SalesOrder?", 200,
                "{\"d\":{\"results\":[{\"SalesOrder\":\"4711\"}]}}");
        assertEquals(new Ricerca.Trovato("4711"), connettore(uno, base()).cercaPerIdEsterno("1710", id));

        RecordedTransport due = new RecordedTransport().on("GET", "A_SalesOrder?", 200,
                "{\"d\":{\"results\":[{\"SalesOrder\":\"4711\"},{\"SalesOrder\":\"4712\"}]}}");
        assertTrue(((Ricerca.Incerta) connettore(due, base()).cercaPerIdEsterno("1710", id)).motivo().contains("duplicato"));

        RecordedTransport giu = new RecordedTransport().networkErrorOn("GET", "A_SalesOrder?");
        assertInstanceOf(Ricerca.Incerta.class, connettore(giu, base()).cercaPerIdEsterno("1710", id));
    }

    @Test
    void configurazioneIncompletaONonValida() {
        Properties senzaCampo = base();
        senzaCampo.remove("vendite.s4.campoIdEsterno");
        assertThrows(IllegalArgumentException.class, () -> ConfigurazioneS4Vendite.da(senzaCampo));
        Properties iniezione = base();
        iniezione.setProperty("vendite.s4.campoIdEsterno", "X eq 'a' or Y");
        assertThrows(IllegalArgumentException.class, () -> ConfigurazioneS4Vendite.da(iniezione));
        Properties nettoSenzaCondizione = base();
        nettoSenzaCondizione.setProperty("vendite.s4.strategia", "NETTO_TESTO");
        assertThrows(IllegalArgumentException.class, () -> ConfigurazioneS4Vendite.da(nettoSenzaCondizione));
    }

    @Test
    void letturaDelNettoPerPosizione() {
        // risposta dell'ordine 727 del tenant di test (spike 4)
        RecordedTransport t = new RecordedTransport().on("GET", "A_SalesOrderItem?", 200,
                "{\"d\":{\"results\":[{\"SalesOrderItem\":\"10\",\"NetAmount\":\"13558.57\",\"TransactionCurrency\":\"EUR\"}]}}");
        LetturaOrdine l = connettore(t, base()).leggi("1710", "727");
        assertEquals(new LetturaOrdine.Letto(List.of(new LetturaOrdine.PosizioneLetta(10, new BigDecimal("13558.57"), "EUR"))), l);
        assertTrue(t.received().get(0).url().contains("SalesOrder%20eq%20%27727%27"));

        RecordedTransport vuoto = new RecordedTransport().on("GET", "A_SalesOrderItem?", 200, "{\"d\":{\"results\":[]}}");
        assertInstanceOf(LetturaOrdine.NonLetto.class, connettore(vuoto, base()).leggi("1710", "999"));
        RecordedTransport giu = new RecordedTransport().networkErrorOn("GET", "A_SalesOrderItem?");
        assertInstanceOf(LetturaOrdine.NonLetto.class, connettore(giu, base()).leggi("1710", "727"));
    }
}
