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
     * Imballo con la sua origine: "ZIMB01 (S)" specifico per il cliente, "(G)" generale per il materiale, "(C)"
     * cliente + gruppo merci, "(F)" gruppo merci (famiglia); vuoto se manca.
     */
    public static String imballo(it.eone.carico.core.modello.EsitoImballo esito) {
        if (esito instanceof it.eone.carico.core.modello.EsitoImballo.Eccezione e) {
            return e.codice() + " (E)";   // "X5 (E)" o, con piu' imballi, "Misto (E)"
        }
        if (esito instanceof it.eone.carico.core.modello.EsitoImballo.Mancante m) {
            return m.motivo().startsWith("Imballo di eccezione") ? "Da rivedere (E)" : "";
        }
        if (!(esito instanceof it.eone.carico.core.modello.EsitoImballo.Risolto r)) return "";
        return r.imballo().codice() + " (" + r.origine().sigla() + ")";
    }

    /**
     * Dettaglio dell'imballo per il tooltip: le parti di un'eccezione ("X5: 1.200 kg, 40 kg/collo, 30 colli/bancale"),
     * il motivo se manca, la composizione se risolto.
     */
    public static String dettaglioImballo(it.eone.carico.core.modello.EsitoImballo esito) {
        if (esito instanceof it.eone.carico.core.modello.EsitoImballo.Eccezione e) {
            StringBuilder sb = new StringBuilder("Imballo di eccezione:");
            for (var p : e.parti()) {
                sb.append("\n").append(p.imballo().codice()).append(": ").append(kg(p.quantita())).append(" – ")
                        .append(kg(p.imballo().quantitaPerImballo())).append(" per collo, ")
                        .append(p.imballo().imballiPerPallet()).append(" colli per bancale");
            }
            return sb.toString();
        }
        if (esito instanceof it.eone.carico.core.modello.EsitoImballo.Mancante m) {
            return m.motivo();
        }
        if (esito instanceof it.eone.carico.core.modello.EsitoImballo.Risolto r) {
            var i = r.imballo();
            return i.codice() + " – " + kg(i.quantitaPerImballo()) + " per collo, "
                    + (i.sfuso() ? "colli sfusi senza bancale" : i.imballiPerPallet() + " colli per bancale")
                    + switch (r.origine()) {
                        case SPECIFICO -> " (specifico per il cliente)";
                        case GENERALE -> " (generale per il materiale)";
                        case CLIENTE_GRUPPO -> " (per il cliente e il gruppo merci)";
                        case GRUPPO -> " (per il gruppo merci)";
                    };
        }
        return "";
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
