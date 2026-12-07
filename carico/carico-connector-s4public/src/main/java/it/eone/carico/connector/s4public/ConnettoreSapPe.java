package it.eone.carico.connector.s4public;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.WriteResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static it.eone.connector.s4public.S4System.enc;
import static it.eone.connector.s4public.S4System.lit;
import static it.eone.connector.s4public.S4System.text;

/**
 * Operazioni del carico su S/4HANA Cloud Public, sopra il connettore comune {@link S4System}.
 *
 * <p><b>Stato:</b> letture del cruscotto verificate il 7/12 sul tenant di test (risposte registrate nei test);
 * consegna verificata il 6/12 con Postman, da portare qui.</p>
 * <ul>
 *   <li>Ordini e schedulazioni: {@code API_SALES_ORDER_SRV} / {@code A_SalesOrder} con partner, posizioni e schedulazioni</li>
 *   <li>Zona del destinatario: {@code API_BUSINESS_PARTNER} / {@code A_BusinessPartnerAddress}</li>
 *   <li>Stock E e stock libero: {@code API_MATERIAL_STOCK_SRV} / {@code A_MatlStkInAcctMod} (SAP_COM_0164)</li>
 *   <li>Consegne e uscita merci: {@code API_OUTBOUND_DELIVERY_SRV;v=0002} (SAP_COM_0106)</li>
 * </ul>
 */
public class ConnettoreSapPe implements ConnettoreSap {

    static final String SO = "/sap/opu/odata/sap/API_SALES_ORDER_SRV/";
    static final String STOCK = "/sap/opu/odata/sap/API_MATERIAL_STOCK_SRV/";
    static final String DLV = "/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002/";
    static final String BP = "/sap/opu/odata/sap/API_BUSINESS_PARTNER/";

    private final S4System s4;
    private final String stabilimento;

    public ConnettoreSapPe(S4System s4, String stabilimento) {
        this.s4 = Objects.requireNonNull(s4);
        this.stabilimento = stabilimento;
    }

    /**
     * Schedulazioni aperte per il cruscotto (verificato il 7/12 sul tenant di test, risposte registrate).
     *
     * <p>Una sola lettura degli ordini non ancora consegnati del tutto, con partner, posizioni e schedulazioni;
     * i filtri di posizione (stabilimento, punto di spedizione) e di data si applicano qui, perche' l'API non
     * filtra la testata sui campi della posizione.</p>
     *
     * <p><b>Quantita' aperta</b> (regola confermata il 7/12): conta la schedulazione <i>richiesta</i> (quantita' e
     * data dell'MRP), non quella confermata, perche' SAP mette conferme e consegnato su una riga sola. Il consegnato
     * della posizione si scala dalle schedulazioni piu' vecchie; quello che resta e' aperto e va in
     * {@code quantitaConfermata}.</p>
     *
     * <p><b>Itinerario:</b> l'API dell'ordine non lo espone (si determina in consegna): resta null. Al suo posto
     * c'e' la zona di trasporto del destinatario, letta dal business partner.</p>
     */
    @Override
    public List<SchedulazioneAperta> schedulazioniAperte(FiltroSchedulazioni f) {
        StringBuilder filtro = new StringBuilder("OverallDeliveryStatus ne 'C'");
        if (f.committente() != null) {
            filtro.append(" and SoldToParty eq ").append(lit(f.committente()));
        }
        String stab = f.stabilimento() != null ? f.stabilimento() : stabilimento;
        Map<String, String> zone = new HashMap<>();
        List<SchedulazioneAperta> out = new ArrayList<>();
        for (Map<String, Object> o : s4.getCollection(SO + "A_SalesOrder?$format=json&$top=500&$filter=" + enc(filtro.toString())
                + "&$expand=to_Partner,to_Item,to_Item/to_ScheduleLine")) {
            String destinatario = destinatario(o);
            if (f.destinatario() != null && !f.destinatario().equals(destinatario)) {
                continue;
            }
            String zona = destinatario.isEmpty() ? null : zone.computeIfAbsent(destinatario, this::zonaDiTrasporto);
            if (f.zona() != null && !f.zona().equals(zona)) {
                continue;
            }
            for (Map<String, Object> i : risultati(o.get("to_Item"))) {
                if ("C".equals(text(i, "DeliveryStatus")) || !text(i, "SalesDocumentRjcnReason").isEmpty()
                        || (stab != null && !stab.equals(text(i, "ProductionPlant")))
                        || (f.puntoSpedizione() != null && !f.puntoSpedizione().equals(text(i, "ShippingPoint")))) {
                    continue;
                }
                for (Aperta a : aperte(risultati(i.get("to_ScheduleLine")))) {
                    LocalDate data = a.data();
                    if ((f.dataDa() != null && (data == null || data.isBefore(f.dataDa())))
                            || (f.dataA() != null && (data == null || data.isAfter(f.dataA())))) {
                        continue;
                    }
                    out.add(new SchedulazioneAperta(
                            new RiferimentoSchedulazione(text(o, "SalesOrder"), text(i, "SalesOrderItem"), a.numero()),
                            text(o, "SoldToParty"), destinatario, text(i, "Material"), text(i, "SalesOrderItemText"),
                            a.richiesta(), a.aperta(), text(i, "OrderQuantityUnit"), data, text(o, "SalesOrderType"),
                            text(i, "ProductionPlant"), text(i, "ShippingPoint"), null, zona,
                            text(o, "ShippingCondition"), text(o, "PurchaseOrderByCustomer"),
                            pesoLordoPerQuantita(i, a.aperta())));
                }
            }
        }
        return out;
    }

    /** Schedulazione richiesta con la sua parte ancora aperta. */
    record Aperta(String numero, LocalDate data, BigDecimal richiesta, BigDecimal aperta) {
    }

    /**
     * Regola della quantita' aperta: le schedulazioni richieste (quantita' > 0) in ordine di data e numero;
     * il consegnato totale della posizione si scala dalla piu' vecchia. Restituisce solo quelle con un resto.
     */
    static List<Aperta> aperte(List<Map<String, Object>> schedulazioni) {
        BigDecimal consegnato = BigDecimal.ZERO;
        List<Map<String, Object>> richieste = new ArrayList<>();
        for (Map<String, Object> s : schedulazioni) {
            BigDecimal c = S4System.decimal(s.get("DeliveredQtyInOrderQtyUnit"));
            if (c != null) {
                consegnato = consegnato.add(c);
            }
            BigDecimal q = S4System.decimal(s.get("ScheduleLineOrderQuantity"));
            if (q != null && q.signum() > 0) {
                richieste.add(s);
            }
        }
        richieste.sort(Comparator.comparing((Map<String, Object> s) -> data(s.get("RequestedDeliveryDate")),
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(s -> numero(text(s, "ScheduleLine"))));
        List<Aperta> out = new ArrayList<>();
        for (Map<String, Object> s : richieste) {
            BigDecimal q = S4System.decimal(s.get("ScheduleLineOrderQuantity"));
            BigDecimal scalato = consegnato.min(q);
            consegnato = consegnato.subtract(scalato);
            BigDecimal resto = q.subtract(scalato);
            if (resto.signum() > 0) {
                out.add(new Aperta(text(s, "ScheduleLine"), data(s.get("RequestedDeliveryDate")), q, resto));
            }
        }
        return out;
    }

    /**
     * Peso lordo SAP (anagrafica) riportato alla quantita' da caricare: l'ordine lo da' per posizione, non per
     * schedulazione, quindi si ripartisce in proporzione. Null se il peso non e' in kg o manca la quantita'.
     */
    static BigDecimal pesoLordoPerQuantita(Map<String, Object> posizione, BigDecimal quantita) {
        BigDecimal lordo = S4System.decimal(posizione.get("ItemGrossWeight"));
        BigDecimal ordinata = S4System.decimal(posizione.get("RequestedQuantity"));
        if (lordo == null || ordinata == null || ordinata.signum() <= 0 || quantita == null
                || !"KG".equals(text(posizione, "ItemWeightUnit"))) {
            return null;
        }
        return lordo.multiply(quantita).divide(ordinata, 3, java.math.RoundingMode.HALF_UP);
    }

    /** Zona di trasporto del business partner (indirizzo standard); null se non c'e'. */
    private String zonaDiTrasporto(String businessPartner) {
        for (Map<String, Object> a : s4.getCollection(BP + "A_BusinessPartnerAddress?$format=json&$filter="
                + enc("BusinessPartner eq " + lit(businessPartner)))) {
            String z = text(a, "TransportZone");
            if (!z.isEmpty()) {
                return z;
            }
        }
        return null;
    }

    /** Destinatario merce dai partner di testata: funzione SH (interna WE). */
    private static String destinatario(Map<String, Object> ordine) {
        for (Map<String, Object> p : risultati(ordine.get("to_Partner"))) {
            String fn = text(p, "PartnerFunction");
            if ("SH".equals(fn) || "WE".equals(fn) || "WE".equals(text(p, "PartnerFunctionInternalCode"))) {
                return text(p, "Customer");
            }
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> risultati(Object navigazione) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (navigazione instanceof Map<?, ?> m && m.get("results") instanceof List<?> l) {
            for (Object x : l) {
                if (x instanceof Map<?, ?> r) {
                    out.add((Map<String, Object>) r);
                }
            }
        }
        return out;
    }

    /** Data OData V2 {@code /Date(1796342400000)/} come giorno UTC; null se assente. */
    static LocalDate data(Object v) {
        if (v == null) {
            return null;
        }
        String t = v.toString();
        int a = t.indexOf('('), b = t.indexOf(')');
        if (a < 0 || b < a) {
            return null;
        }
        String ms = t.substring(a + 1, b);
        int segno = Math.max(ms.indexOf('+', 1), ms.indexOf('-', 1));
        if (segno > 0) {
            ms = ms.substring(0, segno);
        }
        return Instant.ofEpochMilli(Long.parseLong(ms)).atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static long numero(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    @Override
    public List<StockPartita> stockSuOrdine(String ordine, String posizione) {
        // Niente filtro sullo stabilimento configurato: lo stock E appartiene alla posizione d'ordine, che ha gia'
        // il suo stabilimento. Con il filtro, uno stabilimento configurato diverso (es. la societa' al posto della
        // divisione) rendeva "scoperte" righe che non lo erano (7/12, ordine 637).
        String filtro = "InventorySpecialStockType eq 'E' and SDDocument eq " + lit(ordine)
                + " and SDDocumentItem eq " + lit(posizione);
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
    public BigDecimal stockLibero(String materiale, String stabilimento) {
        // Verificato il 7/12: stock speciale vuoto e utilizzabile ('01') restituisce solo lo stock libero.
        String filtro = "Material eq " + lit(materiale) + " and InventorySpecialStockType eq '' and InventoryStockType eq '01'"
                + (stabilimento == null ? "" : " and Plant eq " + lit(stabilimento));
        BigDecimal totale = BigDecimal.ZERO;
        for (Map<String, Object> n : s4.getCollection(STOCK + "A_MatlStkInAcctMod?$format=json&$filter=" + enc(filtro))) {
            BigDecimal qta = S4System.decimal(n.get("MatlWrhsStkQtyInMatlBaseUnit"));
            if (qta != null) {
                totale = totale.add(qta);
            }
        }
        return totale;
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
