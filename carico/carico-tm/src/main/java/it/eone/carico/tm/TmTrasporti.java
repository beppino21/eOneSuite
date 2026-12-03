package it.eone.carico.tm;

import com.fasterxml.jackson.databind.JsonNode;
import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.Trasporti;
import it.eone.carico.connector.s4public.FreightUnitLookup;
import it.eone.carico.connector.s4public.ODataClient;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Integrazione opzionale con SAP TM (S/4HANA Cloud PE) tramite {@code api_freightorder}.
 *
 * <p>Sequenza prevista allo stato 4: CreateFreightOrder, AssignFreightUnit (le FU delle righe),
 * PATCH dei pesi stimati sugli item, CalculateTransportationCharges.
 * Allo stato 6: PATCH dei pesi effettivi dei colli e ricalcolo del costo.</p>
 *
 * <p><b>Stato:</b> scheletro. Nomi delle azioni dal $metadata (verificati); payload e nomi dei parametri
 * <u>da provare</u>. La PATCH di {@code TranspOrdItemGrossWeight} e' il test aperto n. 1 del documento di
 * architettura: se TM non la accetta o la sovrascrive, questo adattatore va ripensato.</p>
 */
public class TmTrasporti implements Trasporti {

    static final String FO = "/sap/opu/odata4/sap/api_freightorder/srvd_a2x/sap/freightorder/0001";
    static final String NS = "com.sap.gateway.srvd_a2x.api_freightorder.v0001";

    private final ODataClient odata;
    private final FreightUnitLookup fu;
    private final String tipoFreightOrder;

    public TmTrasporti(ODataClient odata, String tipoFreightOrder) {
        this.odata = Objects.requireNonNull(odata);
        this.fu = new FreightUnitLookup(odata);
        this.tipoFreightOrder = Objects.requireNonNull(tipoFreightOrder);
    }

    @Override
    public Optional<String> creaOrdineTrasporto(Viaggio v) {
        List<String> uuidFu = new ArrayList<>();
        for (Bpm b : v.bpm()) {
            for (RigaBpm r : b.righe()) {
                fu.perSchedulazione(r.schedulazione()).ifPresent(f -> {
                    r.collegaFreightUnit(f.uuid());
                    uuidFu.add(f.uuid());
                });
            }
        }
        if (uuidFu.isEmpty()) {
            return Optional.empty(); // nessuna FU (quantita' non confermate): niente Freight Order
        }
        Map<String, Object> crea = new LinkedHashMap<>();
        crea.put("TransportationOrderType", tipoFreightOrder);   // TODO: nomi parametri da $metadata
        v.vettore().ifPresent(c -> crea.put("Carrier", c));
        JsonNode fo = odata.post(FO + "/FreightOrder/" + NS + ".CreateFreightOrder", crea).corpo();
        String uuidFo = fo.path("TransportationOrderUUID").asText();

        for (String u : uuidFu) {
            ODataClient.Risposta testata = odata.get(FO + "/FreightOrder(" + uuidFo + ")");
            odata.azione(FO + "/FreightOrder(" + uuidFo + ")/" + NS + ".AssignFreightUnit", testata.etag(),
                    Map.of("FreightUnitUUID", u));            // TODO: nome parametro da verificare
        }
        // TODO: PATCH pesi stimati sugli item (vedi aggiornaPesoItem) - test aperto n. 1
        return Optional.of(uuidFo);
    }

    @Override
    public void aggiornaPesiEffettivi(Viaggio v) {
        String uuidFo = v.freightOrderUuid().orElse(null);
        if (uuidFo == null) {
            return;
        }
        for (Bpm b : v.bpm()) {
            for (RigaBpm r : b.righe()) {
                BigDecimal peso = v.colli().stream()
                        .filter(k -> k.idBpm() == b.id().orElseThrow() && k.riga() == r.riga())
                        .map(Collo::pesoLordoKg).reduce(BigDecimal.ZERO, BigDecimal::add);
                if (peso.signum() > 0 && r.freightUnitUuid().isPresent()) {
                    aggiornaPesoItem(uuidFo, r.freightUnitUuid().get(), peso);
                }
            }
        }
    }

    /** PATCH del peso lordo sull'item del Freight Order che deriva dalla FU. Con If-Match. */
    void aggiornaPesoItem(String uuidFo, String uuidFu, BigDecimal pesoKg) {
        // TODO: individuare l'item del FO collegato alla FU (campo di collegamento da $metadata)
        String filtro = "TransportationOrderUUID eq " + uuidFo;
        for (JsonNode item : odata.getCollezione(FO + "/FreightOrderItem?$filter=" + ODataClient.enc(filtro))) {
            if (!"PRD".equals(item.path("TranspOrdItemCategory").asText())) {
                continue;
            }
            String percorso = FO + "/FreightOrderItem(" + item.path("TransportationOrderItemUUID").asText() + ")";
            ODataClient.Risposta letto = odata.get(percorso);
            odata.patch(percorso, letto.etag(), Map.of(
                    "TranspOrdItemGrossWeight", pesoKg,
                    "TranspOrdItemGrossWeightUnit", "KG"));
        }
    }

    @Override
    public Optional<Costo> calcolaCosto(Viaggio v) {
        String uuidFo = v.freightOrderUuid().orElse(null);
        if (uuidFo == null) {
            return Optional.empty();
        }
        String percorso = FO + "/FreightOrder(" + uuidFo + ")";
        ODataClient.Risposta testata = odata.get(percorso);
        odata.azione(percorso + "/" + NS + ".CalculateTransportationCharges", testata.etag(), null);
        // TODO: leggere il totale dagli oneri (entita' charge: nome e campi da $metadata)
        JsonNode dopo = odata.get(percorso).corpo();
        BigDecimal importo = ODataClient.decimale(dopo.get("TranspChargeTotalAmount"));
        return importo == null ? Optional.empty()
                : Optional.of(new Costo(importo, dopo.path("TranspChargeCurrency").asText("EUR")));
    }
}
