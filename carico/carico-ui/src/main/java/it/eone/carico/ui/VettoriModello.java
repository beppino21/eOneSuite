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

    /** Vero se l'elenco "trovati" e' la proposta di importazione dei Carrier (18/12), non una ricerca. */
    private boolean proposta;

    public void cerca() {
        trovati = servizio.cercaInSap(ricerca);
        proposta = false;
        rileggiCarrier();
    }

    /** Mostra i fornitori con ruolo Carrier in SAP non ancora vettori. */
    public void proponiCarrier() {
        trovati = servizio.carrierDaImportare(societa);
        proposta = true;
        rileggiCarrier();
    }

    public boolean isProposta() { return proposta; }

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
    }

    public AnagraficaVettore salva() {
        if (scelto == null) throw new it.eone.carico.core.modello.TransizioneNonAmmessa("Scegliere un vettore nell'elenco");
        AnagraficaVettore v = servizio.aggiorna(societa, scelto.fornitore(), nota, attivo);
        carica();
        modifica(v);
        return v;
    }

    /** Rilegge il nome da SAP (se e' cambiato li'). */
    public AnagraficaVettore aggiornaNome() {
        if (scelto == null) throw new it.eone.carico.core.modello.TransizioneNonAmmessa("Scegliere un vettore nell'elenco");
        AnagraficaVettore v = servizio.abilita(societa, scelto.fornitore());
        v = servizio.aggiorna(societa, v.fornitore(), nota, attivo);
        carica();
        modifica(v);
        return v;
    }

    public boolean elimina() {
        boolean fatto = scelto != null && servizio.elimina(societa, scelto.fornitore());
        scelto = null;
        nota = "";
        attivo = true;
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
}
