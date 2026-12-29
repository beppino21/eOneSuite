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
import java.util.Map;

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
    void stockEDiPiuPosizioniInUnaSolaRichiesta() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_MatlStkInAcctMod", 200, """
                {"d":{"results":[
                  {"SDDocument":"625","SDDocumentItem":"10","Material":"A1","Batch":"P1","MatlWrhsStkQtyInMatlBaseUnit":"2000.000","MaterialBaseUnit":"KG","InventoryStockType":"01"},
                  {"SDDocument":"626","SDDocumentItem":"000020","Material":"A2","Batch":"P2","MatlWrhsStkQtyInMatlBaseUnit":"300.000","MaterialBaseUnit":"KG","InventoryStockType":"01"},
                  {"SDDocument":"626","SDDocumentItem":"20","Material":"A2","Batch":"P3","MatlWrhsStkQtyInMatlBaseUnit":"50.000","MaterialBaseUnit":"KG","InventoryStockType":"07"}
                ]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "1000");
        var r = new java.util.ArrayList<it.eone.carico.core.modello.RiferimentoSchedulazione>();
        r.add(new it.eone.carico.core.modello.RiferimentoSchedulazione("625", "10", "1"));
        r.add(new it.eone.carico.core.modello.RiferimentoSchedulazione("626", "20", "1"));
        r.add(new it.eone.carico.core.modello.RiferimentoSchedulazione("627", "10", "1"));

        var stock = c.stockSuOrdini(r);

        assertEquals(1, t.received().size(), "una richiesta per tre posizioni");
        assertEquals("P1", stock.get("625/10").get(0).partita());
        assertEquals(1, stock.get("626/20").size(), "solo lo stock utilizzabile, abbinato anche con gli zeri");
        assertTrue(stock.get("627/10").isEmpty());
        String url = t.received().get(0).url();
        assertTrue(url.contains("SDDocument%20eq%20%27627%27"), url);
    }

    @Test
    void stockEInBlocchiQuandoLePosizioniSonoTante() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_MatlStkInAcctMod", 200, "{\"d\":{\"results\":[]}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "1000");
        var r = new java.util.ArrayList<it.eone.carico.core.modello.RiferimentoSchedulazione>();
        for (int i = 1; i <= ConnettoreSapPe.BLOCCO * 2 + 1; i++) {
            r.add(new it.eone.carico.core.modello.RiferimentoSchedulazione(String.valueOf(700 + i), "10", "1"));
        }
        assertEquals(r.size(), c.stockSuOrdini(r).size());
        assertEquals(3, t.received().size());
    }

    @Test
    void stockLiberoDiPiuMaterialiInUnaSolaRichiesta() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_MatlStkInAcctMod", 200, """
                {"d":{"results":[
                  {"Material":"A1","MatlWrhsStkQtyInMatlBaseUnit":"100.000"},
                  {"Material":"A1","MatlWrhsStkQtyInMatlBaseUnit":"20.000"},
                  {"Material":"A2","MatlWrhsStkQtyInMatlBaseUnit":"5.000"}
                ]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "1000");

        var libero = c.stockLiberoMateriali(List.of("A1", "A2", "A3"), "PL01");

        assertEquals(1, t.received().size());
        assertEquals(new BigDecimal("120.000"), libero.get("A1"));
        assertEquals(new BigDecimal("5.000"), libero.get("A2"));
        assertEquals(BigDecimal.ZERO, libero.get("A3"));
        assertTrue(t.received().get(0).url().contains("Plant%20eq%20%27PL01%27"));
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
    void fornitoriPerCodiceEPerNome() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_Supplier", 200, """
                {"d":{"results":[{"Supplier":"1000123","SupplierName":"TRASPORTI ROSSI SRL"}]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals("TRASPORTI ROSSI SRL", c.fornitore("1000123").orElseThrow().nome());
        assertEquals(1, c.cercaFornitori("rossi").size());
        String url = t.received().get(1).url();
        assertTrue(url.contains("substringof%28%27ROSSI%27%2CSupplierName%29") || url.contains("substringof('ROSSI',SupplierName)")
                || url.contains("substringof%28%27ROSSI%27"), url);
    }

    @Test
    void indirizziDeiDestinatariInUnaSolaRichiesta() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_BusinessPartner?", 200, """
                        {"d":{"results":[{"BusinessPartner":"1000076","BusinessPartnerFullName":"Rossi Spa"}]}}""")
                .on("GET", "A_BusinessPartnerAddress", 200, """
                        {"d":{"results":[
                          {"BusinessPartner":"1000076","StreetName":"Via Roma","HouseNumber":"1","PostalCode":"42015","CityName":"Correggio","Region":"RE","Country":"IT"},
                          {"BusinessPartner":"1000076","StreetName":"Altro indirizzo","PostalCode":"00100","CityName":"Roma","Country":"IT"},
                          {"BusinessPartner":"0001000099","StreetName":"Hauptstrasse","HouseNumber":"5","PostalCode":"80331","CityName":"Muenchen","Region":"","Country":"DE"}
                        ]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        var ind = c.indirizzi(List.of("1000076", "1000099", "1000076"));

        assertEquals("Via Roma 1, 42015 Correggio (RE) IT", ind.get("1000076").testo(), "il primo indirizzo");
        assertEquals("Rossi Spa", ind.get("1000076").nome());
        assertEquals("Hauptstrasse 5, 80331 Muenchen DE", ind.get("1000099").testo(), "anche con gli zeri davanti");
        assertEquals(2, t.received().size(), "nome e indirizzo: una richiesta ciascuno per tutti i destinatari");
    }

    @Test
    void condizioneDiSpedizioneDegliOrdini() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_SalesOrder?", 200, """
                {"d":{"results":[{"SalesOrder":"675","ShippingCondition":"10"},{"SalesOrder":"669","ShippingCondition":"06"}]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        assertEquals(Map.of("0000000675", "10", "669", "06"), c.condizioniSpedizione(List.of("0000000675", "669")));
    }

    @Test
    void ricercaVettoriSenzaDistinguereMaiuscole() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_Supplier?", 200, "{\"d\":{\"results\":[]}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        c.cercaFornitori("lc trasporti");
        String url = java.net.URLDecoder.decode(t.received().get(0).url(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(url.contains("'LC TRASPORTI'") && url.contains("'Lc Trasporti'") && url.contains("'lc trasporti'"), url);
    }

    @Test
    void ruoloCarrierDeiFornitoriConCodiciComeIndicati() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_BusinessPartnerRole", 200, """
                {"d":{"results":[{"BusinessPartner":"0001000029","BusinessPartnerRole":"CRM010"}]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        var r = c.fornitoriCarrier(List.of("1000029", "1000031"));

        assertEquals(java.util.Optional.of(java.util.Set.of("1000029")), r);
        assertTrue(t.received().get(0).url().contains("CRM010"));
    }

    @Test
    void ruoloCarrierNonLeggibileENonSo() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_BusinessPartnerRole", 403, "{}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        assertTrue(c.fornitoriCarrier(List.of("1000029")).isEmpty(), "senza autorizzazione: non so, non 'nessuno'");
    }

    @Test
    void ordineDelClienteECodiceMaterialeClientePerLeEtichette() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_SalesOrder?", 200, """
                {"d":{"results":[{"SalesOrder":"700","PurchaseOrderByCustomer":"PO-55","SoldToParty":"1000076",
                  "SalesOrganization":"VD01","DistributionChannel":"00","OrganizationDivision":"00","SalesOffice":"002","to_Item":{"results":[
                  {"SalesOrderItem":"10","MaterialByCustomer":"1PPV 017","MaterialGroup":"S1120"},
                  {"SalesOrderItem":"20","MaterialByCustomer":""}]}}]}}""")
                .on("GET", "A_CustomerSalesArea", 200, """
                {"d":{"results":[
                  {"Customer":"1000076","SalesOrganization":"VD02","DistributionChannel":"00","Division":"00","AccountByCustomer":"ALTRO"},
                  {"Customer":"1000076","SalesOrganization":"VD01","DistributionChannel":"00","Division":"00","AccountByCustomer":"F-4711"}]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        var r = new it.eone.carico.core.modello.RiferimentoSchedulazione("0000000700", "000010", "1");

        var d = c.datiClienteDellePosizioni(List.of(r));

        assertEquals("PO-55", d.get(r.ordine() + "/" + r.posizione()).ordineCliente(), "chiave come nel BPM, anche con gli zeri");
        assertEquals("1PPV 017", d.get(r.ordine() + "/" + r.posizione()).codiceMaterialeCliente());
        assertEquals("F-4711", d.get(r.ordine() + "/" + r.posizione()).nostroCodicePressoCliente(),
                "il codice dell'area di vendita dell'ordine, non il primo trovato");
        assertEquals("002", d.get(r.ordine() + "/" + r.posizione()).ufficioVendite(), "ufficio commerciale, per il programma compatto");
        assertEquals("S1120", d.get(r.ordine() + "/" + r.posizione()).gruppoMerci());
        assertEquals(1, d.size());
        assertTrue(t.received().get(0).url().contains("expand=to_Item"));
        assertEquals(2, t.received().size(), "ordini e dati di vendita dei clienti: una richiesta ciascuno");
    }

    @Test
    void quantitaAncoraAperteAncheDegliOrdiniConsegnati() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_SalesOrder?", 200, ORDINE_APERTO);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        var r1 = new it.eone.carico.core.modello.RiferimentoSchedulazione("700", "10", "1");
        var r2 = new it.eone.carico.core.modello.RiferimentoSchedulazione("700", "10", "2");
        var r9 = new it.eone.carico.core.modello.RiferimentoSchedulazione("700", "10", "9");
        var p20 = new it.eone.carico.core.modello.RiferimentoSchedulazione("700", "20", "1");
        var altro = new it.eone.carico.core.modello.RiferimentoSchedulazione("999", "10", "1");

        var aperte = c.quantitaAncoraAperte(List.of(r1, r2, r9, p20, altro));

        assertEquals(0, new BigDecimal("300").compareTo(aperte.get(r1)), "1000 meno i 700 consegnati");
        assertEquals(0, new BigDecimal("500").compareTo(aperte.get(r2)));
        assertEquals(BigDecimal.ZERO, aperte.get(r9), "schedulazione non piu' aperta");
        assertEquals(BigDecimal.ZERO, aperte.get(p20), "posizione non piu' nell'ordine");
        assertNull(aperte.get(altro));
        String url = t.received().get(0).url();
        assertTrue(!url.contains("OverallDeliveryStatus"), "anche gli ordini consegnati del tutto: " + url);
        assertTrue(url.contains("SalesOrder%20eq%20%27999%27"), url);
    }

    @Test
    void consegneDellePosizioniUnaPerConsegnaConLaData() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_OutbDeliveryItem", 200,
                RecordedTransport.resource("/risposte/posizioni_consegna_80000305_prelevate.json"));
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        var consegne = c.consegneDellePosizioni(List.of(new it.eone.carico.core.modello.RiferimentoSchedulazione("645", "10", "1")));

        assertEquals(1, consegne.size(), "principale e sottoposizioni di partita sono una consegna sola");
        assertEquals("80000305", consegne.get(0).consegna());
        assertEquals("10", consegne.get(0).posizione());
        assertTrue(consegne.get(0).creataIl() != null);
        assertTrue(!consegne.get(0).uscitaMerciRegistrata(), "GoodsMovementStatus A: ancora aperta");
        String url = t.received().get(0).url();
        assertTrue(url.contains("ReferenceSDDocumentItem%20eq%20%27000010%27"), "posizione a 6 cifre: " + url);
    }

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
    void unaVocePerPosizioneConLeSchedulazioniComeDettaglio() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, ORDINE_APERTO)
                .on("GET", "A_BusinessPartnerAddress", 200, ZONA_1000099);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        List<SchedulazioneAperta> s = c.schedulazioniAperte(TUTTO);

        assertEquals(1, s.size(), "una voce per la posizione 700/10, non una per schedulazione (23/12)");
        SchedulazioneAperta p = s.get(0);
        assertTrue(p.riferimento().diPosizione());
        assertEquals("700/10", p.riferimento().toString());
        assertEquals(LocalDate.parse("2026-12-10"), p.dataConsegna(), "data della riga = ultima schedulazione aperta");
        assertEquals(LocalDate.parse("2026-12-04"), p.dataPrima());
        assertTrue(p.piuDate());
        assertEquals(0, new BigDecimal("1500").compareTo(p.quantitaOrdinata()));
        assertEquals(0, new BigDecimal("800").compareTo(p.quantitaDaCaricare()), "1500 - 700 consegnati");
        assertEquals(2, p.dettaglio().size(), "la riga di conferma a quantita' 0 non e' una schedulazione richiesta");
        assertEquals("1", p.dettaglio().get(0).numero());
        assertEquals(0, new BigDecimal("700").compareTo(p.dettaglio().get(0).consegnata()), "scalato dalla piu' vecchia");
        assertEquals(0, new BigDecimal("300").compareTo(p.dettaglio().get(0).aperta()));
        assertEquals(0, new BigDecimal("500").compareTo(p.dettaglio().get(1).aperta()));
        assertEquals("1000076", p.committente());
        assertEquals("1000099", p.destinatario());
        assertEquals("ZI004", p.zona());
        assertNull(p.itinerario());
        assertEquals("SP01", p.puntoSpedizione());
        assertEquals("06", p.condizioneSpedizione());
        assertEquals("PO-4711", p.ordineCliente());
        assertEquals(new BigDecimal("880.000"), p.pesoLordoSapKg(), "1650 kg lordi su 1500 ordinati, per 800 aperti");
        assertNull(p.quantitaConfermataSap(), "senza ConfdOrderQtyByMatlAvailCheck nella risposta non si sa");
        assertEquals(0, p.nonConfermataSap().signum());
    }

    @Test
    void laParteNonConfermataDaSapSiVede() {
        String conConferme = ORDINE_APERTO
                .replace("\"ScheduleLineOrderQuantity\":\"500.000\",", "\"ScheduleLineOrderQuantity\":\"500.000\",\"ConfdOrderQtyByMatlAvailCheck\":\"0.000\",")
                .replace("\"ScheduleLineOrderQuantity\":\"1000.000\",", "\"ScheduleLineOrderQuantity\":\"1000.000\",\"ConfdOrderQtyByMatlAvailCheck\":\"0.000\",")
                .replace("\"ScheduleLineOrderQuantity\":\"0.000\",", "\"ScheduleLineOrderQuantity\":\"0.000\",\"ConfdOrderQtyByMatlAvailCheck\":\"1200.000\",");
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, conConferme)
                .on("GET", "A_BusinessPartnerAddress", 200, ZONA_1000099);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        SchedulazioneAperta p = c.schedulazioniAperte(TUTTO).get(0);

        assertEquals(0, new BigDecimal("500").compareTo(p.quantitaConfermataSap()), "1200 confermati - 700 consegnati");
        assertEquals(0, new BigDecimal("300").compareTo(p.nonConfermataSap()), "800 aperti, 500 confermati");
    }

    @Test
    void ilBloccoDiUnaSchedulazioneApertaBloccaLaPosizione() {
        String bloccata = ORDINE_APERTO.replace("{\"ScheduleLine\":\"1\",", "{\"ScheduleLine\":\"1\",\"DelivBlockReasonForSchedLine\":\"02\",");
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, bloccata)
                .on("GET", "A_BusinessPartnerAddress", 200, ZONA_1000099);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals("blocco consegna schedulazione 02", c.schedulazioniAperte(TUTTO).get(0).blocco());
    }

    @Test
    void quantitaApertaEDataDellaPosizioneIntera() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, ORDINE_APERTO)
                .on("GET", "A_SalesOrderScheduleLine", 200, """
                        {"d":{"results":[
                          {"SalesOrder":"700","SalesOrderItem":"10","ScheduleLine":"2","RequestedDeliveryDate":"/Date(1796860800000)/","ScheduleLineOrderQuantity":"500.000","DeliveredQtyInOrderQtyUnit":"700.000"},
                          {"SalesOrder":"700","SalesOrderItem":"10","ScheduleLine":"1","RequestedDeliveryDate":"/Date(1796342400000)/","ScheduleLineOrderQuantity":"1000.000","DeliveredQtyInOrderQtyUnit":"0.000"}]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        var pos = it.eone.carico.core.modello.RiferimentoSchedulazione.posizione("700", "10");

        assertEquals(0, new BigDecimal("800").compareTo(c.quantitaAncoraAperte(List.of(pos)).get(pos)));
        assertEquals(LocalDate.parse("2026-12-10"), c.dateConsegna(List.of(pos)).get(pos), "ultima aperta");
        String url = java.net.URLDecoder.decode(t.received().get(1).url(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(!url.contains("ScheduleLine eq"), "per la posizione tutte le schedulazioni: " + url);
    }

    @Test
    void quantitaInConsegnaSommaPrincipaleESottoposizioni() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_OutbDeliveryItem", 200,
                RecordedTransport.resource("/risposte/posizioni_consegna_80000305_dopo_split_100.json"));
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        var q = c.quantitaInConsegna("80000305");

        assertEquals(0, new BigDecimal("1000").compareTo(q.get("645/10")), "900 sulla principale + 100 sulla partita");
        assertTrue(t.received().get(0).url().contains("DeliveryDocument%20eq%20%2780000305%27"), t.received().get(0).url());
    }

    @Test
    void dettaglioDellaPosizioneAncheSeConsegnata() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_SalesOrder?", 200, ORDINE_APERTO);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        var p = c.posizione(it.eone.carico.core.modello.RiferimentoSchedulazione.posizione("700", "10")).orElseThrow();
        assertEquals(2, p.dettaglio().size());
        assertTrue(c.posizione(it.eone.carico.core.modello.RiferimentoSchedulazione.posizione("700", "20")).isEmpty());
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

    @Test
    void tipiDOrdineNelFiltroEBlocchiSegnalati() {
        String bloccato = ORDINE_APERTO.replace("\"PurchaseOrderByCustomer\":\"PO-4711\",",
                "\"PurchaseOrderByCustomer\":\"PO-4711\",\"DeliveryBlockReason\":\"01\",\"TotalCreditCheckStatus\":\"B\",");
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_SalesOrder?", 200, bloccato)
                .on("GET", "A_BusinessPartnerAddress", 200, ZONA_1000099);
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01", java.util.Set.of("ZOR", "OR"));

        List<SchedulazioneAperta> s = c.schedulazioniAperte(TUTTO);

        String url = java.net.URLDecoder.decode(t.received().get(0).url(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(url.contains("(SalesOrderType eq 'OR' or SalesOrderType eq 'ZOR')"), url);
        assertTrue(!url.contains("$top"), "nessun tetto: si seguono le pagine di SAP");
        assertTrue(s.get(0).bloccata());
        assertEquals("blocco consegna 01, credito non approvato", s.get(0).blocco());
    }

    /** FO 6600000359 (15/12): i numeri delle fermate sono 10, 20, 40, 30; la sequenza vera e' quella della risposta. */
    @Test
    void leFermateSeguonoLOrdineDiSapNonIlNumero() {
        List<Map<String, Object>> risposta = List.of(
                Map.of("TransportationOrderStop", "10", "TranspOrdStopCategory", "O", "LocationId", "SP_SP01",
                        "TranspOrdStopSequencePosition", "F"),
                Map.of("TransportationOrderStop", "20", "TranspOrdStopCategory", "I", "LocationId", "0001000076",
                        "TranspOrdStopSequencePosition", "I"),
                Map.of("TransportationOrderStop", "40", "TranspOrdStopCategory", "O", "LocationId", "0001000076",
                        "TranspOrdStopSequencePosition", "I"),
                Map.of("TransportationOrderStop", "30", "TranspOrdStopCategory", "I", "LocationId", "0001000000",
                        "TranspOrdStopSequencePosition", "L"));
        assertEquals(List.of("10", "20", "40", "30"), ConnettoreSapPe.ordineFermate(risposta).stream()
                .map(m -> (String) m.get("TransportationOrderStop")).toList());
        // anche se SAP le restituisse con l'ultima in mezzo, la L va in coda e la F in testa
        assertEquals(List.of("10", "20", "40", "30"), ConnettoreSapPe.ordineFermate(List.of(risposta.get(3),
                risposta.get(0), risposta.get(1), risposta.get(2))).stream()
                .map(m -> (String) m.get("TransportationOrderStop")).toList());
    }

    @Test
    void gruppoMerciDallAnagraficaDelMateriale() {
        RecordedTransport t = new RecordedTransport().on("GET", "A_Product", 200, """
                {"d":{"results":[{"Product":"A62915","ProductGroup":"PLAST"},{"Product":"A065881","ProductGroup":""}]}}""");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        var g = c.gruppiMerci(List.of("A62915", "A065881", " A62915 "));

        assertEquals(java.util.Map.of("A62915", "PLAST"), g, "senza gruppo il materiale manca");
        String url = java.net.URLDecoder.decode(t.received().get(0).url(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(url.contains("API_PRODUCT_SRV/A_Product") && url.contains("Product eq 'A62915' or Product eq 'A065881'"), url);
    }
}
