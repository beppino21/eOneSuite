package it.eone.carico.ui;

import it.eone.carico.core.modello.AnagraficaVettore;
import it.eone.carico.core.porte.ConnettoreSap.Fornitore;
import it.eone.carico.core.servizi.VettoriService;

import java.io.Serializable;
import java.util.List;
import java.util.Objects;

/**
 * Modello della pagina "Vettori" (12/12): fornitori di SAP abilitati come vettori. Si cercano in SAP, si abilitano,
 * poi si possono disattivare o annotare.
 */
public class VettoriModello implements Serializable {

    private static final long serialVersionUID = 1L;

    private final transient VettoriService servizio;
    private final String societa;
    private List<AnagraficaVettore> elenco = List.of();
    private List<Fornitore> trovati = List.of();
    private String ricerca = "";
    private AnagraficaVettore scelto;
    private String nota = "";
    private boolean attivo = true;
    /** Finestra di carico proposta per i Viaggi del vettore (26/12), come testo della pagina: vuoti = quelli del file. */
    private String oraCarico = "";
    private String oreFinestra = "";

    public VettoriModello(VettoriService servizio, String societa) {
        this.servizio = Objects.requireNonNull(servizio);
        this.societa = Objects.requireNonNull(societa);
    }

    /** Fornitori (elenco e trovati) con il ruolo Carrier in SAP; null = non si sa. */
    private java.util.Set<String> carrier;

    public void carica() {
        elenco = servizio.elenco(societa);
        rileggiCarrier();
    }

    private void rileggiCarrier() {
        java.util.Set<String> codici = new java.util.LinkedHashSet<>();
        elenco.forEach(v -> codici.add(v.fornitore()));
        trovati.forEach(f -> codici.add(f.codice()));
        carrier = servizio.carrier(codici).orElse(null);
    }

    /** "Si'", "No" o "?" (SAP non ha risposto): il ruolo Carrier serve per l'ordine di trasporto. */
    public String carrier(String fornitore) {
        return carrier == null ? "?" : carrier.contains(fornitore) ? "Si'" : "No";
    }
    public List<AnagraficaVettore> elenco() { return elenco; }
    public List<Fornitore> trovati() { return trovati; }

    /** Vero se l'elenco "trovati" viene dalla ricerca tra i Carrier di SAP (26/12), falso se tra tutti i fornitori. */
    private boolean traCarrier;

    /** Ricerca tra tutti i fornitori di SAP: il testo e' obbligatorio (sono migliaia). */
    public void cerca() {
        trovati = servizio.cercaInSap(ricerca);
        traCarrier = false;
        rileggiCarrier();
    }

    /** Ricerca tra i fornitori con ruolo Carrier in SAP, anche gia' vettori; il testo e' facoltativo (26/12). */
    public void cercaCarrier() {
        trovati = servizio.cercaCarrier(ricerca);
        traCarrier = true;
        rileggiCarrier();
    }

    public boolean isTraCarrier() { return traCarrier; }

    /** Fornitori della lista non ancora abilitati. */
    public List<Fornitore> daAbilitare() {
        return trovati.stream().filter(f -> !abilitato(f)).toList();
    }

    /** Abilita tutti quelli della lista non ancora vettori; restituisce quanti. */
    public int abilitaTutti() {
        int n = servizio.importa(societa, daAbilitare());
        carica();
        return n;
    }

    /** Abilita il fornitore trovato in SAP e lo mette in modifica. */
    public AnagraficaVettore abilita(Fornitore f) {
        AnagraficaVettore v = servizio.abilita(societa, f.codice());
        carica();
        modifica(v);
        return v;
    }

    public boolean abilitato(Fornitore f) {
        return elenco.stream().anyMatch(v -> v.fornitore().equals(f.codice()));
    }

    public void modifica(AnagraficaVettore v) {
        scelto = v;
        nota = v.nota() == null ? "" : v.nota();
        attivo = v.attivo();
        oraCarico = v.oraCarico() == null ? "" : v.oraCarico().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
        oreFinestra = v.oreFinestra() == null ? "" : String.valueOf(v.oreFinestra());
    }

    /** "8.30", "8:30", "830" o "8" -> 08:30 / 08:00; vuoto -> null. */
    static java.time.LocalTime ora(String testo) {
        String t = testo == null ? "" : testo.trim().replace('.', ':');
        if (t.isEmpty()) return null;
        try {
            if (!t.contains(":")) {
                t = t.length() <= 2 ? t + ":00" : t.substring(0, t.length() - 2) + ":" + t.substring(t.length() - 2);
            }
            String[] p = t.split(":");
            return java.time.LocalTime.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        } catch (RuntimeException e) {
            throw new it.eone.carico.core.modello.TransizioneNonAmmessa("Ora di carico non valida: " + testo + " (es. 08:00)");
        }
    }

    static Integer ore(String testo) {
        String t = testo == null ? "" : testo.trim();
        if (t.isEmpty()) return null;
        try {
            return Integer.valueOf(t);
        } catch (NumberFormatException e) {
            throw new it.eone.carico.core.modello.TransizioneNonAmmessa("Ampiezza della finestra: un numero di ore da 1 a 24");
        }
    }

    public AnagraficaVettore salva() {
        if (scelto == null) throw new it.eone.carico.core.modello.TransizioneNonAmmessa("Scegliere un vettore nell'elenco");
        AnagraficaVettore v = servizio.aggiorna(societa, scelto.fornitore(), nota, attivo, ora(oraCarico), ore(oreFinestra));
        carica();
        modifica(v);
        return v;
    }

    /** Rilegge il nome da SAP (se e' cambiato li'). */
    public AnagraficaVettore aggiornaNome() {
        if (scelto == null) throw new it.eone.carico.core.modello.TransizioneNonAmmessa("Scegliere un vettore nell'elenco");
        AnagraficaVettore v = servizio.abilita(societa, scelto.fornitore());
        v = servizio.aggiorna(societa, v.fornitore(), nota, attivo, ora(oraCarico), ore(oreFinestra));
        carica();
        modifica(v);
        return v;
    }

    public boolean elimina() {
        boolean fatto = scelto != null && servizio.elimina(societa, scelto.fornitore());
        scelto = null;
        nota = "";
        attivo = true;
        oraCarico = "";
        oreFinestra = "";
        carica();
        return fatto;
    }

    public AnagraficaVettore scelto() { return scelto; }
    public String getRicerca() { return ricerca; }
    public void setRicerca(String v) { ricerca = v == null ? "" : v; }
    public String getNota() { return nota; }
    public void setNota(String v) { nota = v == null ? "" : v; }
    public boolean isAttivo() { return attivo; }
    public void setAttivo(boolean v) { attivo = v; }
    public String getOraCarico() { return oraCarico; }
    public void setOraCarico(String v) { oraCarico = v == null ? "" : v; }
    public String getOreFinestra() { return oreFinestra; }
    public void setOreFinestra(String v) { oreFinestra = v == null ? "" : v; }
}
