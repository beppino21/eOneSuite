package it.eone.carico.connector.s4public;

import com.fasterxml.jackson.databind.JsonNode;
import it.eone.carico.core.modello.RiferimentoSchedulazione;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Ricerca delle Freight Unit generate da un ordine di vendita.
 *
 * <p><b>Verificato</b> su Lamplast (dic. 2026): servizio {@code api_freightunit} (scenario SAP_COM_0908),
 * filtro {@code TranspBaseDocument eq '623' and TranspBaseDocumentType eq '114'}, numero ordine senza zeri.</p>
 *
 * <p><b>Da allineare</b> al $metadata del servizio: percorso esatto, nome dell'entita' item e dei campi
 * (TranspOrdItemCategory, TranspOrdItemGrossWeight, ...) sono scritti a memoria dello schema TM.</p>
 *
 * <p><b>Da verificare</b>: che {@code TranspBaseDocumentItem = '100001'} significhi posizione 10 + schedulazione 0001
 * (test con due schedulazioni sulla stessa posizione).</p>
 */
public class FreightUnitLookup {

    static final String FU = "/sap/opu/odata4/sap/api_freightunit/srvd_a2x/sap/freightunit/0001";

    /** Freight Unit di una schedulazione, con pesi letti come BigDecimal arrotondati a 3 decimali. */
    public record FreightUnit(String uuid, String numero, String rifBaseDocumentItem,
                              BigDecimal pesoLordo, String unitaPeso) {
    }

    private final ODataClient odata;

    public FreightUnitLookup(ODataClient odata) {
        this.odata = Objects.requireNonNull(odata);
    }

    public List<FreightUnit> perOrdine(String ordine) {
        String filtro = "TranspBaseDocument eq " + ODataClient.lit(ordine) + " and TranspBaseDocumentType eq '114'";
        String percorso = FU + "/FreightUnitItem?$filter=" + ODataClient.enc(filtro);
        return odata.getCollezione(percorso).stream()
                .filter(n -> "PRD".equals(n.path("TranspOrdItemCategory").asText()))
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

    private static FreightUnit mappa(JsonNode n) {
        return new FreightUnit(n.path("TransportationOrderUUID").asText(), n.path("TransportationOrder").asText(),
                n.path("TranspBaseDocumentItem").asText(), ODataClient.decimale(n.get("TranspOrdItemGrossWeight")),
                n.path("TranspOrdItemGrossWeightUnit").asText());
    }
}
