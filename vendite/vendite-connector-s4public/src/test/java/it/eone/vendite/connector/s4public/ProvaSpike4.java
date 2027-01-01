package it.eone.vendite.connector.s4public;

import it.eone.connector.s4public.S4System;
import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.modello.Quantita;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.porte.EsitoScrittura;
import it.eone.vendite.core.porte.LetturaOrdine;
import it.eone.vendite.core.porte.OrdineDaCreare;
import it.eone.vendite.core.porte.Ricerca;
import it.eone.vendite.core.prezzi.ComponentePrezzo;
import it.eone.vendite.core.prezzi.ContestoPrezzo;
import it.eone.vendite.core.prezzi.MotorePrezzi;
import it.eone.vendite.core.prezzi.PrezzoRiga;
import it.eone.vendite.core.prezzi.TipoComponente;

import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static it.eone.connector.s4public.S4System.enc;
import static it.eone.connector.s4public.S4System.lit;
import static it.eone.connector.s4public.S4System.text;

/**
 * Spike 4 (Vendite – Spike sul tenant, cap. 2) eseguito con il connettore vero: passi 4.1–4.5. Non e' un test
 * automatico (scrive sul tenant): si lancia a mano da Eclipse, Run As &gt; Java Application, con il percorso del
 * file di configurazione come argomento (modello: {@code spike4.properties.esempio}) e le variabili
 * {@code EONE_S4_TEST_*} nella Run Configuration. <b>Solo tenant di test.</b>
 *
 * <p>4.6 e 4.7 (modifica in Fiori, consegna e fattura) restano a mano; poi si rilancia con {@code spike.ordine=<n>}
 * per rileggere le condizioni.</p>
 */
public final class ProvaSpike4 {

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("Uso: ProvaSpike4 <file spike4.properties>");
            System.exit(2);
        }
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(Path.of(args[0]), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        String sistema = p.getProperty("spike.sistema", "TEST");
        if (!sistema.toUpperCase().contains("TEST")) {
            throw new IllegalStateException("Lo spike gira solo sul tenant di test (spike.sistema=" + sistema + ")");
        }
        ConfigurazioneS4Vendite conf = ConfigurazioneS4Vendite.da(p);
        S4System s4 = S4System.fromEnv(sistema, System::getenv);
        OrdiniVenditaS4Public ordini = new OrdiniVenditaS4Public(s4, conf);
        System.out.println("Sistema " + s4.name() + " " + s4.baseUrl() + ", campo id " + conf.campoIdEsterno()
                + ", strategia " + conf.strategia());

        String esistente = p.getProperty("spike.ordine", "").trim();
        if (!esistente.isEmpty()) {
            condizioni(s4, esistente);
            return;
        }
        String daCercare = p.getProperty("spike.cerca", "").trim();
        if (!daCercare.isEmpty()) {
            titolo("Ricerca per id " + daCercare);
            Ricerca r = cercaConAttesa(ordini, daCercare);
            System.out.println(r);
            if (r instanceof Ricerca.Trovato t) condizioni(s4, t.numero());
            return;
        }

        String id = "CART-SPIKE4-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        BigDecimal quantita = new BigDecimal(p.getProperty("spike.quantita").trim());
        PrezzoRiga prezzo = prezzo(p, quantita);
        OrdineDaCreare ordine = ordine(p, id, quantita, prezzo);
        System.out.println("\nNetto unitario della suite " + prezzo.nettoUnitario() + ", importo atteso "
                + prezzo.importo(quantita) + " " + prezzo.valuta());

        titolo("0. Ricerca prima della creazione (deve essere NonTrovato)");
        System.out.println(ordini.cercaPerIdEsterno("", id));

        titolo("4.1 Creazione con id " + id);
        long inizio = System.currentTimeMillis();
        EsitoScrittura esito = ordini.crea(ordine);
        System.out.println(esito + "  (" + (System.currentTimeMillis() - inizio) / 1000 + " s)");
        String numero;
        if (esito instanceof EsitoScrittura.Fatto f) {
            numero = f.numero();
        } else {
            System.out.println("\nCorpo inviato:\n" + it.eone.connect.json.JsonWriter.write(ordini.corpo(ordine)));
            if (!(esito instanceof EsitoScrittura.Incerto)) return;
            titolo("Esito incerto: come il job, si cerca per id prima di ritentare");
            Ricerca r = cercaConAttesa(ordini, id);
            System.out.println(r);
            if (!(r instanceof Ricerca.Trovato t)) return;
            numero = t.numero();
        }

        titolo("4.2 Condizioni dell'ordine " + numero);
        condizioni(s4, numero);
        LetturaOrdine lettura = ordini.leggi("", numero);
        System.out.println("  confronto come il job: " + lettura + " / suite " + prezzo.importo(quantita)
                + (lettura instanceof LetturaOrdine.Letto l && l.posizioni().size() == 1
                   && l.posizioni().get(0).netto().compareTo(prezzo.importo(quantita)) == 0 ? "  -> UGUALE" : "  -> DIVERSO"));

        titolo("4.3 Ricerca per id (deve trovare " + numero + ")");
        System.out.println(ordini.cercaPerIdEsterno("", id));

        if (Boolean.parseBoolean(p.getProperty("spike.ripeti", "false"))) {
            titolo("4.4 Stesso id una seconda volta (SAP non lo impedisce: la ricerca poi segnala il doppio)");
            System.out.println(ordini.crea(ordine));
            System.out.println(ordini.cercaPerIdEsterno("", id));
        }
        if (Boolean.parseBoolean(p.getProperty("spike.prezzoZero", "false"))) {
            titolo("4.5 Prezzo zero (atteso: Respinto)");
            OrdineDaCreare.Posizione p0 = ordine.posizioni().get(0);
            List<ComponentePrezzo> zero = List.of(new ComponentePrezzo(p0.componenti().get(0).codice(),
                    TipoComponente.PREZZO, BigDecimal.ZERO, BigDecimal.ZERO, "Prezzo zero"));
            System.out.println(ordini.crea(new OrdineDaCreare(id + "-Z", "", ordine.cliente(), ordine.valuta(),
                    List.of(new OrdineDaCreare.Posizione(10, p0.materiale(), p0.quantita(), p0.unitaBase(), zero,
                            BigDecimal.ZERO)))));
        }
    }

    /** Tre ricerche a 30 secondi l'una dall'altra: l'ordine puo' comparire dopo la fine della richiesta. */
    static Ricerca cercaConAttesa(OrdiniVenditaS4Public ordini, String id) throws InterruptedException {
        Ricerca r = null;
        for (int i = 1; i <= 3; i++) {
            Thread.sleep(30_000);
            long inizio = System.currentTimeMillis();
            r = ordini.cercaPerIdEsterno("", id);
            System.out.println("  ricerca " + i + ": " + r + "  (" + (System.currentTimeMillis() - inizio) / 1000 + " s)");
            if (r instanceof Ricerca.Trovato) return r;
        }
        return r;
    }

    /** Il prezzo calcolato dal motore della suite con i componenti del file, come farebbe il carrello. */
    static PrezzoRiga prezzo(Properties p, BigDecimal quantita) {
        String[] voci = p.getProperty("spike.componenti").split(",");
        MotorePrezzi motore = new MotorePrezzi(List.of((ContestoPrezzo c) -> {
            for (String v : voci) {
                String[] x = v.trim().split(":");
                BigDecimal valore = new BigDecimal(x[2]);
                switch (TipoComponente.valueOf(x[1])) {
                    case PREZZO -> c.prezzo(x[0], valore, x[0]);
                    case PERCENTUALE -> c.percentuale(x[0], valore, x[0]);
                    case IMPORTO -> c.importo(x[0], valore, x[0]);
                }
            }
        }));
        String unita = p.getProperty("spike.unita").trim();
        Materiale m = new Materiale(p.getProperty("spike.materiale").trim(), "", unita, "", null);
        return motore.calcola(new ContestoPrezzo("-", p.getProperty("spike.cliente").trim(), m,
                new Quantita(quantita, null, null), VincoloConfezione.LIBERO, LocalDate.now(),
                p.getProperty("spike.valuta").trim()));
    }

    static OrdineDaCreare ordine(Properties p, String id, BigDecimal quantita, PrezzoRiga prezzo) {
        return new OrdineDaCreare(id, "-", p.getProperty("spike.cliente").trim(), prezzo.valuta(), List.of(
                new OrdineDaCreare.Posizione(10, p.getProperty("spike.materiale").trim(), quantita,
                        p.getProperty("spike.unita").trim(), prezzo.componenti(), prezzo.nettoUnitario())));
    }

    static void condizioni(S4System s4, String ordine) {
        for (Map<String, Object> c : s4.getCollection(OrdiniVenditaS4Public.SO
                + "A_SalesOrderItemPrElement?$format=json&$filter=" + enc("SalesOrder eq " + lit(ordine)))) {
            System.out.printf("  pos %-6s %-5s tasso %-12s %-4s importo %-12s manuale %-5s inattiva %s%n",
                    text(c, "SalesOrderItem"), text(c, "ConditionType"), text(c, "ConditionRateValue"),
                    text(c, "ConditionCurrency"), text(c, "ConditionAmount"), text(c, "ConditionIsManuallyChanged"),
                    text(c, "ConditionInactiveReason"));
        }
        for (Map<String, Object> i : s4.getCollection(OrdiniVenditaS4Public.SO
                + "A_SalesOrderItem?$format=json&$select=SalesOrderItem,RequestedQuantity,RequestedQuantityUnit,NetAmount,"
                + "TransactionCurrency&$filter=" + enc("SalesOrder eq " + lit(ordine)))) {
            System.out.println("  pos " + text(i, "SalesOrderItem") + ": quantita' " + text(i, "RequestedQuantity") + " "
                    + text(i, "RequestedQuantityUnit") + ", netto SAP " + text(i, "NetAmount") + " "
                    + text(i, "TransactionCurrency") + "  <- confrontare con l'importo atteso della suite");
        }
    }

    private static void titolo(String t) {
        System.out.println("\n== " + t);
    }
}
