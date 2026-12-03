package it.eone.carico.connector.s4public;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.connector.s4public.S4System;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static it.eone.connector.s4public.S4System.text;

/**
 * Freight Unit generate da un ordine di vendita.
 *
 * <p><b>Verificato</b> su Lamplast (dic. 2026): servizio {@code api_freightunit} (SAP_COM_0908), filtro
 * {@code TranspBaseDocument eq '623' and TranspBaseDocumentType eq '114'}, numero d'ordine senza zeri.</p>
 * <p><b>Da allineare</b> al $metadata: nome dell'entita' item e dei campi (scritti a memoria dello schema TM).</p>
 * <p><b>Da verificare</b>: {@code TranspBaseDocumentItem = '100001'} = posizione 10 + schedulazione 0001.</p>
 */
public class FreightUnitLookup {

    static final String FU = "/sap/opu/odata4/sap/api_freightunit/srvd_a2x/sap/freightunit/0001/";

    public record FreightUnit(String uuid, String numero, String rifBaseDocumentItem,
                              BigDecimal pesoLordo, String unitaPeso) {
    }

    private final S4System s4;

    public FreightUnitLookup(S4System s4) {
        this.s4 = Objects.requireNonNull(s4);
    }

    public List<FreightUnit> perOrdine(String ordine) {
        String filtro = "TranspBaseDocument eq " + S4System.lit(ordine) + " and TranspBaseDocumentType eq '114'";
        return s4.getCollection(FU + "FreightUnitItem?$filter=" + S4System.enc(filtro)).stream()
                .filter(n -> "PRD".equals(text(n, "TranspOrdItemCategory")))
                .map(FreightUnitLookup::mappa)
                .toList();
    }

    public Optional<FreightUnit> perSchedulazione(RiferimentoSchedulazione s) {
        String atteso = chiaveItem(s);
        return perOrdine(s.ordine()).stream().filter(f -> atteso.equals(f.rifBaseDocumentItem())).findFirst();
    }

    /** Ipotesi da confermare: posizione * 10000 + schedulazione (10 / 0001 -> 100001). */
    static String chiaveItem(RiferimentoSchedulazione s) {
        return String.valueOf(Long.parseLong(s.posizione()) * 10000 + Long.parseLong(s.schedulazione()));
    }

    private static FreightUnit mappa(Map<String, Object> n) {
        return new FreightUnit(text(n, "TransportationOrderUUID"), text(n, "TransportationOrder"),
                text(n, "TranspBaseDocumentItem"), S4System.decimal(n.get("TranspOrdItemGrossWeight"), 3),
                text(n, "TranspOrdItemGrossWeightUnit"));
    }
}
