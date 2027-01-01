package it.eone.vendite.connector.s4public;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Configurazione dell'installazione per gli ordini su S/4 Public. Nessun segreto: le credenziali restano nelle
 * variabili {@code EONE_S4_<NOME>_*} lette da {@code S4System.fromEnv} (R16).
 *
 * <p>Chiavi (prefisso {@value #PREFISSO}):</p>
 * <ul>
 *   <li>{@code tipoOrdine}, {@code organizzazione}, {@code canale}, {@code settore} (settore merceologico, SPART): area vendite dell'ordine;</li>
 *   <li>{@code campoIdEsterno}: campo di estensione di testata con l'id del carrello (spike P2), es.
 *       {@code YY1_IdCarrello_SDH};</li>
 *   <li>{@code strategia}: {@code COMPONENTI} oppure {@code NETTO_TESTO} (S18);</li>
 *   <li>{@code condizione.<codice componente>}: tipo condizione SAP, es. {@code condizione.BASE=PMP0} (COMPONENTI);</li>
 *   <li>{@code condizioneNetto}: condizione del prezzo netto (NETTO_TESTO), es. {@code PMP0};</li>
 *   <li>{@code testo.id}, {@code testo.lingua}: testo di posizione con la derivazione (NETTO_TESTO; lingua
 *       predefinita {@code IT}).</li>
 * </ul>
 */
public record ConfigurazioneS4Vendite(String tipoOrdine, String organizzazione, String canale, String settore,
                                      String campoIdEsterno, Strategia strategia, Map<String, String> condizioni,
                                      String condizioneNetto, String idTesto, String lingua) {

    public static final String PREFISSO = "vendite.s4.";

    /** Come si scrive il prezzo nell'ordine (S18). */
    public enum Strategia {
        /** Ogni componente del prezzo diventa una condizione manuale, con la mappatura. */
        COMPONENTI,
        /** Una sola condizione con il netto unitario, la derivazione in un testo di posizione. */
        NETTO_TESTO
    }

    /** Nome di campo OData: finisce in un $filter, quindi niente altro che lettere, cifre e trattini bassi. */
    private static final Pattern NOME_CAMPO = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

    public ConfigurazioneS4Vendite {
        richiesto(tipoOrdine, "tipoOrdine");
        richiesto(organizzazione, "organizzazione");
        richiesto(canale, "canale");
        richiesto(settore, "settore");
        richiesto(campoIdEsterno, "campoIdEsterno");
        if (!NOME_CAMPO.matcher(campoIdEsterno).matches()) {
            throw new IllegalArgumentException(PREFISSO + "campoIdEsterno non valido: " + campoIdEsterno);
        }
        Objects.requireNonNull(strategia, PREFISSO + "strategia");
        condizioni = Map.copyOf(condizioni == null ? Map.of() : condizioni);
        lingua = lingua == null || lingua.isBlank() ? "IT" : lingua.trim();
        if (strategia == Strategia.COMPONENTI && condizioni.isEmpty()) {
            throw new IllegalArgumentException("Strategia COMPONENTI senza nessuna " + PREFISSO + "condizione.*");
        }
        if (strategia == Strategia.NETTO_TESTO) {
            richiesto(condizioneNetto, "condizioneNetto");
        }
    }

    public static ConfigurazioneS4Vendite da(Properties p) {
        Map<String, String> condizioni = new LinkedHashMap<>();
        for (String k : p.stringPropertyNames()) {
            if (k.startsWith(PREFISSO + "condizione.")) {
                String v = p.getProperty(k).trim();
                if (!v.isEmpty()) condizioni.put(k.substring((PREFISSO + "condizione.").length()), v);
            }
        }
        String strategia = valore(p, "strategia");
        return new ConfigurazioneS4Vendite(valore(p, "tipoOrdine"), valore(p, "organizzazione"), valore(p, "canale"),
                valore(p, "settore"), valore(p, "campoIdEsterno"),
                strategia == null ? null : Strategia.valueOf(strategia.toUpperCase()), condizioni,
                valore(p, "condizioneNetto"), valore(p, "testo.id"), valore(p, "testo.lingua"));
    }

    private static String valore(Properties p, String chiave) {
        String v = p.getProperty(PREFISSO + chiave);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static void richiesto(String v, String chiave) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("Configurazione mancante: " + PREFISSO + chiave);
        }
    }
}
