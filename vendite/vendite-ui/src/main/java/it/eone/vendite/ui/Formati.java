package it.eone.vendite.ui;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Numeri, importi e date come li legge un utente italiano; e la lettura di quello che scrive. */
public final class Formati {

    private static final DecimalFormatSymbols IT = DecimalFormatSymbols.getInstance(Locale.ITALY);
    private static final DateTimeFormatter DATA_ORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Rome"));

    private Formati() {
    }

    /** Importo a 2 decimali con i separatori delle migliaia: 13.558,57. */
    public static String importo(BigDecimal v) {
        if (v == null) return "";
        return new DecimalFormat("#,##0.00", IT).format(v.setScale(2, RoundingMode.HALF_UP));
    }

    /** Quantita' o prezzo senza zeri inutili: 1.234,5 / 10,9875. */
    public static String numero(BigDecimal v) {
        if (v == null) return "";
        BigDecimal s = v.stripTrailingZeros();
        int dec = Math.max(0, s.scale());
        return new DecimalFormat(dec == 0 ? "#,##0" : "#,##0." + "0".repeat(dec), IT).format(s);
    }

    public static String dataOra(Instant i) {
        return i == null ? "" : DATA_ORA.format(i);
    }

    /**
     * Legge un numero scritto dall'utente: "1234,5", "1.234,5", "1234.5". Con la virgola il punto e' il separatore
     * delle migliaia; senza virgola il punto e' il decimale.
     */
    public static BigDecimal leggi(String testo) {
        if (testo == null || testo.isBlank()) throw new NumberFormatException("vuoto");
        String t = testo.trim().replace(" ", "").replace("'", "");
        if (t.contains(",")) t = t.replace(".", "").replace(',', '.');
        return new BigDecimal(t);
    }
}
