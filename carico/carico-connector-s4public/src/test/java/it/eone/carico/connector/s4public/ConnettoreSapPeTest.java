package it.eone.carico.connector.s4public;

import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.porte.ConnettoreSap.StockPartita;
import it.eone.connector.s4public.RecordedTransport;
import it.eone.connector.s4public.S4System;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
        assertTrue(!url.contains("Plant"), "lo stock E si cerca per posizione d'ordine, non per stabilimento: " + url);
    }

    @Test
    void uscitaMerciRespintaDiventaErrore() {
        RecordedTransport t = new RecordedTransport().csrf("t")
                .on("GET", "A_OutbDeliveryHeader('80000001')", 200, "{\"d\":{\"DeliveryDocument\":\"80000001\"}}")
                .on("POST", "PostGoodsIssue", 400, "{\"error\":{\"code\":\"VL\",\"message\":\"Prelievo incompleto\"}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), null);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.registraUscitaMerci("80000001"));
        assertTrue(e.getMessage().contains("REJECTED"));
        assertTrue(e.getMessage().contains("Prelievo incompleto"));
    }

    private static final FiltroSchedulazioni TUTTO = new FiltroSchedulazioni("LAMP", null, null, null, null, null, null, null, null);

    /** Ordine 700/10 parzialmente consegnato: 700 kg consegnati, registrati da SAP sulla seconda riga. */
    private static final String ORDINE_APERTO = """
            {"d":{"results":[{"SalesOrder":"700","SalesOrderType":"OR","SoldToParty":"1000076","ShippingCondition":"06","PurchaseOrderByCustomer":"PO-4711",
              "to_Partner":{"results":[{"PartnerFunction":"SP","PartnerFunctionInternalCode":"AG","Customer":"1000076"},
                                       {"PartnerFunction":"SH","PartnerFunctionInternalCode":"WE","Customer":"1000099"}]},
              "to_Item":{"results":[{"SalesOrderItem":"10","Material":"A62915","SalesOrderItemText":"1120 FT 662",
                "OrderQuantityUnit":"KG","ProductionPlant":"PL01","ShippingPoint":"SP01","DeliveryStatus":"B","SalesDocumentRjcnReason":"",
                "RequestedQuantity":"1500.000","ItemGrossWeight":"1650.000","ItemWeightUnit":"KG",
                "to_ScheduleLine":{"results":[
                  {"ScheduleLine":"2","RequestedDeliveryDate":"/Date(1796860800000)/","ScheduleLineOrderQuantity":"500.000","DeliveredQtyInOrderQtyUnit":"700.000"},
                  {"ScheduleLine":"1","RequestedDeliveryDate":"/Date(1796342400000)/","ScheduleLineOrderQuantity":"1000.000","DeliveredQtyInOrderQtyUnit":"0.000"},
                  {"ScheduleLine":"3","RequestedDeliveryDate":null,"ScheduleLineOrderQuantity":"0.000","DeliveredQtyInOrderQtyUnit":"0.000"}]}}]}}]}}""";

    private static final String ZONA_1000099 = """
            {"d":{"results":[{"BusinessPartner":"1000099","AddressID":"1","TransportZone":"ZI004"}]}}""";

    @Test
    void gliOrdiniConsegnatiDelTenantNonDannoSchedulazioniAperte() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, RecordedTransport.resource("/risposte/ordini_cliente_1000076_con_schedulazioni.json"))
                .on("GET", "A_BusinessPartnerAddress", 200, RecordedTransport.resource("/risposte/indirizzo_bp_1000076.json"));
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertTrue(c.schedulazioniAperte(TUTTO).isEmpty());
        String url = t.received().get(0).url();
        assertTrue(url.contains("OverallDeliveryStatus%20ne%20%27C%27"), url);
        assertTrue(url.contains("$expand=to_Partner,to_Item,to_Item/to_ScheduleLine"), url);
    }

    @Test
    void ilConsegnatoSiScalaDalleSchedulazioniPiuVecchie() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, ORDINE_APERTO)
                .on("GET", "A_BusinessPartnerAddress", 200, ZONA_1000099);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        List<SchedulazioneAperta> s = c.schedulazioniAperte(TUTTO);

        assertEquals(2, s.size());
        SchedulazioneAperta prima = s.get(0);
        assertEquals("1", prima.riferimento().schedulazione());
        assertEquals(LocalDate.parse("2026-12-04"), prima.dataConsegna());
        assertEquals(new BigDecimal("1000.000"), prima.quantitaOrdinata());
        assertEquals(0, new BigDecimal("300").compareTo(prima.quantitaDaCaricare()), "1000 - 700 consegnati");
        assertEquals(0, new BigDecimal("500").compareTo(s.get(1).quantitaDaCaricare()));
        assertEquals("1000076", prima.committente());
        assertEquals("1000099", prima.destinatario());
        assertEquals("ZI004", prima.zona());
        assertNull(prima.itinerario());
        assertEquals("SP01", prima.puntoSpedizione());
        assertEquals("06", prima.condizioneSpedizione());
        assertEquals("PO-4711", prima.ordineCliente());
        assertEquals(new BigDecimal("330.000"), prima.pesoLordoSapKg(), "1650 kg lordi su 1500 ordinati, per 300 aperti");
    }

    @Test
    void filtriDiDataPuntoDiSpedizioneEZona() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, ORDINE_APERTO)
                .on("GET", "A_BusinessPartnerAddress", 200, ZONA_1000099);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals(1, c.schedulazioniAperte(new FiltroSchedulazioni("LAMP", null, null,
                LocalDate.parse("2026-12-05"), null, null, null, null, null)).size());
        assertTrue(c.schedulazioniAperte(new FiltroSchedulazioni("LAMP", null, "SP02",
                null, null, null, null, null, null)).isEmpty());
        assertTrue(c.schedulazioniAperte(new FiltroSchedulazioni("LAMP", null, null,
                null, null, null, null, null, "ZE001")).isEmpty());
        assertTrue(c.schedulazioniAperte(new FiltroSchedulazioni("LAMP", "PL02", null,
                null, null, null, null, null, null)).isEmpty());
    }

    @Test
    void stockLiberoSommaSoloLoStockNonSpeciale() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_MatlStkInAcctMod", 200, RecordedTransport.resource("/risposte/stock_libero_A62915_PL01.json"));
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals(0, new BigDecimal("1234").compareTo(c.stockLibero("A62915", "PL01")));
        String url = t.received().get(0).url();
        assertTrue(url.contains("InventorySpecialStockType%20eq%20%27%27"), url);
        assertTrue(url.contains("Plant%20eq%20%27PL01%27"), url);
    }

    @Test
    void dataODataV2() {
        assertEquals(LocalDate.parse("2026-12-10"), ConnettoreSapPe.data("/Date(1796860800000)/"));
        assertEquals(LocalDate.parse("2026-12-06"), ConnettoreSapPe.data("/Date(1796577945248+0000)/"));
        assertNull(ConnettoreSapPe.data(null));
    }

    @Test
    void gliOrdiniApertiDelTenantDannoVentisetteSchedulazioni() {
        // risposta vera della 03 (7/12): 20 ordini aperti del cliente 1000076, 27 posizioni con una schedulazione aperta
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, RecordedTransport.resource("/risposte/ordini_aperti_cliente_1000076.json"))
                .on("GET", "A_BusinessPartnerAddress", 200, RecordedTransport.resource("/risposte/indirizzo_bp_1000076.json"));
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        List<SchedulazioneAperta> s = c.schedulazioniAperte(TUTTO);

        assertEquals(27, s.size());
        assertEquals("367", s.get(0).riferimento().ordine());
        assertEquals(LocalDate.parse("2026-08-05"), s.get(0).dataConsegna());
        assertEquals(0, new BigDecimal("50").compareTo(s.get(0).quantitaDaCaricare()));
        assertTrue(s.get(0).pesoLordoSapKg() != null, "peso lordo SAP dalla posizione");
        assertTrue(s.stream().allMatch(x -> "ZI004".equals(x.zona())));
        assertEquals(1L, t.received().stream().filter(r -> r.url().contains("A_BusinessPartnerAddress")).count(),
                "la zona si legge una volta per destinatario");
    }
}
