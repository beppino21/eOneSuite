package it.eone.carico.ui;

import it.eone.carico.core.servizi.CruscottoService;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.servizi.Aggregazioni;
import it.eone.carico.core.servizi.Aggregazioni.Gruppo;
import it.eone.carico.core.servizi.RigaCruscotto;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Stato e comportamento del cruscotto di approntamento, senza CaptainCasa: filtri, raggruppamento,
 * selezione, totali e composizione del Viaggio. La pagina ({@link CruscottoUI}) mostra solo quello che c'e' qui,
 * cosi' la logica dello schermo si prova con i test, senza server.
 */
public class CruscottoModello implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Bottoni "Raggruppa" della griglia. */
    public enum Raggruppamento {
        NESSUNO("Nessuno"), DESTINATARIO("Destinatario"), DESTINATARIO_DATA("Destinatario e data"), ZONA("Zona"),
        ZONA_DATA("Zona e data");

        private final String testo;

        Raggruppamento(String testo) {
            this.testo = testo;
        }

        public String testo() {
            return testo;
        }
    }

    /** Una riga della griglia: l'intestazione di un gruppo oppure una schedulazione. */
    public record Voce(Gruppo gruppo, RigaCruscotto riga) {
        public boolean isGruppo() {
            return gruppo != null;
        }
    }

    /** Totali della selezione, per la barra sopra la griglia e il popup di composizione. */
    public record Riepilogo(int righe, BigDecimal kg, int pallet, Optional<BigDecimal> lordoStimatoKg, long nonCoperte) {
    }

    /** Un BPM che nascera' dalla composizione: uno per committente e destinatario. */
    public record BpmPrevisto(String committente, String destinatario, int righe, BigDecimal kg) {
    }

    /** Non serializzata con la sessione: dopo un ripristino si riprende da {@link CaricoUi}. */
    private transient FonteCruscotto fonte;
    private final String societa;

    private String stabilimento;
    private String puntoSpedizione;
    private LocalDate dataDa;
    private LocalDate dataA;
    private int arretrate;
    private LocalDate piuVecchia;
    private String committente;
    private String destinatario;
    private String zona;

    private Raggruppamento raggruppamento = Raggruppamento.NESSUNO;
    private List<RigaCruscotto> righe = List.of();
    private final Set<RiferimentoSchedulazione> selezione = new LinkedHashSet<>();

    public CruscottoModello(FonteCruscotto fonte, String societa, String stabilimentoPredefinito) {
        this.fonte = Objects.requireNonNull(fonte);
        this.societa = Objects.requireNonNull(societa);
        this.stabilimento = stabilimentoPredefinito;
    }

    // ------------------------------------------------------------------ dati

    /**
     * Date proposte all'apertura: da oggi meno {@code giorniPrima} a oggi piu' {@code giorniDopo}.
     * Null = nessun limite da quel lato. L'utente le cambia nei campi del filtro.
     */
    public void applicaFinestra(Integer giorniPrima, Integer giorniDopo, LocalDate oggi) {
        dataDa = giorniPrima == null ? null : oggi.minusDays(giorniPrima);
        dataA = giorniDopo == null ? null : oggi.plusDays(giorniDopo);
    }

    /** Rilegge da SAP con i filtri correnti; la selezione resta solo sulle righe ancora presenti. */
    public void carica() {
        carica(it.eone.carico.core.servizi.Avanzamento.NESSUNO);
    }

    /** Come {@link #carica()}, con l'avanzamento per la barra della pagina. */
    public void carica(it.eone.carico.core.servizi.Avanzamento avanzamento) {
        CruscottoService.Estrazione e = fonte().estrai(filtro(), avanzamento);
        arretrate = e.arretrate();
        piuVecchia = e.piuVecchia();
        righe = List.copyOf(e.righe());
        Set<RiferimentoSchedulazione> presenti = new LinkedHashSet<>();
        righe.stream().filter(r -> !r.isInCoda()).forEach(r -> presenti.add(r.schedulazione().riferimento()));
        selezione.retainAll(presenti);
    }

    public FiltroSchedulazioni filtro() {
        return new FiltroSchedulazioni(societa, vuotoNull(stabilimento), vuotoNull(puntoSpedizione), dataDa, dataA,
                vuotoNull(committente), vuotoNull(destinatario), null, vuotoNull(zona));
    }

    public List<RigaCruscotto> righe() {
        return righe;
    }

    /**
     * Nuovo imballo di una riga dopo un'eccezione, senza rileggere da SAP: la riga resta dov'e' con pesi e pallet
     * ricalcolati.
     */
    public void aggiornaImballo(RiferimentoSchedulazione rif, it.eone.carico.core.modello.EsitoImballo esito,
                                java.util.Optional<it.eone.carico.core.modello.StimaCarico> stima) {
        List<RigaCruscotto> nuove = new ArrayList<>(righe.size());
        for (RigaCruscotto r : righe) {
            nuove.add(r.schedulazione().riferimento().equals(rif)
                    ? new RigaCruscotto(r.schedulazione(), r.copertura(), r.stockLibero(), stima, esito, r.inCoda())
                    : r);
        }
        righe = List.copyOf(nuove);
    }

    /** Righe gia' in un Viaggio solo creato, mostrate "in coda". */
    public long righeInCoda() {
        return righe.stream().filter(RigaCruscotto::isInCoda).count();
    }

    /** Le voci della griglia nell'ordine di visualizzazione, con le intestazioni di gruppo se c'e' un raggruppamento. */
    public List<Voce> voci() {
        List<Voce> out = new ArrayList<>();
        if (raggruppamento == Raggruppamento.NESSUNO) {
            righe.forEach(r -> out.add(new Voce(null, r)));
            return out;
        }
        for (Gruppo g : gruppi()) {
            out.add(new Voce(g, null));
            g.righe().forEach(r -> out.add(new Voce(null, r)));
        }
        return out;
    }

    private List<Gruppo> gruppi() {
        return switch (raggruppamento) {
            case DESTINATARIO -> Aggregazioni.perDestinatario(righe);
            case DESTINATARIO_DATA -> Aggregazioni.perDestinatarioEData(righe);
            case ZONA -> Aggregazioni.perZona(righe);
            case ZONA_DATA -> Aggregazioni.perZonaEData(righe);
            case NESSUNO -> List.of();
        };
    }

    // ------------------------------------------------------------------ selezione

    public boolean isSelezionata(RigaCruscotto r) {
        return selezione.contains(r.schedulazione().riferimento());
    }

    /** Le righe in coda non si selezionano: sono gia' in un Viaggio. */
    public void seleziona(RigaCruscotto r, boolean si) {
        if (si && r.isInCoda()) {
            return;
        }
        if (si) {
            selezione.add(r.schedulazione().riferimento());
        } else {
            selezione.remove(r.schedulazione().riferimento());
        }
    }

    /** Il gruppo e' selezionato se lo sono tutte le sue righe da caricare (quelle in coda non contano). */
    public boolean isGruppoSelezionato(Gruppo g) {
        return !g.daCaricare().isEmpty() && g.daCaricare().stream().allMatch(this::isSelezionata);
    }

    /** Un gruppo fatto solo di righe in coda non si seleziona. */
    public boolean isGruppoSelezionabile(Gruppo g) {
        return !g.daCaricare().isEmpty();
    }

    /** Il bottone del gruppo: se il gruppo e' tutto selezionato lo deseleziona, altrimenti lo seleziona tutto. */
    public void cambiaSelezioneGruppo(Gruppo g) {
        boolean si = !isGruppoSelezionato(g);
        g.daCaricare().forEach(r -> seleziona(r, si));
    }

    public void deselezionaTutto() {
        selezione.clear();
    }

    public List<RigaCruscotto> selezionate() {
        return righe.stream().filter(this::isSelezionata).toList();
    }

    public Riepilogo riepilogo() {
        Gruppo g = new Gruppo("selezione", selezionate());
        return new Riepilogo(g.righe().size(), g.quantitaTotale(), g.pallet(), g.pesoLordoStimatoKg(), g.righeNonCoperte());
    }

    public List<BpmPrevisto> bpmPrevisti() {
        Map<String, List<RigaCruscotto>> perBpm = new LinkedHashMap<>();
        for (RigaCruscotto r : selezionate()) {
            SchedulazioneAperta s = r.schedulazione();
            perBpm.computeIfAbsent(s.committente() + "|" + s.destinatario(), k -> new ArrayList<>()).add(r);
        }
        List<BpmPrevisto> out = new ArrayList<>();
        perBpm.values().forEach(l -> out.add(new BpmPrevisto(l.get(0).schedulazione().committente(),
                l.get(0).schedulazione().destinatario(), l.size(),
                l.stream().map(RigaCruscotto::quantita).reduce(BigDecimal.ZERO, BigDecimal::add))));
        return out;
    }

    /**
     * Compone il Viaggio con le righe selezionate. Se il nucleo rifiuta (regole del cliente, righe gia' prese
     * da un altro operatore) l'eccezione passa alla pagina e non nasce niente; se riesce, la selezione si svuota
     * e il cruscotto si rilegge.
     */
    public Viaggio componi(LocalDate dataCarico) {
        if (selezione.isEmpty()) {
            throw new IllegalStateException("Nessuna riga selezionata");
        }
        Viaggio v = fonte().componiViaggio(societa, dataCarico, selezionate());
        selezione.clear();
        carica();
        return v;
    }

    private FonteCruscotto fonte() {
        if (fonte == null) {
            fonte = CaricoUi.get().fonte();
        }
        return fonte;
    }

    // ------------------------------------------------------------------ filtri e raggruppamento

    public Raggruppamento getRaggruppamento() { return raggruppamento; }
    public void setRaggruppamento(Raggruppamento r) { raggruppamento = r == null ? Raggruppamento.NESSUNO : r; }
    public String getStabilimento() { return stabilimento; }
    public void setStabilimento(String v) { stabilimento = v; }
    public String getPuntoSpedizione() { return puntoSpedizione; }
    public void setPuntoSpedizione(String v) { puntoSpedizione = v; }
    /** "12 schedulazioni in ritardo prima del 10/11/2026 (la piu' vecchia del 03/09/2026)", o vuoto. */
    public String avvisoArretrate() {
        if (arretrate == 0) return "";
        return arretrate + (arretrate == 1 ? " schedulazione in ritardo" : " schedulazioni in ritardo")
                + " prima del " + Formati.data(dataDa) + " (la piu' vecchia del " + Formati.data(piuVecchia)
                + "): allargare la data \"da\" per vederle";
    }

    public LocalDate getDataDa() { return dataDa; }
    public void setDataDa(LocalDate v) { dataDa = v; }
    public LocalDate getDataA() { return dataA; }
    public void setDataA(LocalDate v) { dataA = v; }
    public String getCommittente() { return committente; }
    public void setCommittente(String v) { committente = v; }
    public String getDestinatario() { return destinatario; }
    public void setDestinatario(String v) { destinatario = v; }
    public String getZona() { return zona; }
    public void setZona(String v) { zona = v; }

    private static String vuotoNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
