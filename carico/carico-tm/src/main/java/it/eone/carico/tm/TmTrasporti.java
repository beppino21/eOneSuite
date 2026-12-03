package it.eone.carico.tm;

import it.eone.carico.connector.s4public.FreightUnitLookup;
import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.Trasporti;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.WriteResult;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static it.eone.connector.s4public.S4System.text;

/**
 * Integrazione opzionale con SAP TM (S/4HANA Cloud PE) tramite {@code api_freightorder}, sopra il connettore comune.
 *
 * <p>Stato 4: CreateFreightOrder, AssignFreightUnit per le FU delle righe, PATCH dei pesi stimati,
 * CalculateTransportationCharges. Stato 6: PATCH dei pesi effettivi dei colli e ricalcolo del costo.</p>
 *
 * <p><b>Stato:</b> scheletro. Nomi delle azioni dal $metadata (verificati); payload e parametri <u>da provare</u>.
 * La PATCH del peso sugli item e' l'unica strada rimasta per il peso corretto in TM (vedi
 * "peso-lordo-tm-stato-2608"): test aperto n. 1.</p>
 */
public class TmTrasporti implements Trasporti {

    static final String FO = "/sap/opu/odata4/sap/api_freightorder/srvd_a2x/sap/freightorder/0001/";
    static final String NS = "com.sap.gateway.srvd_a2x.api_freightorder.v0001";

    private final S4System s4;
    private final FreightUnitLookup fu;
    private final String tipoFreightOrder;

    public TmTrasporti(S4System s4, String tipoFreightOrder) {
        this.s4 = Objects.requireNonNull(s4);
        this.fu = new FreightUnitLookup(s4);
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
            return Optional.empty();   // nessuna FU (quantita' non confermate): niente Freight Order
        }
        Map<String, Object> crea = new LinkedHashMap<>();
        crea.put("TransportationOrderType", tipoFreightOrder);   // TODO: nomi dei parametri dal $metadata
        v.vettore().ifPresent(c -> crea.put("Carrier", c));
        WriteResult creato = s4.action(FO + "FreightOrder/" + NS + ".CreateFreightOrder", null, crea);
        richiedi(creato, "creazione Freight Order per il Viaggio " + v.id().orElse(null));
        String uuidFo = text(creato.data(), "TransportationOrderUUID");

        for (String u : uuidFu) {
            String percorso = FO + "FreightOrder(" + uuidFo + ")";
            S4System.Entity testata = s4.read(percorso);
            richiedi(s4.action(percorso + "/" + NS + ".AssignFreightUnit", testata.etag(),
                    Map.of("FreightUnitUUID", u)), "assegnazione FU " + u);   // TODO: nome parametro da verificare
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

    /** PATCH del peso lordo sull'item del Freight Order derivato dalla FU; un 412 si ritenta una volta. */
    void aggiornaPesoItem(String uuidFo, String uuidFu, BigDecimal pesoKg) {
        // TODO: individuare l'item del FO collegato alla FU (campo di collegamento dal $metadata)
        String filtro = "TransportationOrderUUID eq " + uuidFo;
        for (Map<String, Object> item : s4.getCollection(FO + "FreightOrderItem?$filter=" + S4System.enc(filtro))) {
            if (!"PRD".equals(text(item, "TranspOrdItemCategory"))) {
                continue;
            }
            String percorso = FO + "FreightOrderItem(" + text(item, "TransportationOrderItemUUID") + ")";
            Map<String, Object> peso = Map.of("TranspOrdItemGrossWeight", pesoKg, "TranspOrdItemGrossWeightUnit", "KG");
            WriteResult r = s4.patch(percorso, s4.read(percorso).etag(), peso);
            if (r.conflict()) {
                r = s4.patch(percorso, s4.read(percorso).etag(), peso);
            }
            richiedi(r, "peso dell'item " + percorso);
        }
    }

    @Override
    public Optional<Costo> calcolaCosto(Viaggio v) {
        String uuidFo = v.freightOrderUuid().orElse(null);
        if (uuidFo == null) {
            return Optional.empty();
        }
        String percorso = FO + "FreightOrder(" + uuidFo + ")";
        richiedi(s4.action(percorso + "/" + NS + ".CalculateTransportationCharges", s4.read(percorso).etag(), null),
                "calcolo costi Freight Order " + uuidFo);
        // TODO: leggere il totale dagli oneri (entita' charge: nome e campi dal $metadata)
        Map<String, Object> dopo = s4.getJson(percorso);
        BigDecimal importo = S4System.decimal(dopo.get("TranspChargeTotalAmount"));
        return importo == null ? Optional.empty()
                : Optional.of(new Costo(importo, text(dopo, "TranspChargeCurrency").isEmpty()
                        ? "EUR" : text(dopo, "TranspChargeCurrency")));
    }

    /** Un esito non FATTO interrompe: per INCERTO il messaggio dice di verificare in SAP prima di ripetere. */
    private static void richiedi(WriteResult r, String cosa) {
        if (!r.done()) {
            throw new IllegalStateException("TM, " + cosa + ": " + r.outcome() + " - " + r.message());
        }
    }
}
