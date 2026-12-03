package it.eone.carico.connector.s4public;

import com.fasterxml.jackson.databind.JsonNode;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static it.eone.carico.connector.s4public.ODataClient.enc;
import static it.eone.carico.connector.s4public.ODataClient.lit;

/**
 * Connettore verso S/4HANA Cloud Public Edition via API OData pubblicate.
 *
 * <p><b>Stato:</b> scheletro. Servizi e filtri indicati sotto sono quelli previsti ma
 * <u>non ancora provati su Lamplast</u> (a differenza delle API Freight Unit, gia' verificate):
 * vanno validati con Postman prima di considerarli definitivi.</p>
 *
 * <ul>
 *   <li>Schedulazioni: {@code API_SALES_ORDER_SRV} / {@code A_SalesOrderScheduleLine} (scenario SAP_COM_0109)</li>
 *   <li>Stock E: {@code API_MATERIAL_STOCK_SRV} / {@code A_MatlStkInAcctMod}, InventorySpecialStockType 'E'
 *       (scenario SAP_COM_0164)</li>
 *   <li>Consegne: {@code API_OUTBOUND_DELIVERY_SRV;v=0002} (scenario SAP_COM_0106)</li>
 * </ul>
 */
public class ConnettoreSapPe implements ConnettoreSap {

    static final String SO = "/sap/opu/odata/sap/API_SALES_ORDER_SRV";
    static final String STOCK = "/sap/opu/odata/sap/API_MATERIAL_STOCK_SRV";
    static final String DLV = "/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002";

    private final ODataClient odata;
    private final String stabilimento;

    public ConnettoreSapPe(ODataClient odata, String stabilimento) {
        this.odata = Objects.requireNonNull(odata);
        this.stabilimento = stabilimento;
    }

    @Override
    public List<SchedulazioneAperta> schedulazioniAperte(FiltroSchedulazioni f) {
        // TODO verificare: il filtro sul destinatario richiede il join con A_SalesOrderHeaderPartner (WE);
        //      per lo scheletro si legge la posizione via $expand e si filtra lato Java.
        StringBuilder filtro = new StringBuilder("OpenConfdDelivQtyInOrdQtyUnit gt 0");
        if (f.dataDa() != null) {
            filtro.append(" and RequestedDeliveryDate ge datetime'").append(f.dataDa()).append("T00:00:00'");
        }
        if (f.dataA() != null) {
            filtro.append(" and RequestedDeliveryDate le datetime'").append(f.dataA()).append("T00:00:00'");
        }
        String percorso = SO + "/A_SalesOrderScheduleLine?$format=json&$top=500&$filter=" + enc(filtro.toString());
        List<SchedulazioneAperta> out = new ArrayList<>();
        for (JsonNode n : odata.getCollezione(percorso)) {
            RiferimentoSchedulazione rif = new RiferimentoSchedulazione(n.path("SalesOrder").asText(),
                    n.path("SalesOrderItem").asText(), n.path("ScheduleLine").asText());
            // TODO: leggere materiale, descrizione, committente/destinatario e tipo ordine dalla posizione/testata
            out.add(new SchedulazioneAperta(rif, null, null, null, null,
                    ODataClient.decimale(n.get("ScheduleLineOrderQuantity")),
                    ODataClient.decimale(n.get("OpenConfdDelivQtyInOrdQtyUnit")),
                    n.path("OrderQuantityUnit").asText(), null, null));
        }
        return out;
    }

    @Override
    public List<StockPartita> stockSuOrdine(String ordine, String posizione) {
        String filtro = "InventorySpecialStockType eq 'E' and SDDocument eq " + lit(ordine)
                + " and SDDocumentItem eq " + lit(posizione)
                + (stabilimento == null ? "" : " and Plant eq " + lit(stabilimento));
        String percorso = STOCK + "/A_MatlStkInAcctMod?$format=json&$filter=" + enc(filtro);
        RiferimentoSchedulazione rif = new RiferimentoSchedulazione(ordine, posizione, "0");
        List<StockPartita> out = new ArrayList<>();
        for (JsonNode n : odata.getCollezione(percorso)) {
            BigDecimal qta = ODataClient.decimale(n.get("MatlWrhsStkQtyInMatlBaseUnit"));
            if (qta != null && qta.signum() > 0 && "01".equals(n.path("InventoryStockType").asText("01"))) {
                out.add(new StockPartita(rif, n.path("Material").asText(), n.path("Batch").asText(),
                        qta, n.path("MaterialBaseUnit").asText()));
            }
        }
        return out;
    }

    @Override
    public void spostaDataSchedulazione(RiferimentoSchedulazione rif, LocalDate nuovaData) {
        // TODO: PATCH su A_SalesOrderScheduleLine non e' ammessa per le date confermate;
        //      valutare PATCH di RequestedDeliveryDate sulla posizione (A_SalesOrderItem) e riconferma ATP.
        throw new UnsupportedOperationException("spostaDataSchedulazione: da definire dopo il test su PE");
    }

    @Override
    public String creaConsegna(List<RigaConsegna> righe) {
        // TODO: POST A_OutbDeliveryHeader con to_DeliveryDocumentItem (ReferenceSDDocument/Item),
        //      poi split partite (A_OutbDeliveryItem con HigherLvlItmOfBatSpltItm) e pesi effettivi.
        //      I pesi effettivi della consegna sono il punto in cui serve la BAdI LE_SHP_MODIFY_ITEM_WEIGHT_VOL
        //      oppure una PATCH dei pesi sulla posizione: da provare.
        throw new UnsupportedOperationException("creaConsegna: da implementare dopo i test Postman");
    }

    @Override
    public void registraUscitaMerci(String consegna) {
        // Function import V2: POST .../PostGoodsIssue?DeliveryDocument='...'
        odata.post(DLV + "/PostGoodsIssue?DeliveryDocument=" + enc(lit(consegna)), null);
    }
}
