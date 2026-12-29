package it.eone.carico.ui.web;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Configurazione NON segreta di una webapp del carico (standard o del cliente), da file properties fuori dal war
 * (modelli: {@code carico-web.properties.esempio}, {@code lamplast-carico.properties.esempio}).
 * I segreti stanno solo in variabili d'ambiente (R16), con il prefisso della webapp: vedi {@link AvvioWebCarico}.
 *
 * <p>Il file completo resta disponibile in {@link #proprieta()} per le impostazioni proprie del cliente.</p>
 */
public record ConfigurazioneWeb(
        String societa,
        String stabilimento,
        String sapSistema,
        String dbUrl,
        String dbUtente,
        int dbPool,
        String oidcIssuer,
        String oidcClient,
        String appBaseUrl,
        String utenteSviluppo,
        Properties proprieta) {

    private static final String[] VIETATE = {"db.password", "oidc.secret", "oidc.clientSecret", "sap.password",
            "sap.utente", "wms.apiKey"};

    public static ConfigurazioneWeb da(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return da(p);
    }

    static ConfigurazioneWeb da(Properties p) {
        for (String vietata : VIETATE) {
            if (p.getProperty(vietata) != null) {
                throw new IllegalStateException("'" + vietata + "' non va nel file di configurazione:"
                        + " i segreti stanno solo in variabili d'ambiente (R16)");
            }
        }
        String pool = opz(p, "db.pool");
        return new ConfigurazioneWeb(
                req(p, "societa"),
                opz(p, "stabilimento"),
                req(p, "sap.sistema"),
                req(p, "db.url"),
                req(p, "db.utente"),
                pool == null ? 5 : Integer.parseInt(pool),
                opz(p, "oidc.issuer"),
                opz(p, "oidc.client"),
                opz(p, "app.baseUrl"),
                opz(p, "accesso.sviluppo"),
                p);
    }

    /**
     * Chiave del file: indirizzo per aprire una consegna nel Launchpad SAP, con {consegna} al posto del numero
     * (es. l'URL dell'app di modifica della consegna). Senza la chiave il numero si vede ma non si apre.
     */
    public static final String LINK_CONSEGNA = "sap.link.consegna";

    /** Chiave del file: {@code automatica} se la spedizione registra anche l'uscita merci; default: la fa l'ufficio. */
    public static final String USCITA_MERCI = "spedizione.uscitaMerci";

    /** Chiavi del cruscotto: giorni prima e dopo oggi proposti come date "da" e "a" (l'utente le cambia). */
    public static final String GIORNI_PRIMA = "cruscotto.giorniPrima";
    public static final String GIORNI_DOPO = "cruscotto.giorniDopo";
    /** Tipi d'ordine da preparare, separati da virgola (es. OR,ZOR); senza chiave tutti. */
    public static final String TIPI_ORDINE = "cruscotto.tipiOrdine";

    /**
     * Chiave del file: condizioni di spedizione rilevanti per il trasporto (freight unit, ordine di trasporto),
     * separate da virgola (Lamplast: 05,06). Senza la chiave nessun avviso nel Viaggio.
     */
    public static final String CONDIZIONI_TRASPORTO = "carico.tm.condizioniSpedizione";
    /** Chiavi del file: organizzazione e gruppo acquisti di trasporto (ID esterni TM), per l'ordine di trasporto. */
    public static final String ORG_ACQUISTI = "carico.tm.organizzazioneAcquisti";
    public static final String GRUPPO_ACQUISTI = "carico.tm.gruppoAcquisti";
    /** Chiave del file: tipo dell'ordine di trasporto (freight order) da creare, es. SFO2 (15/12). */
    public static final String TIPO_ORDINE_TRASPORTO = "carico.tm.tipoOrdineTrasporto";
    /**
     * Chiave del file: responsabile dell'ordine di trasporto (TranspOrdResponsiblePerson). Senza, SAP non determina le
     * spese di trasporto (funzionali, 15/12): il FO si crea lo stesso, con una nota.
     */
    public static final String RESPONSABILE_TRASPORTO = "carico.tm.responsabile";
    /** Chiavi del file (16/12): gruppo di equipment dei veicoli (es. STR) e paese delle targhe (predefinito IT). */
    public static final String GRUPPO_VEICOLI = "carico.tm.gruppoVeicoli", PAESE_TARGA = "carico.tm.paeseTarga";
    /** Chiave del file: ora presunta di carico predefinita, es. "08:00" (17/12). */
    public static final String ORA_CARICO = "carico.trasporto.oraCarico";
    /** Chiave del file: ampiezza predefinita della finestra di carico in ore, es. 2 -> "8:00-10:00" (17/12). */
    public static final String ORE_FINESTRA = "carico.trasporto.ampiezzaFinestraOre";
    /** Chiave del 15/12 sostituita dalle due precedenti: se c'e' ancora nel file, all'avvio si avvisa. */
    public static final String FINESTRA_CARICO_VECCHIA = "carico.trasporto.finestraCarico";

    /** Ora di carico predefinita; vuota o scritta male = nessuna (con avviso nel log). */
    public java.time.LocalTime oraCarico() {
        String v = valore(ORA_CARICO);
        if (v == null || v.isBlank()) return null;
        try {
            return java.time.LocalTime.parse(v.trim().length() == 4 ? "0" + v.trim() : v.trim());
        } catch (java.time.format.DateTimeParseException e) {
            System.getLogger(ConfigurazioneWeb.class.getName()).log(System.Logger.Level.WARNING,
                    ORA_CARICO + "=" + v + " non e' un'ora (es. 08:00): ignorata");
            return null;
        }
    }

    /** Ampiezza predefinita in ore; vuota o fuori da 1-24 = nessuna (si usano 2 ore). */
    public Integer oreFinestra() {
        String v = valore(ORE_FINESTRA);
        if (v == null || v.isBlank()) return null;
        try {
            int n = Integer.parseInt(v.trim());
            if (n >= 1 && n <= 24) return n;
        } catch (NumberFormatException e) {
            // sotto
        }
        System.getLogger(ConfigurazioneWeb.class.getName()).log(System.Logger.Level.WARNING,
                ORE_FINESTRA + "=" + v + " non e' un numero di ore da 1 a 24: ignorata");
        return null;
    }

    /** Chiave del file: giorni del programma spedizione proposto, da domani (18/12). 1 = solo domani; senza = 7. */
    public static final String GIORNI_PROGRAMMA = "carico.programma.giorni";

    /** Unita' di misura gia' in kg, separate da virgola (28/12). Senza chiave: KG. */
    public static final String UNITA_PESO = "carico.unita.peso";

    public java.util.List<String> unitaPeso() {
        String v = valore(UNITA_PESO);
        if (v == null || v.isBlank()) return java.util.List.of("KG");
        return java.util.Arrays.stream(v.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    /** Giorni del programma proposto; vuoto o scritto male = quelli di base (con avviso nel log). */
    public Integer giorniProgramma() {
        String v = valore(GIORNI_PROGRAMMA);
        if (v == null || v.isBlank()) return null;
        try {
            int n = Integer.parseInt(v.trim());
            if (n >= 1 && n <= 60) return n;
        } catch (NumberFormatException e) {
            // sotto
        }
        System.getLogger(ConfigurazioneWeb.class.getName()).log(System.Logger.Level.WARNING,
                GIORNI_PROGRAMMA + "=" + v + " non e' un numero di giorni da 1 a 60: ignorata");
        return null;
    }

    /** Parametri per l'ordine di trasporto; incompleti = pulsante spento con la spiegazione. */
    public it.eone.carico.core.servizi.OrdineTrasportoService.Parametri parametriTm() {
        return new it.eone.carico.core.servizi.OrdineTrasportoService.Parametri(valore(TIPO_ORDINE_TRASPORTO),
                valore(ORG_ACQUISTI), valore(GRUPPO_ACQUISTI), valore(RESPONSABILE_TRASPORTO), valore(GRUPPO_VEICOLI),
                valore(PAESE_TARGA));
    }

    public java.util.Set<String> condizioniTrasporto() {
        String v = valore(CONDIZIONI_TRASPORTO);
        if (v == null) return java.util.Set.of();
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (String t : v.split(",")) {
            if (!t.isBlank()) out.add(t.trim());
        }
        return out;
    }

    public Integer giorniPrima() { return intero(GIORNI_PRIMA); }
    public Integer giorniDopo() { return intero(GIORNI_DOPO); }

    public java.util.Set<String> tipiOrdine() {
        String v = valore(TIPI_ORDINE);
        if (v == null) return java.util.Set.of();
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (String t : v.split(",")) {
            if (!t.isBlank()) out.add(t.trim().toUpperCase());
        }
        return out;
    }

    private Integer intero(String chiave) {
        String v = valore(chiave);
        if (v == null) return null;
        try {
            int n = Integer.parseInt(v.trim());
            if (n < 0) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Configurazione: " + chiave + " deve essere un numero di giorni >= 0, non '" + v + "'");
        }
    }

    public boolean uscitaMerciAutomatica() {
        return "automatica".equalsIgnoreCase(valore(USCITA_MERCI));
    }

    /** Chiave del file: login (separati da virgola) che possono condurre il carico a mano; {@code *} = tutti. */
    public static final String CARICO_MANUALE = "carico.manuale.utenti";

    /**
     * Vero se l'utente puo' prendere in mano il carico quando FCS non e' disponibile. Per ora un elenco nel file
     * di configurazione (senza la chiave nessuno puo'); con i ruoli di eone-org (R03) diventera' un ruolo.
     */
    public boolean caricoManualeAmmesso(String login) {
        String elenco = valore(CARICO_MANUALE);
        if (elenco == null || login == null) {
            return false;
        }
        for (String u : elenco.split(",")) {
            String t = u.trim();
            if (t.equals("*") || t.equalsIgnoreCase(login)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Chiave del file: login (separati da virgola) dell'ufficio spedizioni, che possono cambiare l'imballo di una riga
     * (15/12). Senza la chiave tutti, come prima; {@code *} = tutti. Con i ruoli di eone-org (R03) diventera' un ruolo.
     */
    public static final String SPEDIZIONI = "carico.spedizioni.utenti";

    public boolean ufficioSpedizioni(String login) {
        String elenco = valore(SPEDIZIONI);
        if (elenco == null) {
            return true;
        }
        if (login == null) {
            return false;
        }
        for (String u : elenco.split(",")) {
            String t = u.trim();
            if (t.equals("*") || t.equalsIgnoreCase(login)) {
                return true;
            }
        }
        return false;
    }

    public boolean conOidc() {
        return oidcIssuer != null;
    }

    /** Ingresso senza login: solo se non c'e' l'identity provider e il file lo chiede esplicitamente. */
    public boolean conAccessoSviluppo() {
        return !conOidc() && utenteSviluppo != null;
    }

    private static String req(Properties p, String chiave) {
        String v = opz(p, chiave);
        if (v == null) {
            throw new IllegalStateException("Parametro di configurazione mancante: " + chiave);
        }
        return v;
    }

    /** Impostazione facoltativa del file, per i parametri propri del cliente; null se assente o vuota. */
    public String valore(String chiave) {
        return opz(proprieta, chiave);
    }

    private static String opz(Properties p, String chiave) {
        String v = p.getProperty(chiave);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** Per il log di avvio: niente segreti (non ce ne sono), si' le scelte importanti. */
    @Override
    public String toString() {
        return "societa=" + societa + " stabilimento=" + stabilimento + " sap=" + sapSistema + " db=" + dbUrl
                + " accesso=" + (conOidc() ? "OIDC " + oidcIssuer : conAccessoSviluppo() ? "SVILUPPO senza login" : "nessuno");
    }
}
