package it.eone.carico.connector.s4public;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.DettaglioSchedulazione;
import it.eone.connector.s4public.S4Exception;
import it.eone.connector.s4public.S4System;
import it.eone.connector.s4public.S4System.Entity;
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
 *   <li>Ordini e schedulazioni: {@code API_SALES_ORDER_SRV} / {@code A_SalesOrder} con partner, posizioni e schedulazioni;
 *       scrive lo spedizioniere (partner CR) in testata prima della consegna (14/12): serve la scrittura sugli ordini</li>
 *   <li>Zona del destinatario: {@code API_BUSINESS_PARTNER} / {@code A_BusinessPartnerAddress}</li>
 *   <li>Stock E e stock libero: {@code API_MATERIAL_STOCK_SRV} / {@code A_MatlStkInAcctMod} (SAP_COM_0164)</li>
 *   <li>Consegne e uscita merci: {@code API_OUTBOUND_DELIVERY_SRV;v=0002} (SAP_COM_0106)</li>
 * </ul>
 */
public class ConnettoreSapPe implements ConnettoreSap {

    static final String SO = "/sap/opu/odata/sap/API_SALES_ORDER_SRV/";
    static final String STOCK = "/sap/opu/odata/sap/API_MATERIAL_STOCK_SRV/";
    private static final System.Logger LOG = System.getLogger(ConnettoreSapPe.class.getName());
    static final String DLV = "/sap/opu/odata/sap/API_OUTBOUND_DELIVERY_SRV;v=0002/";
    static final String PRODOTTI = "/sap/opu/odata/sap/API_PRODUCT_SRV/";
    static final String BP = "/sap/opu/odata/sap/API_BUSINESS_PARTNER/";

    private final S4System s4;
    private final String stabilimento;
    private final java.util.Set<String> tipiOrdine;

    public ConnettoreSapPe(S4System s4, String stabilimento) {
        this(s4, stabilimento, java.util.Set.of());
    }

    /**
     * @param tipiOrdine tipi d'ordine da preparare (es. OR, ZOR); vuoto = tutti. Il filtro va nella richiesta a
     *                   SAP: resi, omaggi e documenti che non si caricano non arrivano nemmeno
     */
    public ConnettoreSapPe(S4System s4, String stabilimento, java.util.Set<String> tipiOrdine) {
        this.s4 = Objects.requireNonNull(s4);
        this.stabilimento = stabilimento;
        this.tipiOrdine = tipiOrdine == null ? java.util.Set.of() : java.util.Set.copyOf(tipiOrdine);
    }

    /**
     * Posizioni aperte per il cruscotto (verificato il 7/12 sul tenant di test, risposte registrate). Dal 23/12 una
     * voce per <b>posizione d'ordine</b> (schedulazione {@link RiferimentoSchedulazione#POSIZIONE}): la consegna
     * creata dall'API prende la quantita' indicata anche dalle schedulazioni future (verificato sulla 709/10), quindi
     * la posizione e' l'unita' di lavoro; le schedulazioni restano come dettaglio. Data della voce = ultima
     * schedulazione aperta; i filtri di data si applicano a questa.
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
        if (!tipiOrdine.isEmpty()) {
            filtro.append(" and (").append(String.join(" or ", tipiOrdine.stream().sorted()
                    .map(t -> "SalesOrderType eq " + lit(t)).toList())).append(")");
        }
        String stab = f.stabilimento() != null ? f.stabilimento() : stabilimento;
        long t0 = System.nanoTime();
        List<Map<String, Object>> ordini = s4.getCollection(SO + "A_SalesOrder?$format=json&$filter=" + enc(filtro.toString())
                + "&$expand=to_Partner,to_Item,to_Item/to_ScheduleLine");
        long tOrdini = System.nanoTime();
        // Zone di tutti i destinatari in poche richieste, invece di una per destinatario.
        java.util.Set<String> destinatari = new java.util.LinkedHashSet<>();
        for (Map<String, Object> o : ordini) {
            String d = destinatario(o);
            if (!d.isEmpty() && (f.destinatario() == null || f.destinatario().equals(d))) {
                destinatari.add(d);
            }
        }
        Map<String, String> zone = zoneDiTrasporto(destinatari);
        long tZone = System.nanoTime();
        System.getLogger(ConnettoreSapPe.class.getName()).log(System.Logger.Level.INFO,
                "Ordini aperti: " + ordini.size() + " ordini in " + (tOrdini - t0) / 1_000_000 + " ms, zone di "
                        + destinatari.size() + " destinatari in " + (tZone - tOrdini) / 1_000_000 + " ms");
        List<SchedulazioneAperta> out = new ArrayList<>();
        for (Map<String, Object> o : ordini) {
            String destinatario = destinatario(o);
            if (f.destinatario() != null && !f.destinatario().equals(destinatario)) {
                continue;
            }
            String zona = destinatario.isEmpty() ? null : zone.get(destinatario);
            String bloccoTestata = bloccoTestata(o);
            if (f.zona() != null && !f.zona().equals(zona)) {
                continue;
            }
            for (Map<String, Object> i : risultati(o.get("to_Item"))) {
                if ("C".equals(text(i, "DeliveryStatus")) || !text(i, "SalesDocumentRjcnReason").isEmpty()
                        || (stab != null && !stab.equals(text(i, "ProductionPlant")))
                        || (f.puntoSpedizione() != null && !f.puntoSpedizione().equals(text(i, "ShippingPoint")))) {
                    continue;
                }
                SchedulazioneAperta p = posizione(o, i, destinatario, zona, bloccoTestata);
                LocalDate data = p.dataConsegna();
                if (p.quantitaDaCaricare().signum() <= 0
                        || (f.dataDa() != null && (data == null || data.isBefore(f.dataDa())))
                        || (f.dataA() != null && (data == null || data.isAfter(f.dataA())))) {
                    continue;
                }
                out.add(p);
            }
        }
        return out;
    }

    /**
     * Perche' SAP non consegnerebbe l'ordine: blocco di consegna in testata, credito non approvato
     * ({@code TotalCreditCheckStatus} B = respinto, C = approvato in parte). Null se libero.
     */
    static String bloccoTestata(Map<String, Object> ordine) {
        List<String> motivi = new ArrayList<>();
        String consegna = text(ordine, "DeliveryBlockReason");
        if (!consegna.isEmpty()) {
            motivi.add("blocco consegna " + consegna);
        }
        String credito = text(ordine, "TotalCreditCheckStatus");
        if ("B".equals(credito) || "C".equals(credito)) {
            motivi.add("credito non approvato");
        }
        return motivi.isEmpty() ? null : String.join(", ", motivi);
    }

    /** Blocco della testata piu' quello della singola schedulazione ({@code DelivBlockReasonForSchedLine}). */
    static String blocco(String testata, List<Map<String, Object>> linee, String numero) {
        String linea = linee.stream().filter(l -> numero.equals(text(l, "ScheduleLine")))
                .map(l -> text(l, "DelivBlockReasonForSchedLine")).filter(v -> !v.isEmpty()).findFirst().orElse(null);
        if (linea == null) {
            return testata;
        }
        String b = "blocco consegna schedulazione " + linea;
        return testata == null ? b : testata + ", " + b;
    }

    /**
     * Una posizione d'ordine come voce del cruscotto: quantita' = somma delle schedulazioni richieste, aperto = quello
     * che resta dopo il consegnato, data = ultima schedulazione aperta (prima = la piu' vicina), dettaglio di tutte
     * le schedulazioni richieste. Blocco: testata piu' quelli delle schedulazioni ancora aperte. Confermato da SAP:
     * somma di {@code ConfdOrderQtyByMatlAvailCheck} meno il consegnato (null se SAP non lo da').
     */
    SchedulazioneAperta posizione(Map<String, Object> o, Map<String, Object> i, String destinatario, String zona,
                                  String bloccoTestata) {
        List<Map<String, Object>> linee = risultati(i.get("to_ScheduleLine"));
        List<DettaglioSchedulazione> dettaglio = dettaglio(linee);
        BigDecimal richiesta = BigDecimal.ZERO, aperta = BigDecimal.ZERO, consegnata = BigDecimal.ZERO;
        LocalDate prima = null, ultima = null, ultimaRichiesta = null;
        List<String> blocchi = new ArrayList<>();
        if (bloccoTestata != null) blocchi.add(bloccoTestata);
        for (DettaglioSchedulazione d : dettaglio) {
            richiesta = richiesta.add(d.richiesta());
            consegnata = consegnata.add(d.consegnata());
            if (d.data() != null) ultimaRichiesta = d.data();
            if (d.aperta().signum() > 0) {
                aperta = aperta.add(d.aperta());
                if (prima == null) prima = d.data();
                if (d.data() != null) ultima = d.data();
                String b = blocco(null, linee, d.numero());
                if (b != null && !blocchi.contains(b)) blocchi.add(b);
            }
        }
        BigDecimal confermata = null;
        for (Map<String, Object> l : linee) {
            BigDecimal c = S4System.decimal(l.get("ConfdOrderQtyByMatlAvailCheck"));
            if (c != null) confermata = (confermata == null ? BigDecimal.ZERO : confermata).add(c);
        }
        if (confermata != null) {
            confermata = confermata.subtract(consegnata).max(BigDecimal.ZERO);
        }
        LocalDate data = ultima != null ? ultima : ultimaRichiesta;
        return new SchedulazioneAperta(
                RiferimentoSchedulazione.posizione(text(o, "SalesOrder"), text(i, "SalesOrderItem")),
                text(o, "SoldToParty"), destinatario, text(i, "Material"), text(i, "SalesOrderItemText"),
                richiesta, aperta, text(i, "OrderQuantityUnit"), data, text(o, "SalesOrderType"),
                text(i, "ProductionPlant"), text(i, "ShippingPoint"), null, zona,
                text(o, "ShippingCondition"), text(o, "PurchaseOrderByCustomer"),
                pesoLordoPerQuantita(i, aperta), blocchi.isEmpty() ? null : String.join(", ", blocchi),
                prima != null ? prima : data, dettaglio, confermata);
    }

    /**
     * Tutte le schedulazioni richieste (quantita' > 0) in ordine di data e numero, con il consegnato della posizione
     * scalato dalla piu' vecchia (regola del 7/12: SAP mette conferme e consegnato sulle righe di conferma).
     */
    static List<DettaglioSchedulazione> dettaglio(List<Map<String, Object>> schedulazioni) {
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
        List<DettaglioSchedulazione> out = new ArrayList<>();
        for (Map<String, Object> s : richieste) {
            BigDecimal q = S4System.decimal(s.get("ScheduleLineOrderQuantity"));
            BigDecimal scalato = consegnato.min(q);
            consegnato = consegnato.subtract(scalato);
            out.add(new DettaglioSchedulazione(text(s, "ScheduleLine"), data(s.get("RequestedDeliveryDate")), q,
                    scalato, q.subtract(scalato)));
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
        return dettaglio(schedulazioni).stream().filter(d -> d.aperta().signum() > 0)
                .map(d -> new Aperta(d.numero(), d.data(), d.richiesta(), d.aperta())).toList();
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
    /**
     * Ordine d'acquisto del cliente ({@code PurchaseOrderByCustomer} della testata) e codice materiale del cliente
     * ({@code MaterialByCustomer} della posizione), per le etichette: {@value #BLOCCO} ordini per richiesta.
     */
    @Override
    public Map<String, DatiClientePosizione> datiClienteDellePosizioni(java.util.Collection<RiferimentoSchedulazione> posizioni) {
        Map<String, List<String>> chiaviPerNormale = new HashMap<>();
        java.util.Set<String> ordini = new java.util.LinkedHashSet<>();
        for (RiferimentoSchedulazione p : posizioni) {
            chiaviPerNormale.computeIfAbsent(senzaZeri(p.ordine()) + "/" + senzaZeri(p.posizione()), k -> new ArrayList<>())
                    .add(p.ordine() + "/" + p.posizione());
            ordini.add(senzaZeri(p.ordine()));
        }
        List<String> lista = new ArrayList<>(ordini);
        // prima gli ordini (OdA del cliente, codice materiale del cliente, cliente e area di vendita) ...
        Map<String, String[]> letti = new HashMap<>();          // chiave BPM -> {OdA, cod. materiale, cliente, area, ufficio, gruppo merci}
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(o -> "SalesOrder eq " + lit(o)).toList());
            for (Map<String, Object> o : s4.getCollection(SO + "A_SalesOrder?$format=json&$filter=" + enc(filtro)
                    + "&$expand=to_Item")) {
                String ordine = senzaZeri(text(o, "SalesOrder"));
                String[] testata = {text(o, "PurchaseOrderByCustomer"), "", senzaZeri(text(o, "SoldToParty")),
                        areaVendite(text(o, "SalesOrganization"), text(o, "DistributionChannel"),
                                text(o, "OrganizationDivision")), text(o, "SalesOffice"), ""};
                for (Map<String, Object> it : risultati(o.get("to_Item"))) {
                    List<String> chiavi = chiaviPerNormale.get(ordine + "/" + senzaZeri(text(it, "SalesOrderItem")));
                    if (chiavi != null) {
                        String[] r = testata.clone();
                        r[1] = text(it, "MaterialByCustomer");
                        r[5] = text(it, "MaterialGroup");
                        chiavi.forEach(k -> letti.put(k, r));
                    }
                }
            }
        }
        // ... poi il nostro codice presso ciascun cliente, dai dati di vendita del cliente
        Map<String, String> nostroCodice = nostroCodicePressoClienti(
                letti.values().stream().map(r -> r[2]).filter(c -> !c.isEmpty()).distinct().toList());
        Map<String, DatiClientePosizione> out = new HashMap<>();
        letti.forEach((k, r) -> out.put(k, new DatiClientePosizione(r[0], r[1],
                nostroCodice.getOrDefault(r[2] + "|" + r[3], nostroCodice.getOrDefault(r[2], "")), r[4], r[5])));
        return out;
    }

    private static String areaVendite(String org, String canale, String divisione) {
        return (org == null ? "" : org.trim()) + "/" + (canale == null ? "" : canale.trim()) + "/"
                + (divisione == null ? "" : divisione.trim());
    }

    /**
     * "Nostro numero conto presso il cliente" ({@code AccountByCustomer} di {@code A_CustomerSalesArea}, KNVV-EIKTO di
     * R/3). Chiavi "cliente|org/canale/divisione" e, per ripiego, "cliente" (primo valore non vuoto). Se la lettura non
     * e' autorizzata si stampa senza: e' un dato dell'etichetta, non deve bloccarla.
     */
    private Map<String, String> nostroCodicePressoClienti(List<String> clienti) {
        Map<String, String> out = new HashMap<>();
        try {
            for (int i = 0; i < clienti.size(); i += BLOCCO) {
                List<String> blocco = clienti.subList(i, Math.min(clienti.size(), i + BLOCCO));
                String filtro = String.join(" or ", blocco.stream().map(c -> "Customer eq " + lit(c)).toList());
                for (Map<String, Object> a : s4.getCollection(BP + "A_CustomerSalesArea?$format=json"
                        + "&$select=Customer,SalesOrganization,DistributionChannel,Division,AccountByCustomer&$filter="
                        + enc(filtro))) {
                    String conto = text(a, "AccountByCustomer");
                    if (conto == null || conto.isBlank()) {
                        continue;
                    }
                    String cliente = senzaZeri(text(a, "Customer"));
                    out.put(cliente + "|" + areaVendite(text(a, "SalesOrganization"), text(a, "DistributionChannel"),
                            text(a, "Division")), conto.trim());
                    out.putIfAbsent(cliente, conto.trim());
                }
            }
        } catch (RuntimeException e) {
            System.getLogger(ConnettoreSapPe.class.getName()).log(System.Logger.Level.WARNING,
                    "Nostro codice presso i clienti non letto (A_CustomerSalesArea): " + e.getMessage());
        }
        return out;
    }

    /** Fornitore da {@code A_Supplier} (API_BUSINESS_PARTNER, gia' usata per gli indirizzi). */
    @Override
    public java.util.Optional<Fornitore> fornitore(String codice) {
        String c = codice == null ? "" : codice.trim();
        if (c.isEmpty()) {
            return java.util.Optional.empty();
        }
        for (Map<String, Object> n : s4.getCollection(BP + "A_Supplier?$format=json&$select=Supplier,SupplierName&$filter="
                + enc("Supplier eq " + lit(c)))) {
            return java.util.Optional.of(new Fornitore(text(n, "Supplier"), text(n, "SupplierName")));
        }
        return java.util.Optional.empty();
    }

    /**
     * Fornitori per codice esatto o parte del nome. OData V2 non ha un confronto senza maiuscole affidabile su tutti i
     * servizi: il nome si cerca com'e' scritto, in maiuscolo, in minuscolo, con l'iniziale maiuscola e con ogni parola
     * con l'iniziale maiuscola (15/12): "lc trasporti" trova "LC TRASPORTI", "Lc Trasporti", "lc trasporti".
     */
    @Override
    public List<Fornitore> cercaFornitori(String testo) {
        String t = testo == null ? "" : testo.trim().replace("'", "''");
        if (t.isEmpty()) {
            return List.of();
        }
        String up = t.toUpperCase(java.util.Locale.ROOT);
        String cap = t.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + t.substring(1);
        String low = t.toLowerCase(java.util.Locale.ROOT);
        StringBuilder parole = new StringBuilder();   // "lc trasporti" -> "Lc Trasporti"
        for (String w : low.split(" ", -1)) {
            if (parole.length() > 0) parole.append(' ');
            parole.append(w.isEmpty() ? w : w.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + w.substring(1));
        }
        java.util.Set<String> varianti = new java.util.LinkedHashSet<>(List.of(t, up, cap, low, parole.toString()));
        String filtro = "Supplier eq '" + up + "'" + varianti.stream()
                .map(v -> " or substringof('" + v + "',SupplierName)").reduce("", String::concat);
        Map<String, Fornitore> out = new java.util.LinkedHashMap<>();
        for (Map<String, Object> n : s4.getCollection(BP + "A_Supplier?$format=json&$select=Supplier,SupplierName&$top=50"
                + "&$orderby=SupplierName&$filter=" + enc(filtro))) {
            out.putIfAbsent(text(n, "Supplier"), new Fornitore(text(n, "Supplier"), text(n, "SupplierName")));
        }
        return new ArrayList<>(out.values());
    }

    /**
     * Tutti i business partner con ruolo Carrier (CRM010) che sono anche fornitori, con il nome del fornitore
     * (18/12). Due letture: i ruoli, poi {@code A_Supplier} a blocchi di {@value #BLOCCO}. Ordinati per nome.
     */
    @Override
    public List<Fornitore> fornitoriConRuoloCarrier() {
        java.util.Set<String> bp = new java.util.LinkedHashSet<>();
        for (Map<String, Object> r : s4.getCollection(BP + "A_BusinessPartnerRole?$format=json"
                + "&$select=BusinessPartner,BusinessPartnerRole&$filter=" + enc("BusinessPartnerRole eq 'CRM010'"))) {
            String c = text(r, "BusinessPartner");
            if (!c.isEmpty()) bp.add(c);
        }
        List<String> lista = new ArrayList<>(bp);
        List<Fornitore> out = new ArrayList<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(c -> "Supplier eq " + lit(c)).toList());
            for (Map<String, Object> n : s4.getCollection(BP + "A_Supplier?$format=json&$select=Supplier,SupplierName"
                    + "&$filter=" + enc(filtro))) {
                out.add(new Fornitore(text(n, "Supplier"), text(n, "SupplierName")));
            }
        }
        out.sort(Comparator.comparing((Fornitore f) -> f.nome() == null ? "" : f.nome().toUpperCase(java.util.Locale.ROOT))
                .thenComparing(Fornitore::codice));
        return out;
    }

    /**
     * Ruolo Carrier (CRM010) dei fornitori, da {@code A_BusinessPartnerRole}: {@value #BLOCCO} fornitori per richiesta.
     * Codici restituiti come indicati dal chiamante. Se SAP non risponde: vuoto ("non so").
     */
    @Override
    public java.util.Optional<java.util.Set<String>> fornitoriCarrier(java.util.Collection<String> fornitori) {
        List<String> lista = new ArrayList<>(new java.util.LinkedHashSet<>(fornitori));
        lista.removeIf(f -> f == null || f.isBlank());
        Map<String, String> perNormale = new HashMap<>();
        lista.forEach(f -> perNormale.put(senzaZeri(f.trim()), f));
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        try {
            for (int i = 0; i < lista.size(); i += BLOCCO) {
                List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
                String chi = String.join(" or ", blocco.stream().map(f -> "BusinessPartner eq " + lit(f.trim())).toList());
                String filtro = "BusinessPartnerRole eq 'CRM010' and (" + chi + ")";
                for (Map<String, Object> r : s4.getCollection(BP + "A_BusinessPartnerRole?$format=json"
                        + "&$select=BusinessPartner,BusinessPartnerRole&$filter=" + enc(filtro))) {
                    String f = perNormale.get(senzaZeri(text(r, "BusinessPartner")));
                    if (f != null) out.add(f);
                }
            }
        } catch (RuntimeException e) {
            System.getLogger(ConnettoreSapPe.class.getName()).log(System.Logger.Level.WARNING,
                    "Ruolo Carrier dei vettori non letto (A_BusinessPartnerRole): " + e.getMessage());
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(out);
    }

    /**
     * Indirizzi dei destinatari dall'anagrafica BP ({@code A_BusinessPartnerAddress}, primo indirizzo), con il nome
     * da {@code A_BusinessPartner}: {@value #BLOCCO} destinatari per richiesta.
     */
    @Override
    public Map<String, IndirizzoSpedizione> indirizzi(java.util.Collection<String> destinatari) {
        List<String> lista = new ArrayList<>(new java.util.LinkedHashSet<>(destinatari));
        lista.removeIf(d -> d == null || d.isBlank());
        Map<String, String> perNormale = new HashMap<>();
        lista.forEach(d -> perNormale.put(senzaZeri(d), d));
        Map<String, IndirizzoSpedizione> out = new HashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(bp -> "BusinessPartner eq " + lit(bp)).toList());
            Map<String, String> nomi = new HashMap<>();
            for (Map<String, Object> b : s4.getCollection(BP + "A_BusinessPartner?$format=json&$select=BusinessPartner,"
                    + "BusinessPartnerFullName&$filter=" + enc(filtro))) {
                nomi.put(senzaZeri(text(b, "BusinessPartner")), text(b, "BusinessPartnerFullName"));
            }
            for (Map<String, Object> a : s4.getCollection(BP + "A_BusinessPartnerAddress?$format=json&$filter=" + enc(filtro))) {
                String chiave = senzaZeri(text(a, "BusinessPartner"));
                String bp = perNormale.get(chiave);
                if (bp == null || out.containsKey(bp)) {
                    continue;
                }
                String via = (text(a, "StreetName") + " " + text(a, "HouseNumber")).trim();
                out.put(bp, new IndirizzoSpedizione(bp, nomi.getOrDefault(chiave, ""), via, text(a, "PostalCode"),
                        text(a, "CityName"), text(a, "Region"), text(a, "Country")));
            }
        }
        return out;
    }

    /** Zona di trasporto di piu' business partner: una richiesta ogni {@value #BLOCCO}. Prima zona non vuota. */
    private Map<String, String> zoneDiTrasporto(java.util.Collection<String> businessPartner) {
        List<String> lista = new ArrayList<>(businessPartner);
        Map<String, String> perNormale = new HashMap<>();
        lista.forEach(bp -> perNormale.put(senzaZeri(bp), bp));
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(bp -> "BusinessPartner eq " + lit(bp)).toList());
            for (Map<String, Object> a : s4.getCollection(BP + "A_BusinessPartnerAddress?$format=json&$filter=" + enc(filtro))) {
                String bp = perNormale.get(senzaZeri(text(a, "BusinessPartner")));
                String z = text(a, "TransportZone");
                if (bp != null && !z.isEmpty()) {
                    out.putIfAbsent(bp, z);
                }
            }
        }
        return out;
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

    /**
     * Quantita' ancora aperte delle posizioni (schedulazione "0": somma delle schedulazioni aperte) o delle singole
     * schedulazioni, per il controllo di allineamento del Viaggio (11/12) e della chiusura (23/12): stessi ordini
     * del cruscotto ma senza il filtro sullo stato di consegna, cosi' una posizione consegnata da VL01N risulta a 0
     * invece di sparire. Posizione rifiutata o consegnata del tutto (DeliveryStatus C): 0.
     */
    @Override
    public Map<RiferimentoSchedulazione, BigDecimal> quantitaAncoraAperte(java.util.Collection<RiferimentoSchedulazione> schedulazioni) {
        Map<RiferimentoSchedulazione, BigDecimal> out = new HashMap<>();
        Map<String, List<RiferimentoSchedulazione>> perOrdine = new java.util.LinkedHashMap<>();
        for (RiferimentoSchedulazione r : schedulazioni) {
            perOrdine.computeIfAbsent(senzaZeri(r.ordine()), k -> new ArrayList<>()).add(r);
        }
        List<String> ordini = new ArrayList<>(perOrdine.keySet());
        for (int i = 0; i < ordini.size(); i += BLOCCO) {
            List<String> blocco = ordini.subList(i, Math.min(ordini.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(o -> "SalesOrder eq " + lit(o)).toList());
            for (Map<String, Object> o : s4.getCollection(SO + "A_SalesOrder?$format=json&$filter=" + enc(filtro)
                    + "&$expand=to_Item,to_Item/to_ScheduleLine")) {
                List<RiferimentoSchedulazione> richieste = perOrdine.get(senzaZeri(text(o, "SalesOrder")));
                if (richieste == null) {
                    continue;
                }
                for (Map<String, Object> it : risultati(o.get("to_Item"))) {
                    String pos = senzaZeri(text(it, "SalesOrderItem"));
                    boolean chiusa = "C".equals(text(it, "DeliveryStatus")) || !text(it, "SalesDocumentRjcnReason").isEmpty();
                    Map<String, BigDecimal> aperte = new HashMap<>();
                    if (!chiusa) {
                        aperte(risultati(it.get("to_ScheduleLine"))).forEach(a -> {
                            aperte.put(senzaZeri(a.numero()), a.aperta());
                            aperte.merge(RiferimentoSchedulazione.POSIZIONE, a.aperta(), BigDecimal::add);
                        });
                    }
                    for (RiferimentoSchedulazione r : richieste) {
                        if (senzaZeri(r.posizione()).equals(pos)) {
                            out.put(r, aperte.getOrDefault(senzaZeri(r.schedulazione()), BigDecimal.ZERO));
                        }
                    }
                }
                // posizione non piu' nell'ordine (cancellata): 0
                for (RiferimentoSchedulazione r : richieste) {
                    out.putIfAbsent(r, BigDecimal.ZERO);
                }
            }
        }
        return out;
    }

    /** Consegne che si riferiscono alle posizioni d'ordine, da {@code A_OutbDeliveryItem}: {@value #BLOCCO} posizioni per richiesta. */
    @Override
    public List<ConsegnaDiPosizione> consegneDellePosizioni(java.util.Collection<RiferimentoSchedulazione> posizioni) {
        Map<String, RiferimentoSchedulazione> uniche = new java.util.LinkedHashMap<>();
        posizioni.forEach(p -> uniche.putIfAbsent(senzaZeri(p.ordine()) + "/" + senzaZeri(p.posizione()), p));
        List<RiferimentoSchedulazione> lista = new ArrayList<>(uniche.values());
        // una voce per consegna e posizione d'ordine (le sottoposizioni di partita ripetono il riferimento);
        // aperta se almeno una sua posizione non ha l'uscita merci (GoodsMovementStatus diverso da C)
        Map<String, ConsegnaDiPosizione> perChiave = new java.util.LinkedHashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<RiferimentoSchedulazione> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(p -> "(ReferenceSDDocument eq " + lit(p.ordine())
                    + " and ReferenceSDDocumentItem eq " + lit(posizioneA6(p.posizione())) + ")").toList());
            for (Map<String, Object> n : s4.getCollection(DLV + "A_OutbDeliveryItem?$format=json&$filter=" + enc(filtro))) {
                String consegna = text(n, "DeliveryDocument");
                String ordine = senzaZeri(text(n, "ReferenceSDDocument"));
                String pos = senzaZeri(text(n, "ReferenceSDDocumentItem"));
                if (consegna.isEmpty()) {
                    continue;
                }
                boolean chiusa = "C".equals(text(n, "GoodsMovementStatus"));
                perChiave.merge(consegna + "|" + ordine + "|" + pos,
                        new ConsegnaDiPosizione(consegna, ordine, pos, data(n.get("CreationDate")), chiusa),
                        (a, b) -> new ConsegnaDiPosizione(a.consegna(), a.ordine(), a.posizione(),
                                a.creataIl() != null ? a.creataIl() : b.creataIl(),
                                a.uscitaMerciRegistrata() && b.uscitaMerciRegistrata()));
            }
        }
        return new ArrayList<>(perChiave.values());
    }

    /** "686/10 -> 80000387, 692/10 -> 80000388". */
    private static String elenco(List<ConsegnaDiPosizione> consegne) {
        return String.join(", ", consegne.stream().map(c -> c.ordine() + "/" + c.posizione() + " -> " + c.consegna()).toList());
    }

    /** Nella consegna il riferimento alla posizione d'ordine arriva a 6 cifre ("000010", visto sul tenant il 6/12). */
    static String posizioneA6(String posizione) {
        String p = senzaZeri(posizione);
        return p.length() >= 6 ? p : "0".repeat(6 - p.length()) + p;
    }

    /** Posizioni o materiali per richiesta raggruppata: abbastanza per poche chiamate, l'URL resta corto. */
    static final int BLOCCO = 15;

    /** Stock E di piu' posizioni: una richiesta ogni {@value #BLOCCO} posizioni invece di una per posizione. */
    @Override
    public Map<String, List<StockPartita>> stockSuOrdini(java.util.Collection<RiferimentoSchedulazione> posizioni) {
        // chiave restituita = come arriva dal chiamante; per abbinare le righe di SAP si confronta senza zeri iniziali
        Map<String, List<StockPartita>> out = new HashMap<>();
        Map<String, List<StockPartita>> perChiaveNormale = new HashMap<>();
        List<RiferimentoSchedulazione> uniche = new ArrayList<>();
        for (RiferimentoSchedulazione p : posizioni) {
            String chiave = p.ordine() + "/" + p.posizione();
            if (!out.containsKey(chiave)) {
                List<StockPartita> lista = new ArrayList<>();
                out.put(chiave, lista);
                perChiaveNormale.put(senzaZeri(p.ordine()) + "/" + senzaZeri(p.posizione()), lista);
                uniche.add(p);
            }
        }
        for (int i = 0; i < uniche.size(); i += BLOCCO) {
            List<RiferimentoSchedulazione> blocco = uniche.subList(i, Math.min(uniche.size(), i + BLOCCO));
            String filtro = "InventorySpecialStockType eq 'E' and (" + String.join(" or ", blocco.stream()
                    .map(p -> "(SDDocument eq " + lit(p.ordine()) + " and SDDocumentItem eq " + lit(p.posizione()) + ")")
                    .toList()) + ")";
            for (Map<String, Object> n : s4.getCollection(STOCK + "A_MatlStkInAcctMod?$format=json&$filter=" + enc(filtro))) {
                BigDecimal qta = S4System.decimal(n.get("MatlWrhsStkQtyInMatlBaseUnit"));
                String tipoStock = text(n, "InventoryStockType");
                List<StockPartita> lista = perChiaveNormale.get(
                        senzaZeri(text(n, "SDDocument")) + "/" + senzaZeri(text(n, "SDDocumentItem")));
                if (lista != null && qta != null && qta.signum() > 0 && (tipoStock.isEmpty() || "01".equals(tipoStock))) {
                    RiferimentoSchedulazione rif = new RiferimentoSchedulazione(text(n, "SDDocument"), text(n, "SDDocumentItem"), "0");
                    lista.add(new StockPartita(rif, text(n, "Material"), text(n, "Batch"), qta, text(n, "MaterialBaseUnit")));
                }
            }
        }
        return out;
    }

    /** Stock libero di piu' materiali: una richiesta ogni {@value #BLOCCO} materiali. */
    @Override
    public Map<String, BigDecimal> stockLiberoMateriali(java.util.Collection<String> materiali, String stabilimento) {
        List<String> lista = new ArrayList<>(new java.util.LinkedHashSet<>(materiali));
        Map<String, BigDecimal> out = new HashMap<>();
        Map<String, String> perNormale = new HashMap<>();
        lista.forEach(m -> {
            out.put(m, BigDecimal.ZERO);
            perNormale.put(senzaZeri(m), m);
        });
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = "(" + String.join(" or ", blocco.stream().map(m -> "Material eq " + lit(m)).toList())
                    + ") and InventorySpecialStockType eq '' and InventoryStockType eq '01'"
                    + (stabilimento == null ? "" : " and Plant eq " + lit(stabilimento));
            for (Map<String, Object> n : s4.getCollection(STOCK + "A_MatlStkInAcctMod?$format=json&$filter=" + enc(filtro))) {
                BigDecimal qta = S4System.decimal(n.get("MatlWrhsStkQtyInMatlBaseUnit"));
                String m = perNormale.get(senzaZeri(text(n, "Material")));
                if (qta != null && m != null) {
                    out.merge(m, qta, BigDecimal::add);
                }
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

    /**
     * Crea UNA consegna per le righe date (in pratica un BPM: stesso committente e destinatario), con la sequenza
     * verificata sul tenant il 6/12 (consegna 80000305):
     * <ol>
     *   <li>legge dalla posizione d'ordine punto di spedizione e unita' di misura (tutte le righe nello stesso punto);</li>
     *   <li>POST della testata con una posizione per posizione d'ordine (piu' schedulazioni della stessa posizione si
     *       sommano: la consegna fa riferimento alla posizione, non alla schedulazione);</li>
     *   <li>per ogni partita caricata, {@code CreateBatchSplitItem}: la quantita' passa dalla posizione principale alla
     *       sottoposizione (la principale finisce a zero);</li>
     *   <li>magazzino sulla posizione principale, prima della divisione: la disponibilita' della partita si verifica
     *       li' (VL/198 il 9/12 senza). E' quello dove sta lo stock E delle partite, un'unica area per posizione;
     *       se manca o le partite sono in magazzini diversi la consegna non si crea;</li>
     *   <li>su ogni sottoposizione il peso lordo effettivo. MAI sulla principale: la testata somma il lordo di tutte
     *       le posizioni, principale compresa (1845 invece di 1085 il 6/12);</li>
     *   <li>prelievo di tutte le posizioni ({@code PickAllItems}).</li>
     * </ol>
     * L'uscita merci la fa {@link #registraUscitaMerci}, a parte.
     *
     * <p>Se un passo fallisce dopo la creazione della testata, la consegna resta in SAP a meta': l'errore riporta il
     * numero, da completare o cancellare in SAP (VL02N) prima di riprovare. Se la creazione stessa ha esito INCERTO
     * (nessuna risposta), la consegna potrebbe esistere: l'errore lo dice, e non si riprova alla cieca.</p>
     */
    /**
     * Consegna con i dati del trasporto (14/12). L'API delle consegne non permette di scrivere un partner (ne' alla
     * creazione ne' dopo): il vettore si scrive quindi come spedizioniere (CR, interno SP) sulla testata di ogni ordine,
     * subito prima di creare la consegna, che lo eredita (provato sul tenant il 14/12, ordine 657). Se la scrittura
     * su un ordine fallisce la consegna non si crea. La targa va poi sulla testata della consegna ("MeansOfTransport");
     * se quella scrittura fallisce la consegna resta valida e si annota solo nel log.
     */
    @Override
    public String creaConsegna(List<RigaConsegna> righe, Trasporto trasporto) {
        if (trasporto != null && trasporto.vettore() != null && !trasporto.vettore().isBlank()) {
            java.util.LinkedHashSet<String> ordini = new java.util.LinkedHashSet<>();
            righe.forEach(r -> ordini.add(r.riferimento().ordine()));
            for (String ordine : ordini) {
                spedizioniereSullOrdine(ordine, trasporto.vettore().trim());
            }
        }
        String consegna = creaConsegna(righe);
        if (trasporto != null && trasporto.targa() != null && !trasporto.targa().isBlank()) {
            String targa = trasporto.targa().trim();
            targa = targa.length() > 20 ? targa.substring(0, 20) : targa;
            try {
                String path = DLV + "A_OutbDeliveryHeader(" + lit(consegna) + ")";
                Entity e = s4.read(path + "?$format=json&$select=DeliveryDocument");
                WriteResult r = s4.patch(path, etagO(e.etag()), Map.of("MeansOfTransport", targa));
                if (!r.done()) {
                    LOG.log(System.Logger.Level.WARNING, "Targa non scritta sulla consegna " + consegna + ": "
                            + r.outcome() + " " + r.message());
                }
            } catch (RuntimeException ex) {
                LOG.log(System.Logger.Level.WARNING, "Targa non scritta sulla consegna " + consegna + ": " + ex.getMessage());
            }
        }
        return consegna;
    }

    @Override
    public Map<String, String> condizioniSpedizione(java.util.Collection<String> ordini) {
        List<String> lista = new ArrayList<>(new java.util.LinkedHashSet<>(ordini));
        Map<String, String> perNormale = new HashMap<>();
        lista.forEach(o -> perNormale.put(senzaZeri(o), o));
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(o -> "SalesOrder eq " + lit(o)).toList());
            for (Map<String, Object> o : s4.getCollection(SO + "A_SalesOrder?$format=json"
                    + "&$select=SalesOrder,ShippingCondition&$filter=" + enc(filtro))) {
                String chiave = perNormale.get(senzaZeri(text(o, "SalesOrder")));
                if (chiave != null) out.put(chiave, text(o, "ShippingCondition"));
            }
        }
        return out;
    }

    @Override
    public Map<String, String> blocchiOrdini(java.util.Collection<String> ordini) {
        List<String> lista = new ArrayList<>(new java.util.LinkedHashSet<>(ordini));
        Map<String, String> perNormale = new HashMap<>();
        lista.forEach(o -> perNormale.put(senzaZeri(o), o));
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(o -> "SalesOrder eq " + lit(o)).toList());
            for (Map<String, Object> o : s4.getCollection(SO + "A_SalesOrder?$format=json"
                    + "&$select=SalesOrder,DeliveryBlockReason,TotalCreditCheckStatus&$filter=" + enc(filtro))) {
                String chiave = perNormale.get(senzaZeri(text(o, "SalesOrder")));
                String motivo = bloccoTestata(o);
                if (chiave != null && motivo != null) out.put(chiave, motivo);
            }
        }
        return out;
    }

    /** Funzione partner dello spedizioniere: codice esterno dell'API e codice interno (VBPA-PARVW). */
    static final String SPEDIZIONIERE = "CR", SPEDIZIONIERE_INTERNO = "SP";

    /** Spedizioniere in testata dell'ordine: lo aggiunge se manca, lo cambia se e' un altro, non fa nulla se e' gia' lui. */
    void spedizioniereSullOrdine(String ordine, String vettore) {
        String attuale = null;
        boolean presente = false;
        for (Map<String, Object> p : s4.getCollection(SO + "A_SalesOrder(" + lit(ordine) + ")/to_Partner?$format=json")) {
            if (SPEDIZIONIERE.equals(text(p, "PartnerFunction"))
                    || SPEDIZIONIERE_INTERNO.equals(text(p, "PartnerFunctionInternalCode"))) {
                presente = true;
                attuale = text(p, "Supplier");
            }
        }
        if (presente && senzaZeri(vettore).equals(senzaZeri(attuale == null ? "" : attuale))) {
            return;
        }
        WriteResult r;
        if (presente) {
            String path = SO + "A_SalesOrderHeaderPartner(SalesOrder=" + lit(ordine) + ",PartnerFunction='"
                    + SPEDIZIONIERE + "')";
            Entity e = s4.read(path + "?$format=json");
            r = s4.patch(path, e.etag() == null ? "*" : e.etag(), Map.of("Supplier", vettore));
        } else {
            r = s4.post(SO + "A_SalesOrder(" + lit(ordine) + ")/to_Partner",
                    Map.of("PartnerFunction", SPEDIZIONIERE, "Supplier", vettore));
        }
        if (!r.done()) {
            throw new IllegalStateException("Vettore " + vettore + " non scritto come spedizioniere sull'ordine " + ordine
                    + " (" + r.outcome() + ": " + r.message() + "): consegna non creata. Se l'ordine e' aperto in SAP,"
                    + " chiuderlo e riprovare");
        }
    }

    @Override
    public String creaConsegna(List<RigaConsegna> righe) {
        if (righe == null || righe.isEmpty()) {
            throw new IllegalArgumentException("Nessuna riga da consegnare");
        }
        // 1. posizioni d'ordine (somma delle schedulazioni) con le loro partite
        Map<String, PosizioneDaConsegnare> posizioni = new java.util.LinkedHashMap<>();
        for (RigaConsegna r : righe) {
            PosizioneDaConsegnare p = posizioni.computeIfAbsent(
                    r.riferimento().ordine() + "|" + r.riferimento().posizione(),
                    k -> new PosizioneDaConsegnare(r.riferimento().ordine(), r.riferimento().posizione()));
            for (QuantitaPartita qp : r.partite()) {
                p.aggiungi(qp);
            }
        }
        String puntoSpedizione = null;
        for (PosizioneDaConsegnare p : posizioni.values()) {
            Map<String, Object> pos = s4.getJson(SO + "A_SalesOrderItem(SalesOrder=" + lit(p.ordine)
                    + ",SalesOrderItem=" + lit(p.posizione) + ")?$format=json&$select=ShippingPoint,OrderQuantityUnit,Material");
            String ps = text(pos, "ShippingPoint");
            p.unita = text(pos, "OrderQuantityUnit");
            p.materiale = text(pos, "Material");
            if (puntoSpedizione == null) {
                puntoSpedizione = ps;
            } else if (!puntoSpedizione.equals(ps)) {
                throw new IllegalStateException("Ordine " + p.ordine + "/" + p.posizione + " con punto di spedizione "
                        + ps + " diverso da " + puntoSpedizione + ": una consegna ha un solo punto di spedizione");
            }
        }

        // magazzino di prelievo: quello dove sta lo stock E delle partite (un'unica area per posizione).
        // Va deciso PRIMA di creare la consegna: se manca, meglio non creare nulla.
        for (PosizioneDaConsegnare p : posizioni.values()) {
            Map<String, PartitaInStock> stock = stockE(p.ordine, p.posizione, p.materiale);
            verificaQuantita(p, stock);
            p.magazzino = magazzinoDiPrelievo(p, stock);
        }

        // 2. testata con le posizioni
        // Solo riferimento e quantita': partita e magazzino NON si possono dare alla creazione (15/12, ordine 684:
        // LE_SHP_ODATA_API_OD/001 "Wrong input parameters"). Si mettono dopo, con la divisione per partita.
        List<Map<String, Object>> voci = new ArrayList<>();
        for (PosizioneDaConsegnare p : posizioni.values()) {
            Map<String, Object> voce = new java.util.LinkedHashMap<>();
            voce.put("ReferenceSDDocument", p.ordine);
            voce.put("ReferenceSDDocumentItem", p.posizione);
            voce.put("ActualDeliveryQuantity", p.quantita().toPlainString());
            voce.put("DeliveryQuantityUnit", p.unita);
            voci.add(voce);
        }
        Map<String, Object> corpo = new java.util.LinkedHashMap<>();
        if (puntoSpedizione != null && !puntoSpedizione.isEmpty()) {
            corpo.put("ShippingPoint", puntoSpedizione);
        }
        corpo.put("to_DeliveryDocumentItem", Map.of("results", voci));
        String ordini = String.join(", ", posizioni.values().stream().map(p -> p.ordine + "/" + p.posizione).toList());

        // Nessuna posizione gia' in una consegna aperta (15/12, ordine 686: una consegna rimasta da una prova teneva
        // occupata la 686/10, e ogni tentativo creava una consegna nuova con le sole altre posizioni).
        List<RiferimentoSchedulazione> riferimenti = posizioni.values().stream()
                .map(p -> new RiferimentoSchedulazione(p.ordine, p.posizione, "0")).toList();
        List<ConsegnaDiPosizione> aperte = consegneDellePosizioni(riferimenti).stream()
                .filter(c -> !c.uscitaMerciRegistrata()).toList();
        if (!aperte.isEmpty()) {
            throw new IllegalStateException("Posizioni gia' in consegne aperte in SAP: " + elenco(aperte)
                    + ". Cancellarle (o registrarne l'uscita merci) in SAP prima di spedire. Consegna non creata");
        }

        WriteResult creata = s4.post(DLV + "A_OutbDeliveryHeader", corpo);
        if (creata.outcome() == WriteResult.Outcome.UNCERTAIN) {
            throw new IllegalStateException("Creazione consegna per " + ordini + " con esito INCERTO (" + creata.message()
                    + "): controllare in SAP se la consegna esiste prima di ripetere");
        }
        if (!creata.done()) {
            throw new IllegalStateException("Consegna per " + ordini + " rifiutata da SAP: " + creata.message());
        }
        String consegna = text(creata.data(), "DeliveryDocument");
        if (consegna.isEmpty()) {
            throw new IllegalStateException("Consegna per " + ordini + " creata ma SAP non ha restituito il numero:"
                    + " controllare in SAP prima di ripetere");
        }
        // SAP puo' dividere la richiesta in piu' consegne secondo i suoi criteri e restituisce un solo numero (15/12:
        // 686/10+20 -> 80000387, 692/10 -> 80000388, 692/20 -> 80000389). Una consegna per BPM e' il patto: se SAP
        // divide, ci si ferma e si elencano tutte, da cancellare, finche' non si capisce il criterio di divisione.
        java.util.Set<String> nate = new java.util.TreeSet<>();
        List<ConsegnaDiPosizione> dopo = consegneDellePosizioni(riferimenti).stream()
                .filter(c -> !c.uscitaMerciRegistrata()).toList();
        dopo.forEach(c -> nate.add(c.consegna()));
        if (nate.size() > 1) {
            throw new IllegalStateException("SAP ha diviso le posizioni in " + nate.size() + " consegne: " + elenco(dopo)
                    + ". Il BPM vuole una consegna sola: cancellarle tutte in SAP e verificare perche' SAP divide"
                    + " (date, itinerario, partner, incoterm delle posizioni)");
        }
        try {
            completaConsegna(consegna, posizioni.values());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Consegna " + consegna + " creata ma non completata (" + e.getMessage()
                    + "): completarla o cancellarla in SAP (VL02N) prima di riprovare", e);
        }
        return consegna;
    }

    private void completaConsegna(String consegna, java.util.Collection<PosizioneDaConsegnare> posizioni) {
        // posizione della consegna per ciascuna posizione d'ordine
        Map<String, String> vocePerRiferimento = new HashMap<>();
        for (Map<String, Object> v : s4.getCollection(DLV + "A_OutbDeliveryHeader(" + lit(consegna)
                + ")/to_DeliveryDocumentItem?$format=json")) {
            vocePerRiferimento.put(senzaZeri(text(v, "ReferenceSDDocument")) + "|"
                    + senzaZeri(text(v, "ReferenceSDDocumentItem")), text(v, "DeliveryDocumentItem"));
        }
        for (PosizioneDaConsegnare p : posizioni) {
            String voce = vocePerRiferimento.get(senzaZeri(p.ordine) + "|" + senzaZeri(p.posizione));
            if (voce == null) {
                throw new IllegalStateException("posizione per l'ordine " + p.ordine + "/" + p.posizione + " non trovata");
            }
            // Magazzino sulla posizione principale PRIMA della divisione: la verifica di disponibilita' della
            // partita si fa nel magazzino della posizione (9/12, consegna 80000309: senza, SAP ha cercato la
            // partita altrove e ha risposto VL/198 "disponibili solo 2 KG"). Le sottoposizioni lo ereditano.
            String unica = p.unicaPartita();
            if (unica != null) {
                // Una sola partita (il caso normale): partita e magazzino INSIEME sulla posizione, come in VL01N, e
                // niente divisione. Il solo magazzino sulla posizione senza partita fa scattare il controllo di
                // disponibilita' senza partita: VL/198 "solo 0 KG" (15/12, consegna 80000373, ordine 684/10); con
                // la partita insieme la PATCH passa (provato in Postman: 204). Poi i pesi.
                QuantitaPartita qp = p.partite.get(unica);
                aggiornaVoce(consegna, voce, null, null, p.magazzino, unica);
                aggiornaVoce(consegna, voce, qp.pesoLordoKg(), pesoNettoKg(qp, p.unita), null, null);
                continue;
            }
            if (p.magazzino != null) {
                aggiornaVoce(consegna, voce, null, null, p.magazzino, null);
            }
            for (QuantitaPartita qp : p.partite.values()) {
                if (qp.partita() == null || qp.partita().isEmpty()) {
                    // senza partita niente split: il peso va sulla posizione stessa (non ci sono sottoposizioni)
                    aggiornaVoce(consegna, voce, qp.pesoLordoKg(), pesoNettoKg(qp, p.unita), null, null);
                    continue;
                }
                WriteResult split = s4.action(DLV + "CreateBatchSplitItem?DeliveryDocument=" + enc(lit(consegna))
                        + "&DeliveryDocumentItem=" + enc(lit(voce)) + "&Batch=" + enc(lit(qp.partita()))
                        + "&ActualDeliveryQuantity=" + qp.quantita().toPlainString() + "M"
                        + "&DeliveryQuantityUnit=" + enc(lit(p.unita)) + "&PickQuantityInSalesUOM=0M", "*", null);
                if (!split.done()) {
                    throw new IllegalStateException("divisione per la partita " + qp.partita() + " " + split.outcome()
                            + ": " + split.message());
                }
                String sotto = sottoposizione(split.data());
                if (sotto.isEmpty()) {
                    throw new IllegalStateException("SAP non ha restituito la sottoposizione della partita " + qp.partita());
                }
                // Peso netto esplicito: alla divisione SAP ritaglia i pesi della sottoposizione da quelli della
                // principale in proporzione alla quantita' (verificato su 80000305: principale 1000 kg, partita
                // da 100 -> 100/110 alla sottoposizione, 900/990 restano alla principale). Il netto non
                // scritto restava quindi quello "proporzionato" e la testata non tornava (10/12).
                aggiornaVoce(consegna, sotto, qp.pesoLordoKg(), pesoNettoKg(qp, p.unita), null, null);
            }
        }
        Entity testata = s4.read(DLV + "A_OutbDeliveryHeader(" + lit(consegna) + ")?$format=json");
        WriteResult prelievo = s4.action(DLV + "PickAllItems?DeliveryDocument=" + enc(lit(consegna)),
                etagO(testata.etag()), null);
        if (!prelievo.done()) {
            throw new IllegalStateException("prelievo " + prelievo.outcome() + ": " + prelievo.message());
        }
    }

    /**
     * Peso netto in kg della quantita' caricata: per i materiali gestiti in KG e' la quantita' stessa.
     * Per le altre unita' null: resta il netto che calcola SAP dall'anagrafica.
     */
    static BigDecimal pesoNettoKg(QuantitaPartita qp, String unita) {
        return "KG".equalsIgnoreCase(unita) && qp.quantita() != null && qp.quantita().signum() > 0 ? qp.quantita() : null;
    }

    /**
     * Pesi (kg) e, se dato, magazzino di una posizione della consegna; legge prima l'ETag. Il netto si scrive solo
     * se non supera il lordo che si scrive insieme (SAP non accetta un netto maggiore del lordo).
     */
    private void aggiornaVoce(String consegna, String voce, BigDecimal pesoKg, BigDecimal nettoKg, String magazzino,
                              String partita) {
        String path = DLV + "A_OutbDeliveryItem(DeliveryDocument=" + lit(consegna) + ",DeliveryDocumentItem="
                + lit(voce) + ")";
        Map<String, Object> campi = new java.util.LinkedHashMap<>();
        if (pesoKg != null && pesoKg.signum() > 0) {
            campi.put("ItemGrossWeight", pesoKg.setScale(3, java.math.RoundingMode.HALF_UP).toPlainString());
            campi.put("ItemWeightUnit", "KG");
            if (nettoKg != null && nettoKg.signum() > 0 && nettoKg.compareTo(pesoKg) <= 0) {
                campi.put("ItemNetWeight", nettoKg.setScale(3, java.math.RoundingMode.HALF_UP).toPlainString());
            }
        }
        if (magazzino != null && !magazzino.isEmpty()) {
            campi.put("StorageLocation", magazzino);
        }
        if (partita != null && !partita.isEmpty()) {
            campi.put("Batch", partita);
        }
        if (campi.isEmpty()) {
            return;
        }
        Entity e = s4.read(path + "?$format=json");
        LOG.log(System.Logger.Level.INFO, "Consegna " + consegna + " posizione " + voce + ": PATCH " + campi);
        WriteResult r = s4.patch(path, etagO(e.etag()), campi);
        if (!r.done()) {
            // il messaggio dice cosa si e' mandato: magazzino e partita sbagliati si vedono subito (15/12)
            throw new IllegalStateException("posizione " + voce + ": " + campi + " " + r.outcome() + ": " + r.message());
        }
    }

    /**
     * Il magazzino da cui si preleva la posizione: quello dello stock E delle sue partite. Il materiale e'
     * approntato in un'unica area (decisione 9/12): partite in magazzini diversi sono un errore da sistemare in
     * SAP (trasferimento) prima di spedire. Null se la posizione non ha partite (nessuno split).
     */
    private static String magazzinoDiPrelievo(PosizioneDaConsegnare p, Map<String, PartitaInStock> stock) {
        java.util.TreeSet<String> trovati = new java.util.TreeSet<>();
        for (QuantitaPartita qp : p.partite.values()) {
            if (qp.partita() == null || qp.partita().isEmpty()) {
                continue;
            }
            String m = stock.containsKey(qp.partita()) ? stock.get(qp.partita()).magazzino() : null;
            if (m == null || m.isEmpty()) {
                throw new IllegalStateException("Partita " + qp.partita() + " non in stock E per l'ordine "
                        + p.ordine + "/" + p.posizione + ": consegna non creata");
            }
            if (m.contains(",")) {
                throw new IllegalStateException("Partita " + qp.partita() + " dell'ordine " + p.ordine + "/" + p.posizione
                        + " in magazzini diversi [" + m + "]: va approntata in un'unica area. Consegna non creata");
            }
            trovati.add(m);
        }
        if (trovati.size() > 1) {
            throw new IllegalStateException("Partite dell'ordine " + p.ordine + "/" + p.posizione
                    + " in magazzini diversi " + trovati + ": vanno approntate in un'unica area. Consegna non creata");
        }
        return trovati.isEmpty() ? null : trovati.first();
    }

    /** Una partita in stock E: dove sta e quanta ce n'e'. */
    private record PartitaInStock(String magazzino, BigDecimal quantita) {
    }

    /** Stock E (utilizzo libero) di ogni partita della posizione d'ordine, con il magazzino. */
    /**
     * Solo lo stock del materiale della posizione: lo stock E di una posizione puo' contenere per errore altri
     * materiali (15/12, ordine 684/10: anche 1800 KG di A065881 partita A01, che e' il materiale della 684/20, in un
     * altro magazzino). Senza il filtro la stessa partita "A01" dei due materiali si sommava e prendeva il magazzino
     * dell'altro materiale: VL/198 "solo 0 KG di A62915" nel magazzino sbagliato.
     */
    private Map<String, PartitaInStock> stockE(String ordine, String posizione, String materiale) {
        String filtro = "InventorySpecialStockType eq 'E' and SDDocument eq " + lit(ordine)
                + " and SDDocumentItem eq " + lit(posizione);
        Map<String, PartitaInStock> out = new HashMap<>();
        for (Map<String, Object> n : s4.getCollection(STOCK + "A_MatlStkInAcctMod?$format=json&$filter=" + enc(filtro))) {
            BigDecimal qta = S4System.decimal(n.get("MatlWrhsStkQtyInMatlBaseUnit"));
            if (materiale != null && !materiale.isBlank() && !materiale.equals(text(n, "Material"))) {
                continue;
            }
            if (qta != null && qta.signum() > 0) {
                out.merge(text(n, "Batch"), new PartitaInStock(text(n, "StorageLocation"), qta),
                        (a, b) -> new PartitaInStock(a.magazzino().equals(b.magazzino()) ? a.magazzino()
                                : a.magazzino() + "," + b.magazzino(), a.quantita().add(b.quantita())));
            }
        }
        return out;
    }

    /**
     * Prima di creare la consegna: nessuna partita oltre il suo stock E. SAP lo controlla solo alla divisione,
     * a consegna gia' creata (VL/198, consegna 80000312 del 9/12: 2100 KG chiesti, 2000 in stock).
     */
    private static void verificaQuantita(PosizioneDaConsegnare p, Map<String, PartitaInStock> stock) {
        for (QuantitaPartita qp : p.partite.values()) {
            if (qp.partita() == null || qp.partita().isEmpty()) {
                continue;
            }
            PartitaInStock s = stock.get(qp.partita());
            BigDecimal disponibile = s == null ? BigDecimal.ZERO : s.quantita();
            if (qp.quantita().compareTo(disponibile) > 0) {
                throw new IllegalStateException("Partita " + qp.partita() + " dell'ordine " + p.ordine + "/" + p.posizione
                        + ": richiesti " + qp.quantita().stripTrailingZeros().toPlainString() + ", in stock E "
                        + disponibile.stripTrailingZeros().toPlainString() + ". Consegna non creata");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static String sottoposizione(Map<String, Object> data) {
        Object r = data.get("CreateBatchSplitItem");
        if (r instanceof Map<?, ?> m) {
            return text((Map<String, Object>) m, "DeliveryDocumentItem");
        }
        return text(data, "DeliveryDocumentItem");
    }

    /** ETag letto, oppure "*" se il servizio non lo fornisce (le function import V2 lo accettano). */
    private static String etagO(String etag) {
        return etag == null || etag.isEmpty() ? "*" : etag;
    }

    /** "000010" e "10" sono la stessa posizione. */
    static String senzaZeri(String s) {
        String t = s == null ? "" : s.trim();
        return t.chars().allMatch(Character::isDigit) && !t.isEmpty() ? t.replaceFirst("^0+(?=.)", "") : t;
    }

    /** Una posizione d'ordine da consegnare: quantita' e partite sommate dalle sue schedulazioni. */
    private static final class PosizioneDaConsegnare {
        final String ordine;
        final String posizione;
        final Map<String, QuantitaPartita> partite = new java.util.LinkedHashMap<>();
        String unita;
        String magazzino;
        String materiale;

        /** L'unica partita caricata sulla posizione; null se nessuna, piu' di una o anche colli senza partita. */
        String unicaPartita() {
            java.util.Set<String> p = new java.util.LinkedHashSet<>();
            boolean senza = false;
            for (QuantitaPartita q : partite.values()) {
                if (q.partita() == null || q.partita().isEmpty()) senza = true; else p.add(q.partita());
            }
            return p.size() == 1 && !senza ? p.iterator().next() : null;
        }

        PosizioneDaConsegnare(String ordine, String posizione) {
            this.ordine = ordine;
            this.posizione = posizione;
        }

        void aggiungi(QuantitaPartita qp) {
            String k = qp.partita() == null ? "" : qp.partita();
            partite.merge(k, qp, (a, b) -> new QuantitaPartita(k, a.quantita().add(b.quantita()),
                    somma(a.pesoLordoKg(), b.pesoLordoKg())));
        }

        BigDecimal quantita() {
            return partite.values().stream().map(QuantitaPartita::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        private static BigDecimal somma(BigDecimal a, BigDecimal b) {
            return a == null ? b : b == null ? a : a.add(b);
        }
    }

    /**
     * Stato della consegna dal campo {@code OverallGoodsMovementStatus} della testata: C = uscita merci registrata.
     * 404 = consegna cancellata.
     */
    @Override
    public StatoConsegna statoConsegna(String consegna) {
        try {
            Map<String, Object> t = s4.getJson(DLV + "A_OutbDeliveryHeader(" + lit(consegna)
                    + ")?$format=json&$select=DeliveryDocument,OverallGoodsMovementStatus");
            return "C".equals(text(t, "OverallGoodsMovementStatus"))
                    ? StatoConsegna.USCITA_MERCI_REGISTRATA : StatoConsegna.USCITA_MERCI_DA_REGISTRARE;
        } catch (S4Exception e) {
            if (e.kind() == S4Exception.Kind.NOT_FOUND) {
                return StatoConsegna.INESISTENTE;
            }
            throw e;
        }
    }

    /**
     * Uscita merci (601). Con l'ETag della testata, come nella prova del 6/12: la function import lo richiede
     * quando il documento e' stato modificato.
     */
    @Override
    public void registraUscitaMerci(String consegna) {
        Entity testata = s4.read(DLV + "A_OutbDeliveryHeader(" + lit(consegna) + ")?$format=json");
        WriteResult r = s4.action(DLV + "PostGoodsIssue?DeliveryDocument=" + enc(lit(consegna)),
                etagO(testata.etag()), null);
        if (!r.done()) {
            throw new IllegalStateException("Uscita merci consegna " + consegna + " " + r.outcome() + ": " + r.message());
        }
    }

    // ================================================================== richiesta di trasporto (15/12)

    /**
     * Date di consegna delle schedulazioni; per una posizione (schedulazione "0") l'ultima schedulazione ancora aperta,
     * o l'ultima richiesta se e' gia' consegnata del tutto (23/12).
     */
    @Override
    public Map<RiferimentoSchedulazione, LocalDate> dateConsegna(java.util.Collection<RiferimentoSchedulazione> schedulazioni) {
        Map<String, RiferimentoSchedulazione> perChiave = new HashMap<>();
        for (RiferimentoSchedulazione r : schedulazioni) {
            perChiave.put(senzaZeri(r.ordine()) + "/" + senzaZeri(r.posizione()) + "/" + senzaZeri(r.schedulazione()), r);
        }
        List<RiferimentoSchedulazione> lista = new ArrayList<>(perChiave.values());
        Map<RiferimentoSchedulazione, LocalDate> out = new HashMap<>();
        Map<String, List<Map<String, Object>>> lineePosizione = new HashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            String filtro = String.join(" or ", lista.subList(i, Math.min(lista.size(), i + BLOCCO)).stream()
                    .map(r -> "(SalesOrder eq " + lit(r.ordine()) + " and SalesOrderItem eq " + lit(r.posizione())
                            + (r.diPosizione() ? "" : " and ScheduleLine eq " + lit(r.schedulazione())) + ")").toList());
            for (Map<String, Object> l : s4.getCollection(SO + "A_SalesOrderScheduleLine?$format=json"
                    + "&$select=SalesOrder,SalesOrderItem,ScheduleLine,RequestedDeliveryDate,ScheduleLineOrderQuantity,"
                    + "DeliveredQtyInOrderQtyUnit&$filter=" + enc(filtro))) {
                String pos = senzaZeri(text(l, "SalesOrder")) + "/" + senzaZeri(text(l, "SalesOrderItem"));
                lineePosizione.computeIfAbsent(pos, k -> new ArrayList<>()).add(l);
                RiferimentoSchedulazione r = perChiave.get(pos + "/" + senzaZeri(text(l, "ScheduleLine")));
                LocalDate d = data(l.get("RequestedDeliveryDate"));
                if (r != null && d != null) out.put(r, d);
            }
        }
        for (var e : lineePosizione.entrySet()) {
            RiferimentoSchedulazione r = perChiave.get(e.getKey() + "/" + RiferimentoSchedulazione.POSIZIONE);
            if (r == null) continue;
            LocalDate ultimaAperta = null, ultima = null;
            for (DettaglioSchedulazione d : dettaglio(e.getValue())) {
                if (d.data() == null) continue;
                ultima = d.data();
                if (d.aperta().signum() > 0) ultimaAperta = d.data();
            }
            LocalDate d = ultimaAperta != null ? ultimaAperta : ultima;
            if (d != null) out.put(r, d);
        }
        return out;
    }

    /**
     * Quantita' messa in consegna da SAP per posizione d'ordine ("ordine/posizione" senza zeri): somma di tutte le
     * posizioni della consegna, principali e sottoposizioni di partita (dopo la divisione la principale va a 0, prima
     * ha tutto: la somma e' sempre il totale, verificato sulle risposte della 80000305).
     */
    @Override
    public Map<String, BigDecimal> quantitaInConsegna(String consegna) {
        Map<String, BigDecimal> out = new java.util.LinkedHashMap<>();
        for (Map<String, Object> n : s4.getCollection(DLV + "A_OutbDeliveryItem?$format=json&$filter="
                + enc("DeliveryDocument eq " + lit(consegna)))) {
            BigDecimal q = S4System.decimal(n.get("ActualDeliveryQuantity"));
            String rif = senzaZeri(text(n, "ReferenceSDDocument")) + "/" + senzaZeri(text(n, "ReferenceSDDocumentItem"));
            if (q != null && !text(n, "ReferenceSDDocument").isEmpty()) {
                out.merge(rif, q, BigDecimal::add);
            }
        }
        return out;
    }

    /**
     * Gruppo merci dall'anagrafica del materiale ({@code API_PRODUCT_SRV}, {@code A_Product.ProductGroup}), a blocchi,
     * per le regole imballo per famiglia (S20). Serve la comunicazione dei prodotti (SAP_COM_0009) in lettura.
     */
    @Override
    public Map<String, String> gruppiMerci(java.util.Collection<String> materiali) {
        List<String> lista = materiali.stream().filter(m -> m != null && !m.isBlank()).map(String::trim).distinct().toList();
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < lista.size(); i += BLOCCO) {
            List<String> blocco = lista.subList(i, Math.min(lista.size(), i + BLOCCO));
            String filtro = String.join(" or ", blocco.stream().map(m -> "Product eq " + lit(m)).toList());
            for (Map<String, Object> p : s4.getCollection(PRODOTTI + "A_Product?$format=json&$select=Product,ProductGroup"
                    + "&$filter=" + enc(filtro))) {
                String g = text(p, "ProductGroup");
                if (!g.isEmpty()) {
                    String prodotto = text(p, "Product");
                    blocco.stream().filter(m -> m.equalsIgnoreCase(prodotto)).forEach(m -> out.put(m, g));
                }
            }
        }
        return out;
    }

    /** La posizione con tutte le sue schedulazioni, anche se gia' consegnata (dettaglio in sola lettura, 23/12). */
    @Override
    public java.util.Optional<SchedulazioneAperta> posizione(RiferimentoSchedulazione rif) {
        String ordine = senzaZeri(rif.ordine());
        for (Map<String, Object> o : s4.getCollection(SO + "A_SalesOrder?$format=json&$filter="
                + enc("SalesOrder eq " + lit(ordine)) + "&$expand=to_Partner,to_Item,to_Item/to_ScheduleLine")) {
            for (Map<String, Object> i : risultati(o.get("to_Item"))) {
                if (senzaZeri(text(i, "SalesOrderItem")).equals(senzaZeri(rif.posizione()))) {
                    return java.util.Optional.of(posizione(o, i, destinatario(o), null, bloccoTestata(o)));
                }
            }
        }
        return java.util.Optional.empty();
    }

    // ================================================================== ordine di trasporto (SAP TM, 15/12)

    /** Freight Order (A2X), OData V4, scenario SAP_COM_0905. */
    static final String FO = "/sap/opu/odata4/sap/api_freightorder/srvd_a2x/sap/freightorder/0001/";
    /** Freight Unit (A2X), OData V4. */
    static final String FU = "/sap/opu/odata4/sap/api_freightunit/srvd_a2x/sap/freightunit/0001/";
    /**
     * Legame FU -> consegna: navigazione alle posizioni della FU e campo del documento di base. Verificato sul tenant
     * il 15/12 (consegna 80000350 -> FU 4200011003).
     */
    static final String FU_POSIZIONI = "_FreightUnitItem", FU_DOCUMENTO_BASE = "TranspBaseDocument";

    @Override
    public boolean conOrdiniTrasporto() {
        return true;
    }

    @Override
    public List<UnitaTrasporto> unitaDiTrasporto(String consegna) {
        String c = senzaZeri(consegna.trim());
        String c10 = "0".repeat(Math.max(0, 10 - c.length())) + c;
        String filtro = FU_POSIZIONI + "/any(i:i/" + FU_DOCUMENTO_BASE + " eq " + lit(c)
                + (c10.equals(c) ? "" : " or i/" + FU_DOCUMENTO_BASE + " eq " + lit(c10)) + ")";
        List<UnitaTrasporto> out = new ArrayList<>();
        for (Map<String, Object> r : s4.getCollection(FU + "FreightUnit?$select=TransportationOrderUUID,TransportationOrder"
                + "&$filter=" + enc(filtro))) {
            out.add(new UnitaTrasporto(text(r, "TransportationOrder"), text(r, "TransportationOrderUUID")));
        }
        return out;
    }

    @Override
    public OrdineTrasportoSap creaOrdineTrasporto(String tipo) {
        // POST diretto sull'entita' disabilitato (SADL_ENTITY_RUNTIME/011): si crea con l'azione sulla collezione
        WriteResult r = s4.action(FO + "FreightOrder/SAP__self.CreateFreightOrder", null,
                Map.of("TransportationOrderType", tipo, "TransportationOrder", ""));
        if (r.outcome() == WriteResult.Outcome.UNCERTAIN) {
            throw new IllegalStateException("Esito incerto della creazione dell'ordine di trasporto (" + r.message()
                    + "): controllare in SAP se e' nato un FO senza riferimento prima di riprovare");
        }
        richiedi(r, "Ordine di trasporto non creato");
        String uuid = text(r.data(), "TransportationOrderUUID");
        String numero = text(r.data(), "TransportationOrder");
        if (uuid == null || numero == null) {
            throw new IllegalStateException("Ordine di trasporto creato ma senza numero/UUID nella risposta: controllare in SAP");
        }
        return new OrdineTrasportoSap(numero, uuid);
    }

    @Override
    public void completaOrdineTrasporto(String uuidOrdine, String vettore, String organizzazioneAcquisti,
                                        String gruppoAcquisti, String riferimento, String responsabile) {
        // Carrier e' calcolato: si scrive CarrierUUID, cioe' il BusinessPartnerUUID del vettore
        Map<String, Object> bp = s4.getJson(BP + "A_BusinessPartner(" + lit(vettore.trim())
                + ")?$select=BusinessPartner,BusinessPartnerUUID&$format=json");
        String carrierUuid = text(bp, "BusinessPartnerUUID");
        if (carrierUuid == null) {
            throw new IllegalStateException("UUID del business partner " + vettore + " non letto da SAP");
        }
        // un campo per volta (15/12): una PATCH unica andava in dump CONVT_DATA_LOSS senza dire su quale campo
        String path = FO + "FreightOrder(" + uuidOrdine + ")";
        Map<String, Object> dati = new java.util.LinkedHashMap<>();
        dati.put("CarrierUUID", carrierUuid);
        dati.put("TranspPurgOrgExtID", organizzazioneAcquisti);
        dati.put("TranspPurgGroupExtID", gruppoAcquisti);
        dati.put("TranspOrdPartnerReference", riferimento);
        if (responsabile != null && !responsabile.isBlank()) {
            dati.put("TranspOrdResponsiblePerson", responsabile);
        }
        for (var campo : dati.entrySet()) {
            Entity e = s4.read(path);
            Object attuale = e.data().get(campo.getKey());
            if (attuale != null && String.valueOf(attuale).equalsIgnoreCase(String.valueOf(campo.getValue()))) {
                continue;   // gia' scritto (ripresa)
            }
            LOG.log(System.Logger.Level.INFO, "FO " + uuidOrdine + ": PATCH " + campo.getKey() + "=" + campo.getValue()
                    + " (ETag " + e.etag() + ")");
            richiedi(s4.patch(path, etagO(e.etag()), Map.of(campo.getKey(), campo.getValue())),
                    "Campo " + campo.getKey() + "='" + campo.getValue() + "' non scritto sull'ordine di trasporto");
        }
    }

    @Override
    public java.util.Set<String> unitaAssegnate(String uuidOrdine) {
        Map<String, Object> fo = s4.getJson(FO + "FreightOrder(" + uuidOrdine + ")?$select=TransportationOrderUUID"
                + "&$expand=_FreightOrderItem($select=TranspOrdItem,FreightUnitUUID)");
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (Map<String, Object> i : espansione(fo.get("_FreightOrderItem"))) {
            String u = text(i, "FreightUnitUUID");
            if (u != null && !u.isBlank() && !u.startsWith("00000000-0000")) out.add(u);
        }
        return out;
    }

    @Override
    public void assegnaUnita(String uuidOrdine, List<String> uuidUnita) {
        String path = FO + "FreightOrder(" + uuidOrdine + ")";
        Entity e = s4.read(path);
        List<Map<String, Object>> unita = new ArrayList<>();
        uuidUnita.forEach(u -> unita.add(Map.of("FreightUnitUUID", u)));
        // successo: 200 con corpo vuoto
        richiedi(s4.action(path + "/SAP__self.AssignFreightUnit", etagO(e.etag()), Map.of("_FreightUnits", unita)),
                "Unita' di trasporto non assegnate all'ordine di trasporto");
    }

    @Override
    public List<Fermata> fermate(String uuidOrdine) {
        Map<String, Object> fo = s4.getJson(FO + "FreightOrder(" + uuidOrdine + ")?$select=TransportationOrderUUID"
                + "&$expand=_FreightOrderStop($select=TransportationOrderStopUUID,TransportationOrderStop,"
                + "TranspOrdStopCategory,LocationId,TranspOrdStopSequencePosition)");
        List<Map<String, Object>> stop = ordineFermate(espansione(fo.get("_FreightOrderStop")));
        List<Fermata> out = new ArrayList<>();
        int n = 0;
        for (Map<String, Object> m : stop) {
            out.add(new Fermata(text(m, "TransportationOrderStopUUID"), ++n, text(m, "LocationId"),
                    "I".equals(text(m, "TranspOrdStopCategory"))));
        }
        return out;
    }

    @Override
    public void impostaVeicolo(String uuidOrdine, String gruppoEquipment, String tipoEquipment, String targa,
                               String paeseTarga) {
        Map<String, Object> dati = new java.util.LinkedHashMap<>();
        if (pieno(gruppoEquipment)) dati.put("TransportationEquipmentGroup", gruppoEquipment.trim());
        if (pieno(tipoEquipment)) dati.put("TransportationEquipmentType", tipoEquipment.trim());
        if (pieno(targa)) dati.put("TranspEquipmentPlateNumber", targa.trim().toUpperCase(java.util.Locale.ROOT));
        if (pieno(targa) && pieno(paeseTarga)) dati.put("TranspEquipRegistrationCountry", paeseTarga.trim());
        if (dati.isEmpty()) {
            return;
        }
        // la posizione veicolo la crea SAP con il FO (categoria AVR, tipo TRUC: FO 6600000360 del 15/12)
        Map<String, Object> fo = s4.getJson(FO + "FreightOrder(" + uuidOrdine + ")?$select=TransportationOrderUUID"
                + "&$expand=_FreightOrderItem($select=TransportationOrderItemUUID,TranspOrdItemCategory)");
        Map<String, Object> avr = espansione(fo.get("_FreightOrderItem")).stream()
                .filter(i -> "AVR".equals(text(i, "TranspOrdItemCategory"))).findFirst()
                .orElseThrow(() -> new IllegalStateException("l'ordine di trasporto non ha la posizione veicolo (AVR)"));
        // indirizzo diretto: la PATCH attraverso FreightOrder(...)/_FreightOrderItem(...) SAP la rifiuta (501
        // "updates along non-containment navigations only allowed with multiplicity 0..1", FO 6600000366, 16/12)
        String path = FO + "FreightOrderItem(" + text(avr, "TransportationOrderItemUUID") + ")";
        Entity e = s4.read(path);
        LOG.log(System.Logger.Level.INFO, "FO " + uuidOrdine + ": veicolo " + dati);
        richiedi(s4.patch(path, etagO(e.etag()), dati), "Veicolo " + dati + " non scritto sull'ordine di trasporto");
    }

    private static boolean pieno(String s) {
        return s != null && !s.isBlank();
    }

    @Override
    public void annullaOrdineTrasporto(String uuidOrdine) {
        String path = FO + "FreightOrder(" + uuidOrdine + ")";
        Entity e = s4.read(path);
        richiedi(s4.action(path + "/SAP__self.CancelFreightOrder", etagO(e.etag()), Map.of()),
                "Ordine di trasporto non annullato");
    }

    /**
     * Fermate nella sequenza del viaggio. Il numero della fermata NON e' la sequenza (FO 6600000359, 15/12: 10, 20,
     * 40, 30 = partenza, arrivo dal primo cliente, ripartenza dal primo cliente, arrivo al secondo): fa fede l'ordine in
     * cui SAP le restituisce, con la prima (posizione F) in testa e l'ultima (L) in coda per sicurezza.
     */
    static List<Map<String, Object>> ordineFermate(List<Map<String, Object>> fermate) {
        List<Map<String, Object>> out = new ArrayList<>();
        fermate.stream().filter(m -> "F".equals(text(m, "TranspOrdStopSequencePosition"))).forEach(out::add);
        fermate.stream().filter(m -> !"F".equals(text(m, "TranspOrdStopSequencePosition"))
                && !"L".equals(text(m, "TranspOrdStopSequencePosition"))).forEach(out::add);
        fermate.stream().filter(m -> "L".equals(text(m, "TranspOrdStopSequencePosition"))).forEach(out::add);
        return out;
    }

    /** Navigazione espansa: lista diretta in OData V4, {@code {results: [...]}} in V2. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> espansione(Object navigazione) {
        if (navigazione instanceof List<?> l) {
            List<Map<String, Object>> out = new ArrayList<>();
            l.forEach(x -> { if (x instanceof Map<?, ?> m) out.add((Map<String, Object>) m); });
            return out;
        }
        return risultati(navigazione);
    }

    private static void richiedi(WriteResult r, String cosa) {
        if (!r.done()) {
            throw new IllegalStateException(cosa + " (" + r.outcome() + " " + r.status() + ": " + r.message() + ")");
        }
    }
}
