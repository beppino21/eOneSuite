package it.eone.carico.ui;

import it.eone.carico.core.regole.EsitoCopertura;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

/** Testi e colori delle schermate del carico, uguali ovunque (e provati dai test). */
public final class Formati {

    private static final DateTimeFormatter GIORNO = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private Formati() {
    }

    public static String kg(BigDecimal v) {
        if (v == null) {
            return "";
        }
        DecimalFormat f = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.ITALY));
        return f.format(v.setScale(0, RoundingMode.HALF_UP));
    }

    public static String kg(Optional<BigDecimal> v) {
        return v.map(Formati::kg).orElse("");
    }

    /**
     * Imballo con la sua origine: "ZIMB01 (S)" specifico per il cliente, "(G)" generale per il materiale;
     * vuoto se manca.
     */
    public static String imballo(it.eone.carico.core.modello.EsitoImballo esito) {
        if (!(esito instanceof it.eone.carico.core.modello.EsitoImballo.Risolto r)) return "";
        return r.imballo().codice() + (r.origine() == it.eone.carico.core.modello.EsitoImballo.Origine.SPECIFICO ? " (S)" : " (G)");
    }

    public static String data(LocalDate d) {
        return d == null ? "" : GIORNO.format(d);
    }

    public static String copertura(EsitoCopertura e) {
        return switch (e) {
            case COPERTA -> "Coperta";
            case ATTENZIONE_PIU_PARTITE -> "Piu' partite";
            case PARZIALE -> "Parziale";
            case SCOPERTA -> "Scoperta";
        };
    }

    /** Stessi colori di eWF: verde, giallo, rosso chiari. */
    public static String coloreCopertura(EsitoCopertura e) {
        return switch (e) {
            case COPERTA -> "#C8E6C9";
            case ATTENZIONE_PIU_PARTITE -> "#FFF59D";
            case PARZIALE -> "#FFCC80";
            case SCOPERTA -> "#FFCDD2";
        };
    }
}
