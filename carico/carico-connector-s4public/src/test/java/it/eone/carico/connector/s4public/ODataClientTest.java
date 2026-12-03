package it.eone.carico.connector.s4public;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ODataClientTest {

    @Test
    void radiceServizioV4() {
        assertEquals("/sap/opu/odata4/sap/api_freightorder/srvd_a2x/sap/freightorder/0001/",
                ODataClient.radiceServizio(
                        "/sap/opu/odata4/sap/api_freightorder/srvd_a2x/sap/freightorder/0001/FreightOrder(abc)?$x=1"));
    }

    @Test
    void radiceServizioV2() {
        assertEquals("/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002/",
                ODataClient.radiceServizio("/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002/PostGoodsIssue?x"));
    }

    @Test
    void floatSporchiDiTmArrotondatiATreDecimali() throws Exception {
        var n = new ObjectMapper().readTree("{\"w\": 780000.0000000195}").get("w");
        assertEquals(new BigDecimal("780000.000"), ODataClient.decimale(n));
    }

    @Test
    void literalConApice() {
        assertEquals("'D''ALESSIO'", ODataClient.lit("D'ALESSIO"));
    }

    @Test
    void chiaveItemFreightUnitIpotesiPosizionePiuSchedulazione() {
        assertEquals("100001", FreightUnitLookup.chiaveItem(new RiferimentoSchedulazione("623", "10", "1")));
        assertEquals("200002", FreightUnitLookup.chiaveItem(new RiferimentoSchedulazione("623", "20", "2")));
    }
}
