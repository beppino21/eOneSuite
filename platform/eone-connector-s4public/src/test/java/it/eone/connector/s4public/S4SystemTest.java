package it.eone.connector.s4public;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class S4SystemTest {

    private static final String FO = "/sap/opu/odata4/sap/api_freightorder/srvd_a2x/sap/freightorder/0001/";
    private static final String DLV = "/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002/";

    // ------------------------------------------------------------------ letture

    @Test
    void letturaV4ConEtagEDecimali() {
        RecordedTransport t = new RecordedTransport().on("GET", "FreightOrder(", 200,
                "{\"@odata.etag\":\"W/\\\"20261203\\\"\",\"TransportationOrder\":\"6100000001\","
                        + "\"TranspOrdGrossWeight\":780000.0000000195}");
        S4System s4 = new S4System("TEST", "https://x/", t);

        S4System.Entity e = s4.read(FO + "FreightOrder(abc)");
        assertEquals("W/\"20261203\"", e.etag());
        assertEquals("6100000001", S4System.text(e.data(), "TransportationOrder"));
        assertEquals(new BigDecimal("780000.000"), S4System.decimal(e.data().get("TranspOrdGrossWeight"), 3));
        assertEquals("https://x" + FO + "FreightOrder(abc)", t.received().get(0).url());
    }

    @Test
    void collezioneV2EV4() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder", 200, "{\"d\":{\"results\":[{\"SalesOrder\":\"625\"},{\"SalesOrder\":\"626\"}]}}")
                .on("GET", "FreightUnit", 200, "{\"value\":[{\"TransportationOrder\":\"1\"}]}");
        S4System s4 = new S4System("TEST", "https://x", t);

        assertEquals(2, s4.getCollection("/sap/opu/odata/sap/API_SALES_ORDER_SRV/A_SalesOrder").size());
        assertEquals(1, s4.getCollection("/sap/opu/odata4/sap/api_freightunit/srvd_a2x/sap/freightunit/0001/FreightUnit").size());
    }

    /** Paginazione lato server: si seguono __next (V2, assoluto) e @odata.nextLink (V4, relativo). */
    @Test
    void collezioneSegueLePagineSuccessive() {
        String so = "/sap/opu/odata/sap/API_SALES_ORDER_SRV/";
        String fu = "/sap/opu/odata4/sap/api_freightunit/srvd_a2x/sap/freightunit/0001/";
        RecordedTransport t = new RecordedTransport()
                .on("GET", "skiptoken=2", 200, "{\"d\":{\"results\":[{\"SalesOrder\":\"627\"}]}}")
                .on("GET", "A_SalesOrder?$format=json", 200, "{\"d\":{\"results\":[{\"SalesOrder\":\"625\"},{\"SalesOrder\":\"626\"}],"
                        + "\"__next\":\"https://x" + so + "A_SalesOrder?$skiptoken=2\"}}")
                .on("GET", "skiptoken=B", 200, "{\"value\":[{\"TransportationOrder\":\"2\"}]}")
                .on("GET", "FreightUnit?$top", 200, "{\"value\":[{\"TransportationOrder\":\"1\"}],"
                        + "\"@odata.nextLink\":\"FreightUnit?$top=1&$skiptoken=B\"}");
        S4System s4 = new S4System("TEST", "https://x", t);

        assertEquals(3, s4.getCollection(so + "A_SalesOrder?$format=json").size());
        assertEquals("https://x" + so + "A_SalesOrder?$skiptoken=2&$format=json", t.received().get(1).url());
        assertEquals(2, s4.getCollection(fu + "FreightUnit?$top=1").size());
        assertEquals("https://x" + fu + "FreightUnit?$top=1&$skiptoken=B&$format=json", t.received().get(3).url());
    }

    @Test
    void decimaleV2InStringa() {
        assertEquals(new BigDecimal("1200.000"), S4System.decimal("1200.000"));
        assertNull(S4System.decimal(""));
        assertNull(S4System.decimal(null));
    }

    @Test
    void notFoundDistintoDaErroreDiCollegamento() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "('999')", 404, "{\"error\":{\"code\":\"NF\",\"message\":\"non esiste\"}}");
        S4System s4 = new S4System("TEST", "https://x", t);
        S4Exception e = assertThrows(S4Exception.class, () -> s4.getJson(FO + "X('999')"));
        assertTrue(e.notFound());
        assertTrue(e.getMessage().contains("non esiste"));
    }

    @Test
    void erroreV2Leggibile() {
        assertEquals("/IWBEP/CM_MGW_RT/020 Property 'tara' not found",
                S4System.odataError("{\"error\":{\"code\":\"/IWBEP/CM_MGW_RT/020\","
                        + "\"message\":{\"lang\":\"it\",\"value\":\"Property 'tara' not found\"}}}"));
    }

    @Test
    void reteGiuInLetturaEUnreachable() {
        RecordedTransport t = new RecordedTransport().networkErrorOn("GET", "X");
        S4Exception e = assertThrows(S4Exception.class, () -> new S4System("TEST", "https://x", t).getJson("/X"));
        assertEquals(S4Exception.Kind.UNREACHABLE, e.kind());
    }

    // ------------------------------------------------------------------ scritture

    @Test
    void patchConCsrfEIfMatch() {
        RecordedTransport t = new RecordedTransport().csrf("tok-1")
                .on("PATCH", "FreightOrderItem(", 200, "{\"TranspOrdItemGrossWeight\":1150}", Map.of("ETag", "W/\"2\""));
        S4System s4 = new S4System("TEST", "https://x", t);

        WriteResult r = s4.patch(FO + "FreightOrderItem(1)", "W/\"1\"",
                Map.of("TranspOrdItemGrossWeight", new BigDecimal("1150.000")));

        assertTrue(r.done());
        assertEquals("W/\"2\"", r.etag());
        List<Transport.Request> rq = t.received();
        assertEquals("GET", rq.get(0).method());
        assertEquals("https://x" + FO, rq.get(0).url());            // token chiesto alla radice del servizio
        Transport.Request patch = rq.get(1);
        assertEquals("tok-1", patch.headers().get("x-csrf-token"));
        assertEquals("W/\"1\"", patch.headers().get("If-Match"));
        assertEquals("{\"TranspOrdItemGrossWeight\":1150.000}", patch.body());
    }

    @Test
    void tokenRiusatoPerLoStessoServizio() {
        RecordedTransport t = new RecordedTransport().csrf("tok-1").on("POST", "PostGoodsIssue", 200, "{}");
        S4System s4 = new S4System("TEST", "https://x", t);
        s4.action(DLV + "PostGoodsIssue?DeliveryDocument='80000001'", null, null);
        s4.action(DLV + "PostGoodsIssue?DeliveryDocument='80000002'", null, null);
        assertEquals(3, t.received().size());                       // 1 fetch + 2 POST
        assertEquals("https://x" + DLV, t.received().get(0).url());
    }

    @Test
    void tokenScadutoRinnovatoUnaVolta() {
        RecordedTransport t = new RecordedTransport().csrf("tok-1")
                .on("POST", "A_OutbDeliveryHeader", 403, "", Map.of("x-csrf-token", "Required"));
        S4System s4 = new S4System("TEST", "https://x", t);
        WriteResult r = s4.post(DLV + "A_OutbDeliveryHeader", Map.of());
        assertEquals(WriteResult.Outcome.REJECTED, r.outcome());
        // fetch, POST, nuovo fetch, POST
        assertEquals(4, t.received().size());
    }

    @Test
    void quattrocentoERespintoConMessaggio() {
        RecordedTransport t = new RecordedTransport().csrf("t")
                .on("POST", "A_OutbDeliveryHeader", 400, "{\"error\":{\"code\":\"VL\",\"message\":\"Posizione bloccata\"}}");
        WriteResult r = new S4System("TEST", "https://x", t).post(DLV + "A_OutbDeliveryHeader", Map.of("a", 1));
        assertEquals(WriteResult.Outcome.REJECTED, r.outcome());
        assertTrue(r.message().contains("Posizione bloccata"));
        assertFalse(r.conflict());
    }

    @Test
    void quattrocentododiciEConflitto() {
        RecordedTransport t = new RecordedTransport().csrf("t").on("PATCH", "X(1)", 412, "");
        WriteResult r = new S4System("TEST", "https://x", t).patch("/sap/opu/odata4/sap/s/srvd_a2x/sap/s/0001/X(1)", "W/\"1\"", Map.of());
        assertTrue(r.conflict());
    }

    @Test
    void reteGiuDuranteLaScritturaEIncerto() {
        RecordedTransport t = new RecordedTransport().csrf("t").networkErrorOn("POST", "A_OutbDeliveryHeader");
        WriteResult r = new S4System("TEST", "https://x", t).post(DLV + "A_OutbDeliveryHeader", Map.of());
        assertEquals(WriteResult.Outcome.UNCERTAIN, r.outcome());
    }

    @Test
    void cinquecentoEIncerto() {
        RecordedTransport t = new RecordedTransport().csrf("t").on("POST", "A_OutbDeliveryHeader", 504, "Gateway timeout");
        WriteResult r = new S4System("TEST", "https://x", t).post(DLV + "A_OutbDeliveryHeader", Map.of());
        assertEquals(WriteResult.Outcome.UNCERTAIN, r.outcome());
    }

    @Test
    void patchSenzaEtagNonPermessa() {
        S4System s4 = new S4System("TEST", "https://x", new RecordedTransport());
        assertThrows(NullPointerException.class, () -> s4.patch("/X(1)", null, Map.of()));
    }

    // ------------------------------------------------------------------ configurazione e utilita'

    @Test
    void radiceDelServizio() {
        assertEquals(FO, S4System.serviceRoot(FO + "FreightOrder(abc)/com.sap.x.CreateFreightOrder?$x=1"));
        assertEquals(DLV, S4System.serviceRoot(DLV + "PostGoodsIssue?DeliveryDocument='1'"));
        assertEquals("/sap/opu/odata/sap/API_SALES_ORDER_SRV/",
                S4System.serviceRoot("/sap/opu/odata/sap/API_SALES_ORDER_SRV/A_SalesOrder('1')"));
        assertEquals("/sap/opu/odata/sap/YY1_IMBALLO_CDS/", S4System.serviceRoot("/sap/opu/odata/sap/YY1_IMBALLO_CDS/YY1_IMBALLO"));
    }

    @Test
    void configurazioneDaAmbienteConNomiNuoviEVecchi() {
        Map<String, String> env = Map.of("EONE_S4_DEV_URL", "https://my434383-api.s4hana.cloud.sap",
                "EONE_S4_DEV_USER", "COMM", "EWF_S4_DEV_PASSWD", "segreta");
        S4System s4 = S4System.fromEnv("dev", env::get);
        assertEquals("https://my434383-api.s4hana.cloud.sap", s4.baseUrl());

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> S4System.fromEnv("PRD", Map.<String, String>of()::get));
        assertTrue(e.getMessage().contains("EONE_S4_PRD_URL"));
    }

    @Test
    void literalEdEncoding() {
        assertEquals("'D''ALESSIO'", S4System.lit("D'ALESSIO"));
        assertEquals("a%20eq%20%271%27", S4System.enc("a eq '1'"));
    }

    @Test
    void erroreConIDettagliDiSap() {
        String v2 = "{\"error\":{\"code\":\"LE_SHP_ODATA_API_OD/026\",\"message\":{\"lang\":\"it\",\"value\":\"Error while updating delivery 80000338\"},"
                + "\"innererror\":{\"errordetails\":[{\"code\":\"LE_SHP_ODATA_API_OD/026\",\"message\":\"Error while updating delivery 80000338\"},"
                + "{\"code\":\"VL/198\",\"message\":\"Partita TEST004: disponibili solo 0 KG\"}]}}}";
        String m = S4System.odataError(v2);
        assertTrue(m.startsWith("LE_SHP_ODATA_API_OD/026 Error while updating delivery 80000338"), m);
        assertTrue(m.contains("dettagli: VL/198 Partita TEST004: disponibili solo 0 KG"), m);
        assertTrue(!m.contains("; LE_SHP"), "il messaggio principale non si ripete: " + m);

        String v4 = "{\"error\":{\"code\":\"X\",\"message\":\"Errore\",\"details\":[{\"code\":\"Y\",\"message\":\"Motivo vero\"}]}}";
        assertTrue(S4System.odataError(v4).endsWith("dettagli: Y Motivo vero"));
        assertEquals("X Errore", S4System.odataError("{\"error\":{\"code\":\"X\",\"message\":\"Errore\"}}"));
    }

    @Test
    void linguaDiCollegamentoInTutteLeChiamate() {
        RecordedTransport t = new RecordedTransport().csrf("tok")
                .on("GET", "A_SalesOrder?", 200, "{\"d\":{\"results\":[]}}")
                .on("POST", "A_SalesOrder", 201, "{\"d\":{\"SalesOrder\":\"1\"}}");
        S4System s4 = new S4System("TEST", "https://x", t, "it");
        s4.getCollection("/sap/opu/odata/sap/API_SALES_ORDER_SRV/A_SalesOrder?$top=1");
        s4.post("/sap/opu/odata/sap/API_SALES_ORDER_SRV/A_SalesOrder", Map.of("a", 1));
        assertEquals(3, t.received().size());   // lettura, token, scrittura
        for (Transport.Request r : t.received()) {
            assertTrue(r.url().contains("sap-language=IT"), r.url());
            assertEquals(1, r.url().split("sap-language=", -1).length - 1, r.url());
        }
        assertTrue(t.received().get(1).url().endsWith("API_SALES_ORDER_SRV/?sap-language=IT"));
    }

    @Test
    void senzaLinguaNessunParametro() {
        RecordedTransport t = new RecordedTransport().on("GET", "/X", 200, "{}");
        new S4System("TEST", "https://x", t).getJson("/X");
        assertEquals("https://x/X", t.received().get(0).url());
        assertThrows(IllegalArgumentException.class, () -> new S4System("TEST", "https://x", t, "ITA"));
    }
}
