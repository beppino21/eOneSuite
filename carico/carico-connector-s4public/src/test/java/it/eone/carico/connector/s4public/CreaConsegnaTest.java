package it.eone.carico.connector.s4public;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.QuantitaPartita;
import it.eone.carico.core.porte.ConnettoreSap.RigaConsegna;
import it.eone.connector.s4public.RecordedTransport;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.Transport;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Creazione della consegna con le risposte reali della prova del 6/12 (ordine 645/10, consegna 80000305):
 * testata, una divisione per partita, peso e magazzino sulle sottoposizioni, prelievo.
 */
class CreaConsegnaTest {

    private static final String ETAG = "W/\"20261206\"";
    private static final String NESSUNA_CONSEGNA = "{\"d\":{\"results\":[]}}";

    /** Le posizioni di consegna che SAP restituisce per gli ordini dopo la creazione. */
    private static String consegne(String... consegnaOrdinePosizione) {
        StringBuilder b = new StringBuilder("{\"d\":{\"results\":[");
        for (int i = 0; i < consegnaOrdinePosizione.length; i++) {
            String[] x = consegnaOrdinePosizione[i].split("/");
            b.append(i == 0 ? "" : ",").append("{\"DeliveryDocument\":\"").append(x[0])
                    .append("\",\"ReferenceSDDocument\":\"").append(x[1]).append("\",\"ReferenceSDDocumentItem\":\"")
                    .append(x[2]).append("\",\"GoodsMovementStatus\":\"A\"}");
        }
        return b.append("]}}").toString();
    }

    private static RecordedTransport sapDel6Dicembre() {
        return new RecordedTransport()
                .csrf("tok")
                .onInOrdine("GET", "A_OutbDeliveryItem?$format", 200, NESSUNA_CONSEGNA, consegne("80000305/645/000010"))
                .on("GET", "A_SalesOrderItem(SalesOrder='645',SalesOrderItem='10')", 200,
                        "{\"d\":{\"ShippingPoint\":\"SP01\",\"OrderQuantityUnit\":\"KG\"}}")
                .on("POST", "A_OutbDeliveryHeader", 201, RecordedTransport.resource("/risposte/crea_consegna_645_10.json"))
                .on("GET", "to_DeliveryDocumentItem", 200,
                        RecordedTransport.resource("/risposte/posizioni_consegna_80000305_prima_partite.json"))
                .on("GET", "A_MatlStkInAcctMod", 200, RecordedTransport.resource("/risposte/stock_e_645_10.json"))
                .on("POST", "Batch=%27TEST001%27", 200, "{\"d\":{\"CreateBatchSplitItem\":{\"DeliveryDocumentItem\":\"900001\"}}}")
                .on("POST", "Batch=%27TEST002%27", 200, "{\"d\":{\"CreateBatchSplitItem\":{\"DeliveryDocumentItem\":\"900002\"}}}")
                .on("GET", "A_OutbDeliveryItem(", 200, "{\"d\":{\"DeliveryDocument\":\"80000305\"}}", Map.of("etag", ETAG))
                .on("PATCH", "A_OutbDeliveryItem(", 204, "")
                .on("GET", "A_OutbDeliveryHeader('80000305')", 200, "{\"d\":{\"DeliveryDocument\":\"80000305\"}}",
                        Map.of("etag", ETAG))
                .on("POST", "PickAllItems", 200, "{}")
                .on("POST", "PostGoodsIssue", 200, "{}");
    }

    /** Due schedulazioni della posizione 645/10 caricate con due partite (come i colli dal magazzino). */
    private static List<RigaConsegna> righe() {
        return List.of(
                new RigaConsegna(new RiferimentoSchedulazione("645", "10", "1"),
                        List.of(new QuantitaPartita("TEST001", new BigDecimal("700"), new BigDecimal("760")))),
                new RigaConsegna(new RiferimentoSchedulazione("645", "10", "2"),
                        List.of(new QuantitaPartita("TEST002", new BigDecimal("300"), new BigDecimal("325.5")))));
    }

    @Test
    void unaPosizionePerPosizioneDOrdineEUnaSottoposizionePerPartita() {
        RecordedTransport t = sapDel6Dicembre();
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals("80000305", c.creaConsegna(righe()));

        List<Transport.Request> rq = t.received();
        Transport.Request testata = rq.stream().filter(r -> r.method().equals("POST") && r.url().endsWith("A_OutbDeliveryHeader"))
                .findFirst().orElseThrow();
        assertTrue(testata.body().contains("\"ShippingPoint\":\"SP01\""), testata.body());
        assertTrue(testata.body().contains("\"ActualDeliveryQuantity\":\"1000\""),
                "le due schedulazioni della stessa posizione si sommano: " + testata.body());
        assertEquals(1, testata.body().split("ReferenceSDDocumentItem").length - 1, "una sola posizione in consegna");

        List<Transport.Request> split = rq.stream().filter(r -> r.url().contains("CreateBatchSplitItem")).toList();
        assertEquals(2, split.size());
        assertTrue(split.get(0).url().contains("DeliveryDocumentItem=%27000010%27"), split.get(0).url());
        assertTrue(split.get(0).url().contains("ActualDeliveryQuantity=700M"), split.get(0).url());
        assertEquals("*", split.get(0).headers().get("If-Match"));

        List<Transport.Request> patch = rq.stream().filter(r -> r.method().equals("PATCH")).toList();
        assertEquals(3, patch.size(), "magazzino sulla principale, poi i pesi sulle due sottoposizioni");
        assertTrue(patch.get(0).url().contains("DeliveryDocumentItem='000010'"), patch.get(0).url());
        assertEquals("{\"StorageLocation\":\"01\"}", patch.get(0).body(), "solo il magazzino, mai il peso, sulla principale");
        int primoSplit = rq.indexOf(split.get(0));
        assertTrue(rq.indexOf(patch.get(0)) < primoSplit, "magazzino prima della divisione: la disponibilita' si verifica li'");
        assertTrue(patch.get(1).url().contains("DeliveryDocumentItem='900001'"));
        assertTrue(patch.get(1).body().contains("\"ItemGrossWeight\":\"760.000\""), patch.get(1).body());
        assertFalse(patch.get(1).body().contains("StorageLocation"), "la sottoposizione eredita il magazzino");
        assertTrue(patch.get(2).body().contains("\"ItemGrossWeight\":\"325.500\""), patch.get(2).body());
        assertTrue(patch.get(1).body().contains("\"ItemNetWeight\":\"700.000\""),
                "netto = quantita' in KG, non quello proporzionato da SAP alla divisione: " + patch.get(1).body());
        assertTrue(patch.get(2).body().contains("\"ItemNetWeight\":\"300.000\""), patch.get(2).body());
        assertEquals(ETAG, patch.get(1).headers().get("If-Match"));

        assertTrue(rq.stream().anyMatch(r -> r.url().contains("PickAllItems")), "prelievo di tutte le posizioni");
        assertFalse(rq.stream().anyMatch(r -> r.url().contains("PostGoodsIssue")), "l'uscita merci si fa a parte");
    }

    /** 15/12, ordine 684: partita e magazzino alla creazione li rifiuta (LE_SHP_ODATA_API_OD/001). Non si mandano. */
    @Test
    void laPosizioneNasceSenzaPartitaNeMagazzino() {
        RecordedTransport t = sapDel6Dicembre();
        new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01").creaConsegna(righe());
        Transport.Request testata = t.received().stream()
                .filter(r -> r.method().equals("POST") && r.url().endsWith("A_OutbDeliveryHeader")).findFirst().orElseThrow();
        assertFalse(testata.body().contains("\"Batch\""), testata.body());
        assertFalse(testata.body().contains("\"StorageLocation\""), testata.body());
    }

    /** 15/12, consegna 80000373 (ordine 684/10): una sola partita = partita e magazzino insieme, poi i pesi, senza divisione. */
    @Test
    void conUnaSolaPartitaPartitaEMagazzinoInsiemeSullaPosizione() {
        RecordedTransport t = sapDel6Dicembre();
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        List<RigaConsegna> righe = List.of(new RigaConsegna(new RiferimentoSchedulazione("645", "10", "1"),
                List.of(new QuantitaPartita("TEST001", new BigDecimal("400"), new BigDecimal("430")))));

        assertEquals("80000305", c.creaConsegna(righe));

        List<Transport.Request> rq = t.received();
        assertTrue(rq.stream().noneMatch(r -> r.url().contains("CreateBatchSplitItem")), "nessuna divisione");
        List<Transport.Request> patch = rq.stream().filter(r -> r.method().equals("PATCH")).toList();
        assertEquals(2, patch.size());
        assertTrue(patch.get(0).url().contains("DeliveryDocumentItem='000010'"), patch.get(0).url());
        assertEquals("{\"StorageLocation\":\"01\",\"Batch\":\"TEST001\"}", patch.get(0).body(),
                "partita e magazzino nella stessa PATCH, mai il solo magazzino");
        assertTrue(patch.get(1).body().contains("\"ItemGrossWeight\":\"430.000\""), patch.get(1).body());
        assertTrue(patch.get(1).body().contains("\"ItemNetWeight\":\"400.000\""), patch.get(1).body());
        assertTrue(rq.stream().anyMatch(r -> r.url().contains("PickAllItems")));
    }

    /** 15/12, ordine 684/10: nello stock E della posizione anche un altro materiale con la stessa partita, altrove. */
    @Test
    void loStockEDiUnAltroMaterialeNonConfondeIlMagazzino() {
        String stock = "{\"d\":{\"results\":["
                + "{\"Material\":\"A065881\",\"StorageLocation\":\"01\",\"Batch\":\"A01\",\"MatlWrhsStkQtyInMatlBaseUnit\":\"1800.000\"},"
                + "{\"Material\":\"A62915\",\"StorageLocation\":\"00\",\"Batch\":\"A01\",\"MatlWrhsStkQtyInMatlBaseUnit\":\"2000.000\"}]}}";
        RecordedTransport t = new RecordedTransport().csrf("tok")
                .onInOrdine("GET", "A_OutbDeliveryItem?$format", 200, NESSUNA_CONSEGNA, consegne("80000364/684/000010"))
                .on("GET", "A_SalesOrderItem(SalesOrder='684',SalesOrderItem='10')", 200,
                        "{\"d\":{\"ShippingPoint\":\"SP01\",\"OrderQuantityUnit\":\"KG\",\"Material\":\"A62915\"}}")
                .on("GET", "A_MatlStkInAcctMod", 200, stock)
                .on("POST", "A_OutbDeliveryHeader", 201, "{\"d\":{\"DeliveryDocument\":\"80000364\"}}")
                .on("GET", "to_DeliveryDocumentItem", 200, "{\"d\":{\"results\":[{\"DeliveryDocumentItem\":\"000010\","
                        + "\"ReferenceSDDocument\":\"684\",\"ReferenceSDDocumentItem\":\"10\"}]}}")
                .on("GET", "A_OutbDeliveryItem(", 200, "{\"d\":{}}", Map.of("etag", ETAG))
                .on("PATCH", "A_OutbDeliveryItem(", 204, "")
                .on("GET", "A_OutbDeliveryHeader('80000364')", 200, "{\"d\":{}}", Map.of("etag", ETAG))
                .on("POST", "PickAllItems", 200, "{}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        c.creaConsegna(List.of(new RigaConsegna(new RiferimentoSchedulazione("684", "10", "1"),
                List.of(new QuantitaPartita("A01", new BigDecimal("2000"), new BigDecimal("2160.5"))))));

        Transport.Request primaPatch = t.received().stream().filter(r -> r.method().equals("PATCH")).findFirst().orElseThrow();
        assertEquals("{\"StorageLocation\":\"00\",\"Batch\":\"A01\"}", primaPatch.body(),
                "il magazzino dello stock di A62915, non quello di A065881");
    }

    /** 15/12, ordine 686: una consegna aperta rimasta sulla 686/10 ferma tutto PRIMA di creare. */
    @Test
    void unaPosizioneGiaInConsegnaApertaFermaTuttoPrima() {
        RecordedTransport t2 = new RecordedTransport().csrf("tok")
                .onInOrdine("GET", "A_OutbDeliveryItem?$format", 200, consegne("80000360/645/000010"))
                .on("GET", "A_SalesOrderItem(", 200, "{\"d\":{\"ShippingPoint\":\"SP01\",\"OrderQuantityUnit\":\"KG\"}}")
                .on("GET", "A_MatlStkInAcctMod", 200, RecordedTransport.resource("/risposte/stock_e_645_10.json"));
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t2), "PL01");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.creaConsegna(righe()));
        assertTrue(e.getMessage().contains("645/10 -> 80000360") && e.getMessage().contains("non creata"), e.getMessage());
        assertTrue(t2.received().stream().noneMatch(r -> r.method().equals("POST")), "nessuna consegna nuova");
    }

    /** 15/12: una richiesta, tre consegne (686/10+20, 692/10, 692/20). Ci si ferma e si elencano tutte. */
    @Test
    void seSapDivideInPiuConsegneSiFermaESiElencanoTutte() {
        RecordedTransport t = new RecordedTransport().csrf("tok")
                .onInOrdine("GET", "A_OutbDeliveryItem?$format", 200, NESSUNA_CONSEGNA,
                        consegne("80000387/645/000010", "80000388/645/000010"))
                .on("GET", "A_SalesOrderItem(", 200, "{\"d\":{\"ShippingPoint\":\"SP01\",\"OrderQuantityUnit\":\"KG\"}}")
                .on("GET", "A_MatlStkInAcctMod", 200, RecordedTransport.resource("/risposte/stock_e_645_10.json"))
                .on("POST", "A_OutbDeliveryHeader", 201, "{\"d\":{\"DeliveryDocument\":\"80000388\"}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.creaConsegna(righe()));
        assertTrue(e.getMessage().contains("2 consegne") && e.getMessage().contains("80000387")
                && e.getMessage().contains("80000388"), e.getMessage());
        assertTrue(t.received().stream().noneMatch(r -> r.url().contains("CreateBatchSplitItem")), "nessuna completata");
    }

    @Test
    void uscitaMerciConLETagDellaTestata() {
        RecordedTransport t = sapDel6Dicembre();
        new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01").registraUscitaMerci("80000305");

        Transport.Request pgi = t.received().stream().filter(r -> r.url().contains("PostGoodsIssue")).findFirst().orElseThrow();
        assertEquals(ETAG, pgi.headers().get("If-Match"));
    }

    @Test
    void unaPartitaNonInStockEFermaTuttoPrimaDiCreareLaConsegna() {
        RecordedTransport t = sapDel6Dicembre();
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        List<RigaConsegna> righe = List.of(new RigaConsegna(new RiferimentoSchedulazione("645", "10", "1"),
                List.of(new QuantitaPartita("ALTRA", new BigDecimal("100"), new BigDecimal("110")))));

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.creaConsegna(righe));
        assertTrue(e.getMessage().contains("non creata"), e.getMessage());
        assertTrue(t.received().stream().noneMatch(r -> r.method().equals("POST")), "nessuna consegna lasciata a meta'");
    }

    @Test
    void senzaRispostaAllaCreazioneNonSiRiprovaAllaCieca() {
        RecordedTransport t = new RecordedTransport().csrf("tok")
                .onInOrdine("GET", "A_OutbDeliveryItem?$format", 200, NESSUNA_CONSEGNA)
                .on("GET", "A_SalesOrderItem(", 200, "{\"d\":{\"ShippingPoint\":\"SP01\",\"OrderQuantityUnit\":\"KG\"}}")
                .on("GET", "A_MatlStkInAcctMod", 200, RecordedTransport.resource("/risposte/stock_e_645_10.json"))
                .networkErrorOn("POST", "A_OutbDeliveryHeader");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.creaConsegna(righe()));
        assertTrue(e.getMessage().contains("INCERTO"), e.getMessage());
    }

    @Test
    void piuDelloStockEDiUnaPartitaNonCreaLaConsegna() {
        RecordedTransport t = sapDel6Dicembre();
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");
        List<RigaConsegna> righe = List.of(new RigaConsegna(new RiferimentoSchedulazione("645", "10", "1"),
                List.of(new QuantitaPartita("TEST002", new BigDecimal("700"), new BigDecimal("760")))));

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> c.creaConsegna(righe));
        assertTrue(e.getMessage().contains("in stock E 600") && e.getMessage().contains("non creata"), e.getMessage());
        assertTrue(t.received().stream().noneMatch(r -> r.method().equals("POST")), "nessuna consegna da cancellare");
    }

    @Test
    void statoDellaConsegnaDaSap() {
        RecordedTransport t = new RecordedTransport()
                .on("GET", "A_OutbDeliveryHeader('80000313')", 200,
                        "{\"d\":{\"DeliveryDocument\":\"80000313\",\"OverallGoodsMovementStatus\":\"A\"}}")
                .on("GET", "A_OutbDeliveryHeader('80000314')", 200,
                        "{\"d\":{\"DeliveryDocument\":\"80000314\",\"OverallGoodsMovementStatus\":\"C\"}}")
                .on("GET", "A_OutbDeliveryHeader('80000312')", 404,
                        "{\"error\":{\"code\":\"VL/039\",\"message\":{\"value\":\"Delivery does not exist\"}}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals(ConnettoreSap.StatoConsegna.USCITA_MERCI_DA_REGISTRARE, c.statoConsegna("80000313"));
        assertEquals(ConnettoreSap.StatoConsegna.USCITA_MERCI_REGISTRATA, c.statoConsegna("80000314"));
        assertEquals(ConnettoreSap.StatoConsegna.INESISTENTE, c.statoConsegna("80000312"));
    }

    @Test
    void ilVettoreVaSullOrdineComeSpedizionierePrimaDellaConsegnaELaTargaSullaConsegna() {
        RecordedTransport t = sapDel6Dicembre()
                .on("GET", "A_SalesOrder('645')/to_Partner", 200,
                        "{\"d\":{\"results\":[{\"PartnerFunction\":\"SP\",\"PartnerFunctionInternalCode\":\"AG\",\"Customer\":\"1000076\",\"Supplier\":\"\"}]}}")
                .on("POST", "A_SalesOrder('645')/to_Partner", 201, "{\"d\":{\"PartnerFunction\":\"CR\",\"Supplier\":\"22\"}}")
                .on("PATCH", "A_OutbDeliveryHeader('80000305')", 204, "");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", t), "PL01");

        assertEquals("80000305", c.creaConsegna(righe(), new ConnettoreSap.Trasporto("22", "AB123CD")));

        var chiamate = t.received().stream().map(r -> r.method() + " " + r.url()).toList();
        int partner = indice(chiamate, "POST", "/to_Partner");
        int consegna = indice(chiamate, "POST", "A_OutbDeliveryHeader");
        assertTrue(partner >= 0 && partner < consegna, "lo spedizioniere va sull'ordine PRIMA della consegna: " + chiamate);
        assertTrue(t.received().get(partner).body().contains("\"CR\"") && t.received().get(partner).body().contains("\"22\""));
        assertTrue(chiamate.stream().anyMatch(x -> x.startsWith("PATCH") && x.contains("A_OutbDeliveryHeader('80000305')")),
                "targa sulla consegna");
    }

    @Test
    void spedizioniereGiaGiustoNonSiRiscriveEOrdineBloccatoFermaLaConsegna() {
        RecordedTransport gia = sapDel6Dicembre().on("GET", "A_SalesOrder('645')/to_Partner", 200,
                "{\"d\":{\"results\":[{\"PartnerFunction\":\"CR\",\"PartnerFunctionInternalCode\":\"SP\",\"Supplier\":\"0000000022\"}]}}");
        ConnettoreSapPe c = new ConnettoreSapPe(new S4System("TEST", "https://x", gia), "PL01");
        c.creaConsegna(righe(), new ConnettoreSap.Trasporto("22", null));
        assertTrue(gia.received().stream().noneMatch(r -> r.url().contains("to_Partner") && !"GET".equals(r.method())),
                "gia' lui: nessuna scrittura sull'ordine");

        RecordedTransport bloccato = sapDel6Dicembre()
                .on("GET", "A_SalesOrder('645')/to_Partner", 200, "{\"d\":{\"results\":[]}}")
                .on("POST", "A_SalesOrder('645')/to_Partner", 400,
                        "{\"error\":{\"message\":{\"value\":\"Sales order 645 is being processed by user ROSSI\"}}}");
        ConnettoreSapPe c2 = new ConnettoreSapPe(new S4System("TEST", "https://x", bloccato), "PL01");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> c2.creaConsegna(righe(), new ConnettoreSap.Trasporto("22", null)));
        assertTrue(e.getMessage().contains("ordine 645"), e.getMessage());
        assertTrue(bloccato.received().stream().noneMatch(r -> "POST".equals(r.method()) && r.url().contains("A_OutbDeliveryHeader")),
                "consegna non creata");
    }

    private static int indice(List<String> chiamate, String metodo, String pezzo) {
        for (int i = 0; i < chiamate.size(); i++) {
            if (chiamate.get(i).startsWith(metodo) && chiamate.get(i).contains(pezzo)) return i;
        }
        return -1;
    }
}
