package it.eone.ewf.s4cloud;

import it.eone.ewf.service.sheet.DocumentSheet;
import it.eone.ewf.service.sheet.DocumentSheet.Column;
import it.eone.ewf.service.sheet.DocumentSheet.Field;
import it.eone.ewf.service.sheet.DocumentSheet.Fields;
import it.eone.ewf.service.sheet.DocumentSheet.Row;
import it.eone.ewf.service.sheet.DocumentSheet.Section;
import it.eone.ewf.service.sheet.DocumentSheet.Table;
import it.eone.ewf.service.spi.DocRef;
import it.eone.ewf.service.spi.DocumentSheets;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Scheda OdA" per S/4 Public, dai dati di API_PURCHASEORDER_2: stessa impaginazione della scheda on-premise
 * (DocumentSheet + SheetPdf), con i dati che l'API espone. Le descrizioni (fornitore, condizioni di pagamento...)
 * richiederebbero altre API: per ora si mostrano i codici.
 */
public final class S4PurchaseOrderSheets implements DocumentSheets {

    public static final String PO_VIEW = "ODA";

    private static final String SELECT = "PurchaseOrder,PurchaseOrderType,PurchaseOrderDate,CreatedByUser,CompanyCode,"
            + "PurchasingOrganization,PurchasingGroup,Supplier,DocumentCurrency,PaymentTerms,IncotermsClassification,"
            + "IncotermsLocation1,PurchasingProcessingStatus,CorrespncInternalReference,CorrespncExternalReference";
    private static final String EXPAND = "_PurchaseOrderItem($select=PurchaseOrderItem,PurchaseOrderItemText,Material,"
            + "Plant,OrderQuantity,PurchaseOrderQuantityUnit,NetPriceAmount,NetAmount,PurchasingDocumentDeletionCode)";

    private final PurchaseOrderApi api;

    public S4PurchaseOrderSheets(PurchaseOrderApi api) { this.api = api; }

    @Override
    public List<View> views(DocRef doc) {
        return S4PurchaseOrderAdapter.DOC_TYPE.equals(doc.docType()) ? List.of(new View(PO_VIEW, "Scheda OdA")) : List.of();
    }

    @Override
    @SuppressWarnings("unchecked")
    public DocumentSheet build(DocRef doc, String viewCode, Map<String, String> context) {
        if (!PO_VIEW.equals(viewCode)) throw new IllegalArgumentException("Vista " + viewCode + " non prevista");
        Map<String, Object> h = api.readJson(doc.documentKey(), SELECT, EXPAND);
        if (h == null) throw new IllegalStateException("OdA " + doc.documentKey() + " inesistente in S/4");
        String cur = s(h, "DocumentCurrency");
        List<Row> rows = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        if (h.get("_PurchaseOrderItem") instanceof List<?> items)
            for (Object o : items) {
                Map<String, Object> i = (Map<String, Object>) o;
                String del = s(i, "PurchasingDocumentDeletionCode");
                if (del != null && !del.isBlank()) continue;
                BigDecimal net = d(i, "NetAmount");
                if (net != null) total = total.add(net);
                rows.add(Row.of(s(i, "PurchaseOrderItem"), s(i, "Material"), s(i, "PurchaseOrderItemText"),
                        num(d(i, "OrderQuantity"), 0, 3), s(i, "PurchaseOrderQuantityUnit"), num(d(i, "NetPriceAmount"), 2, 2),
                        num(net, 2, 2), s(i, "Plant")));
            }
        List<Section> sections = new ArrayList<>();
        sections.add(new Fields("Ordine", 4, List.of(
                Field.of("Tipo", s(h, "PurchaseOrderType")),
                Field.of("Data documento", date(s(h, "PurchaseOrderDate"))),
                Field.of("Società", s(h, "CompanyCode")),
                Field.of("Divisa", cur),
                Field.of("Org. acquisti", s(h, "PurchasingOrganization")),
                Field.of("Gruppo acquisti", s(h, "PurchasingGroup")),
                Field.of("Creato da", s(h, "CreatedByUser")),
                Field.of("Valore netto", rows.isEmpty() ? "" : num(total, 2, 2) + " " + cur),
                Field.of("Fornitore", s(h, "Supplier")),
                Field.of("Condizioni di pagamento", s(h, "PaymentTerms")),
                Field.wide("Resa (Incoterms)", join(" ", s(h, "IncotermsClassification"), s(h, "IncotermsLocation1")), 2),
                Field.wide("Nostro riferimento", s(h, "CorrespncInternalReference"), 2),
                Field.wide("Vostro riferimento", s(h, "CorrespncExternalReference"), 2))));
        sections.add(new Table("Posizioni", List.of(
                Column.center("Pos.", 6), Column.left("Materiale", 18), Column.left("Descrizione", 28),
                Column.right("Quantità", 10), Column.center("UM", 6), Column.right("Prezzo", 12),
                Column.right("Valore", 13), Column.center("Div.", 7)),
                rows, List.of("", "", "Totale", "", "", "", num(total, 2, 2), ""), "Nessuna posizione attiva."));
        String n = s(h, "PurchaseOrder");
        return new DocumentSheet("Ordine d'acquisto " + n, "Società " + s(h, "CompanyCode") + " - S/4HANA Cloud",
                "OdA " + n, sections);
    }

    private static String s(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : v.toString();
    }

    private static BigDecimal d(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v instanceof BigDecimal b ? b : v == null ? null : new BigDecimal(v.toString());
    }

    static String num(BigDecimal b, int minDec, int maxDec) {
        if (b == null) return "";
        DecimalFormat f = new DecimalFormat("#,##0" + (maxDec == 0 ? "" : "." + "0".repeat(minDec) + "#".repeat(maxDec - minDec)),
                DecimalFormatSymbols.getInstance(Locale.ITALY));
        return f.format(b);
    }

    static String date(String iso) {
        if (iso == null || iso.isBlank()) return "";
        try {
            return LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        } catch (RuntimeException e) {
            return iso;
        }
    }

    private static String join(String sep, String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) if (p != null && !p.isBlank()) b.append(b.length() == 0 ? "" : sep).append(p);
        return b.toString();
    }
}
