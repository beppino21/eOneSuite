package it.eone.carico.ui;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.regole.CalcoloSaturazione;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.GestioneViaggiService.FiltroViaggi;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Logica della lista dei Viaggi, senza CaptainCasa: filtri e una riga di sintesi per Viaggio.
 */
public class ViaggiModello implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Sintesi di un Viaggio per la lista. */
    public record Sintesi(long id, LocalDate dataCarico, StatoCarico stato, int bpm, String destinatari, int righe,
                          long righeCoperte, BigDecimal kg, int pallet, Optional<BigDecimal> lordoStimatoKg,
                          Optional<BigDecimal> saturazionePerc, boolean oltreCapacita, String vettore, String targa,
                          List<String> avvisi, String consegne, boolean uscitaMerciDaRegistrare,
                          String ordineTrasporto, boolean ordineTrasportoDaCreare,
                          GestioneViaggiService.Avanzamento avanzamento) implements Serializable {
    }

    private transient GestioneViaggiService servizio;
    private final String societa;
    private LocalDate dataDa;
    private LocalDate dataA;
    private boolean ancheSpediti;
    private boolean soloUscitaMerci;
    private boolean soloOrdineTrasporto;
    private String destinatario;
    private String vettore;
    private List<Sintesi> righe = List.of();

    public ViaggiModello(GestioneViaggiService servizio, String societa) {
        this.servizio = servizio;
        this.societa = societa;
    }

    private GestioneViaggiService servizio() {
        if (servizio == null) {
            servizio = CaricoUi.get().viaggi();
        }
        return servizio;
    }

    public void carica() {
        Set<StatoCarico> stati = ancheSpediti ? EnumSet.allOf(StatoCarico.class) : null;
        List<Sintesi> out = new ArrayList<>();
        if (soloOrdineTrasporto) {
            // lista di controllo dell'ufficio (15/12): nessun FO dimenticato, a qualunque data e stato
            servizio().conOrdineTrasportoDaCreare(societa).forEach(v -> out.add(sintesi(v)));
            righe = List.copyOf(out);
            return;
        }
        if (soloUscitaMerci) {
            // lista di lavoro del backoffice: senza filtri di data, finche' l'uscita merci non e' registrata
            servizio().conUscitaMerciDaRegistrare(societa).forEach(v -> out.add(sintesi(v)));
            righe = List.copyOf(out);
            return;
        }
        for (Viaggio v : servizio().elenco(new FiltroViaggi(societa, dataDa, dataA, stati, pulito(vettore),
                pulito(destinatario)))) {
            out.add(sintesi(v));
        }
        righe = List.copyOf(out);
    }

    static Sintesi sintesi(Viaggio v) {
        StimaCarico stima = v.stimaTotale();
        BigDecimal kg = v.bpm().stream().flatMap(b -> b.righe().stream()).map(r -> r.quantita())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Optional<BigDecimal> perc = Optional.empty();
        boolean oltre = false;
        if (v.mezzo().isPresent()) {
            CalcoloSaturazione.Saturazione s = new CalcoloSaturazione().calcola(v);
            perc = s.percentualePeso();
            oltre = s.superaPortata() || s.superaPosti();
        }
        TreeSet<String> dest = new TreeSet<>();
        v.bpm().forEach(b -> dest.add(b.destinatario()));
        int righe = GestioneViaggiService.righe(v);
        long coperte = GestioneViaggiService.righeCoperte(v);
        List<String> avvisi = new ArrayList<>();
        if (v.bpm().isEmpty()) {
            avvisi.add("senza BPM");
        }
        if (coperte < righe) {
            avvisi.add((righe - coperte) + " righe non coperte");
        }
        long errori = v.bpm().stream().filter(Bpm::inErrore).count();
        if (errori > 0) {
            avvisi.add("imballi mancanti");
        }
        if (v.mezzo().isEmpty() && !v.bpm().isEmpty()) {
            avvisi.add("mezzo non indicato");
        }
        if (oltre) {
            avvisi.add("oltre la capacita' del mezzo");
        }
        boolean umDaRegistrare = GestioneViaggiService.uscitaMerciDaRegistrare(v);
        if (umDaRegistrare) {
            avvisi.add("uscita merci da registrare");
        }
        boolean foDaCreare = v.ordineTrasportoDaCreare();
        if (foDaCreare) {
            avvisi.add("ordine di trasporto da creare");
        }
        String fo = v.ordineTrasporto().map(it.eone.carico.core.modello.OrdineTrasporto::descrizione)
                .orElse(foDaCreare ? "da creare" : "");
        return new Sintesi(v.id().orElse(0L), v.dataCarico().orElse(null), v.stato(), v.bpm().size(),
                String.join(", ", dest), righe, coperte, kg, stima.pallet(), stima.pesoLordoKg(), perc, oltre,
                v.vettore().orElse(""), v.datiCamion().targa() == null ? "" : v.datiCamion().targa(), avvisi,
                GestioneViaggiService.consegne(v), umDaRegistrare, fo, foDaCreare, GestioneViaggiService.avanzamento(v));
    }

    private static String pulito(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public List<Sintesi> righe() { return righe; }

    public LocalDate getDataDa() { return dataDa; }
    public void setDataDa(LocalDate v) { dataDa = v; }
    public LocalDate getDataA() { return dataA; }
    public void setDataA(LocalDate v) { dataA = v; }
    public boolean isSoloUscitaMerci() { return soloUscitaMerci; }
    public void setSoloUscitaMerci(boolean v) { soloUscitaMerci = v; }
    public boolean isSoloOrdineTrasporto() { return soloOrdineTrasporto; }
    public void setSoloOrdineTrasporto(boolean v) { soloOrdineTrasporto = v; }
    public boolean isAncheSpediti() { return ancheSpediti; }
    public void setAncheSpediti(boolean v) { ancheSpediti = v; }
    public String getDestinatario() { return destinatario; }
    public void setDestinatario(String v) { destinatario = v; }
    public String getVettore() { return vettore; }
    public void setVettore(String v) { vettore = v; }
}
