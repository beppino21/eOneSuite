package it.eone.carico.connector.s4public;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap.StockPartita;
import it.eone.connector.s4public.RecordedTransport;
import it.eone.connector.s4public.S4System;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Con il trasporto finto del connettore comune (R24): nessun tenant. */
class ConnettoreSapPeTest {

    @Test
    void stockESoloLiberoEPositivo() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_MatlStkInAcctMod", 200, """
                {"d":{"results":[
                  {"Material":"A62915","Batch":"S7A50224","MatlWrhsStkQtyInMatlBaseUnit":"2000.000","MaterialBaseUnit":"KG","InventoryStockType":"01"},
                  {"Material":"A62915","Batch":"S7A50225","MatlWrhsStkQtyInMatlBaseUnit":"0.000","MaterialBaseUnit":"KG","InventoryStockType":"01"},
                  {"Material":"A62915","Batch":"S7A50226","MatlWrhsStkQtyInMatlBaseUnit":"500.000","MaterialBaseUnit":"KG","InventoryStockType":"07"}
                ]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "1000");

        List<StockPartita> stock = c.stockSuOrdine("625", "10");

        assertEquals(1, stock.size());
        assertEquals("S7A50224", stock.get(0).partita());
        assertEquals(new BigDecimal("2000.000"), stock.get(0).quantita());
        String url = t.received().get(0).url();
        assertTrue(url.contains("SDDocument%20eq%20%27625%27"), url);
        assertTrue(url.contains("Plant%20eq%20%271000%27"), url);
    }

    @Test
    void uscitaMerciRespintaDiventaErrore() {
        RecordedTransport t = new RecordedTransport().csrf("t")
                .on("POST", "PostGoodsIssue", 400, "{\"error\":{\"code\":\"VL\",\"message\":\"Prelievo incompleto\"}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), null);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.registraUscitaMerci("80000001"));
        assertTrue(e.getMessage().contains("REJECTED"));
        assertTrue(e.getMessage().contains("Prelievo incompleto"));
    }

    @Test
    void freightUnitSoloRigheProdotto() {
        RecordedTransport t = new RecordedTransport().on("GET", "FreightUnitItem", 200, """
                {"value":[
                  {"TransportationOrderUUID":"u1","TransportationOrder":"4100000001","TranspOrdItemCategory":"FUR","TranspBaseDocumentItem":""},
                  {"TransportationOrderUUID":"u1","TransportationOrder":"4100000001","TranspOrdItemCategory":"PRD",
                   "TranspBaseDocumentItem":"100001","TranspOrdItemGrossWeight":780000.0000000195,"TranspOrdItemGrossWeightUnit":"KG"}
                ]}""");
        FreightUnitLookup fu = new FreightUnitLookup(new S4System("TEST", "https://x", t));

        var trovata = fu.perSchedulazione(new RiferimentoSchedulazione("625", "10", "1")).orElseThrow();
        assertEquals("u1", trovata.uuid());
        assertEquals(new BigDecimal("780000.000"), trovata.pesoLordo());
    }

    @Test
    void chiaveItemFreightUnit() {
        assertEquals("100001", FreightUnitLookup.chiaveItem(new RiferimentoSchedulazione("623", "10", "1")));
        assertEquals("200002", FreightUnitLookup.chiaveItem(new RiferimentoSchedulazione("623", "20", "2")));
    }
}
