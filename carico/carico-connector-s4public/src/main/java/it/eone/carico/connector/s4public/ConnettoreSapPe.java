package it.eone.carico.connector.s4public;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.WriteResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static it.eone.connector.s4public.S4System.enc;
import static it.eone.connector.s4public.S4System.lit;
import static it.eone.connector.s4public.S4System.text;

/**
 * Operazioni del carico su S/4HANA Cloud Public, sopra il connettore comune {@link S4System}.
 *
 * <p><b>Stato:</b> scheletro. Servizi e filtri sono quelli previsti ma <u>non ancora provati su Lamplast</u>
 * (a differenza delle API Freight Unit, gia' verificate): vanno validati con Postman.</p>
 * <ul>
 *   <li>Schedulazioni: {@code API_SALES_ORDER_SRV} / {@code A_SalesOrderScheduleLine} (SAP_COM_0109)</li>
 *   <li>Stock E: {@code API_MATERIAL_STOCK_SRV} / {@code A_MatlStkInAcctMod}, InventorySpecialStockType 'E' (SAP_COM_0164)</li>
 *   <li>Consegne e uscita merci: {@code API_OUTBOUND_DELIVERY_SRV;v=0002} (SAP_COM_0106)</li>
 * </ul>
 */
public class ConnettoreSapPe implements ConnettoreSap {

    static final String SO = "/sap/opu/odata/sap/API_SALES_ORDER_SRV/";
    static final String STOCK = "/sap/opu/odata/sap/API_MATERIAL_STOCK_SRV/";
    static final String DLV = "/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002/";

    private final S4System s4;
    private final String stabilimento;

    public ConnettoreSapPe(S4System s4, String stabilimento) {
        this.s4 = Objects.requireNonNull(s4);
        this.stabilimento = stabilimento;
    }

    @Override
    public List<SchedulazioneAperta> schedulazioniAperte(FiltroSchedulazioni f) {
        // TODO verificare: il destinatario sta nei partner (WE) della testata; per lo scheletro si filtra dopo.
        StringBuilder filtro = new StringBuilder("OpenConfdDelivQtyInOrdQtyUnit gt 0");
        if (f.dataDa() != null) {
            filtro.append(" and RequestedDeliveryDate ge datetime'").append(f.dataDa()).append("T00:00:00'");
        }
        if (f.dataA() != null) {
            filtro.append(" and RequestedDeliveryDate le datetime'").append(f.dataA()).append("T00:00:00'");
        }
        List<SchedulazioneAperta> out = new ArrayList<>();
        for (Map<String, Object> n : s4.getCollection(SO + "A_SalesOrderScheduleLine?$format=json&$top=500&$filter="
                + enc(filtro.toString()))) {
            RiferimentoSchedulazione rif = new RiferimentoSchedulazione(text(n, "SalesOrder"),
                    text(n, "SalesOrderItem"), text(n, "ScheduleLine"));
            // TODO: materiale, descrizione, committente/destinatario e tipo ordine da posizione e testata
            out.add(new SchedulazioneAperta(rif, null, null, null, null,
                    S4System.decimal(n.get("ScheduleLineOrderQuantity")),
                    S4System.decimal(n.get("OpenConfdDelivQtyInOrdQtyUnit")),
                    text(n, "OrderQuantityUnit"), null, null));
        }
        return out;
    }

    @Override
    public List<StockPartita> stockSuOrdine(String ordine, String posizione) {
        String filtro = "InventorySpecialStockType eq 'E' and SDDocument eq " + lit(ordine)
                + " and SDDocumentItem eq " + lit(posizione)
                + (stabilimento == null ? "" : " and Plant eq " + lit(stabilimento));
        RiferimentoSchedulazione rif = new RiferimentoSchedulazione(ordine, posizione, "0");
        List<StockPartita> out = new ArrayList<>();
        for (Map<String, Object> n : s4.getCollection(STOCK + "A_MatlStkInAcctMod?$format=json&$filter=" + enc(filtro))) {
            BigDecimal qta = S4System.decimal(n.get("MatlWrhsStkQtyInMatlBaseUnit"));
            String tipoStock = text(n, "InventoryStockType");
            if (qta != null && qta.signum() > 0 && (tipoStock.isEmpty() || "01".equals(tipoStock))) {
                out.add(new StockPartita(rif, text(n, "Material"), text(n, "Batch"), qta, text(n, "MaterialBaseUnit")));
            }
        }
        return out;
    }

    @Override
    public void spostaDataSchedulazione(RiferimentoSchedulazione rif, LocalDate nuovaData) {
        // TODO: PATCH della data richiesta sulla posizione (V2) e riconferma ATP: da provare su PE
        throw new UnsupportedOperationException("spostaDataSchedulazione: da definire dopo il test su PE");
    }

    @Override
    public String creaConsegna(List<RigaConsegna> righe) {
        // TODO: POST A_OutbDeliveryHeader con to_DeliveryDocumentItem (ReferenceSDDocument/Item), split partite.
        //  Esito INCERTO: prima di ritentare cercare la consegna per riferimento all'ordine (idempotenza).
        throw new UnsupportedOperationException("creaConsegna: da implementare dopo i test Postman");
    }

    @Override
    public void registraUscitaMerci(String consegna) {
        WriteResult r = s4.action(DLV + "PostGoodsIssue?DeliveryDocument=" + enc(lit(consegna)), null, null);
        if (!r.done()) {
            throw new IllegalStateException("Uscita merci consegna " + consegna + " " + r.outcome() + ": " + r.message());
        }
    }
}
