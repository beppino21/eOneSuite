package it.eone.carico.core.stampe;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.DatiClientePosizione;
import it.eone.carico.core.porte.ConnettoreSap.IndirizzoSpedizione;
import it.eone.carico.core.servizi.VettoriService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Dati delle stampe del carico (12/12): il buono di preparazione merci e le etichette dei pallet. Qui solo i dati,
 * gia' ordinati e raggruppati come vanno stampati; l'impaginazione (PDF) sta nella webapp.
 *
 * <p>Il buono e' uno per Viaggio: in groupage ogni tappa (BPM, un destinatario) e' una "rottura" dentro lo stesso
 * documento, nell'ordine della sequenza delle tappe. Le etichette sono una per pallet (si stampano due copie uguali
 * per foglio); il codice a barre porta l'id del BPM, come l'etichetta di R/3 (Code 128 con l'Id buono).</p>
 */
public class DocumentiCarico {

    // ------------------------------------------------------------------ buono di preparazione

    /** Il buono di preparazione di un Viaggio. */
    public record Buono(long idViaggio, LocalDate dataCarico, String vettore, String vettore2, String mezzo,
                        String targa, String targaRimorchio, String container, String sigilli, BigDecimal pesoVgmKg,
                        List<Tappa> tappe, LocalDate stampatoIl) {
        public Buono {
            tappe = List.copyOf(tappe);
        }

        public int pallet() {
            return tappe.stream().mapToInt(Tappa::pallet).sum();
        }

        public BigDecimal quantita() {
            return tappe.stream().map(Tappa::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /** Una tappa del buono: un BPM, un destinatario, le sue righe. */
    public record Tappa(int numero, long idBpm, String destinatario, String nomeDestinatario, String indirizzo,
                        String committente, String nomeCommittente, List<RigaBuono> righe) {
        public Tappa {
            righe = List.copyOf(righe);
        }

        public int pallet() {
            return righe.stream().mapToInt(RigaBuono::pallet).sum();
        }

        public BigDecimal quantita() {
            return righe.stream().map(RigaBuono::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /** Una riga del buono: una schedulazione con le sue partite e il suo imballo. */
    public record RigaBuono(RiferimentoSchedulazione schedulazione, String materiale, String descrizione,
                            List<PartitaBpm> partite, EsitoImballo imballo, int colli, int pallet,
                            BigDecimal quantita, String unitaMisura) {
        public RigaBuono {
            partite = List.copyOf(partite);
        }
    }

    // ------------------------------------------------------------------ etichette

    /** Un'etichetta pallet (se ne stampano due uguali per foglio, su facce diverse del pallet). */
    public record Etichetta(long idBpm, String materiale, String descrizione, String codiceMaterialeCliente,
                            String partita, String codiceFornitore, String ordineCliente, String cliente,
                            String nomeDestinatario, String indirizzoDestinatario, int pallet, int palletDellaRiga) {

        /** Il contenuto del codice a barre: l'id del BPM, come in R/3. */
        public String codiceABarre() {
            return String.valueOf(idBpm);
        }
    }

    private final ConnettoreSap sap;
    private final Function<String, VettoriService> vettori;

    /**
     * @param vettori i vettori abilitati per societa' (per scrivere il nome accanto al codice); null = solo codici
     */
    public DocumentiCarico(ConnettoreSap sap, Function<String, VettoriService> vettori) {
        this.sap = Objects.requireNonNull(sap);
        this.vettori = vettori;
    }

    /** Il buono di preparazione del Viaggio, con le tappe nell'ordine della sequenza. */
    public Buono buono(Viaggio v) {
        long id = v.id().orElseThrow(() -> new TransizioneNonAmmessa("Viaggio non ancora salvato"));
        if (v.bpm().isEmpty()) {
            throw new TransizioneNonAmmessa("Viaggio " + id + " senza BPM: niente da stampare");
        }
        richiediCoperto(v.bpm(), "il buono di preparazione");
        Map<String, IndirizzoSpedizione> indirizzi = indirizzi(v);
        List<Tappa> tappe = new ArrayList<>();
        int n = 0;
        for (Bpm b : v.bpm()) {
            n++;
            List<RigaBuono> righe = new ArrayList<>();
            for (RigaBpm r : b.righe()) {
                StimaCarico s = r.stima().orElse(null);
                righe.add(new RigaBuono(r.schedulazione(), r.materiale(), r.descrizione(), r.partite(),
                        r.imballo().orElse(null), s == null ? 0 : s.imballi(), s == null ? 0 : s.pallet(),
                        r.quantita(), r.unitaMisura()));
            }
            IndirizzoSpedizione dest = indirizzi.get(b.destinatario());
            IndirizzoSpedizione comm = indirizzi.get(b.committente());
            tappe.add(new Tappa(n, b.id().orElse(0L), b.destinatario(), nome(dest), dest == null ? "" : dest.testo(),
                    b.committente(), nome(comm), righe));
        }
        var d = v.datiCamion();
        return new Buono(id, v.dataCarico().orElse(null), vettore(v.societa(), v.vettore().orElse(null)),
                vettore(v.societa(), v.vettore2().orElse(null)), v.mezzo().map(m -> m.codice()).orElse(""),
                vuoto(d.targa()), vuoto(d.targaRimorchio()), vuoto(d.container()), String.join(", ", d.sigilli()),
                d.pesoVgmKg(), tappe, LocalDate.now());
    }

    /**
     * Le etichette dei pallet: tutte quelle del Viaggio, o di un solo BPM, o di una sola riga.
     *
     * @param idBpm null = tutti i BPM
     * @param riga  null = tutte le righe (con idBpm)
     */
    /**
     * Buono ed etichette solo con la merce in stock (15/12, decisione dei funzionali): tutti i BPM interessati almeno
     * "completi" (quantita' e partite in stock E). Prima il buono non serve al magazzino e l'etichetta non ha la partita.
     */
    public static boolean coperto(java.util.Collection<Bpm> bpm) {
        return !bpm.isEmpty() && bpm.stream().allMatch(b -> b.statoPreparazione().codice() >= 1);
    }

    private static void richiediCoperto(java.util.Collection<Bpm> bpm, String cosa) {
        if (!coperto(bpm)) {
            String scoperti = bpm.stream().filter(b -> b.statoPreparazione().codice() < 1)
                    .map(b -> "BPM " + b.id().map(String::valueOf).orElse("?")).collect(java.util.stream.Collectors.joining(", "));
            throw new TransizioneNonAmmessa("Si stampa " + cosa + " quando la merce e' in stock: "
                    + (scoperti.isEmpty() ? "niente da stampare" : scoperti + " non ancora coperti"));
        }
    }

    public List<Etichetta> etichette(Viaggio v, Long idBpm, Integer riga) {
        richiediCoperto(v.bpm().stream().filter(b -> idBpm == null || b.id().orElse(0L) == idBpm).toList(),
                "le etichette");
        Map<String, IndirizzoSpedizione> indirizzi = indirizzi(v);
        List<RiferimentoSchedulazione> posizioni = new ArrayList<>();
        v.bpm().forEach(b -> b.righe().forEach(r -> posizioni.add(r.schedulazione())));
        Map<String, DatiClientePosizione> clienti = posizioni.isEmpty() ? Map.of() : sap.datiClienteDellePosizioni(posizioni);
        List<Etichetta> out = new ArrayList<>();
        for (Bpm b : v.bpm()) {
            long id = b.id().orElse(0L);
            if (idBpm != null && id != idBpm) {
                continue;
            }
            IndirizzoSpedizione dest = indirizzi.get(b.destinatario());
            String cliente = Optional.ofNullable(nome(indirizzi.get(b.committente()))).filter(s -> !s.isBlank())
                    .orElse(b.committente());
            for (RigaBpm r : b.righe()) {
                if (riga != null && r.riga() != riga) {
                    continue;
                }
                RiferimentoSchedulazione s = r.schedulazione();
                DatiClientePosizione dc = clienti.getOrDefault(s.ordine() + "/" + s.posizione(),
                        new DatiClientePosizione("", ""));
                int pallet = Math.max(1, r.stima().map(StimaCarico::pallet).orElse(1));
                int progressivo = 0;
                for (Map.Entry<String, Integer> p : Pallet.perPartita(r.partite(), pallet).entrySet()) {
                    for (int i = 0; i < p.getValue(); i++) {
                        progressivo++;
                        out.add(new Etichetta(id, r.materiale(), vuoto(r.descrizione()), vuoto(dc.codiceMaterialeCliente()),
                                p.getKey(), vuoto(dc.nostroCodicePressoCliente()), vuoto(dc.ordineCliente()), cliente,
                                Optional.ofNullable(nome(dest)).filter(x -> !x.isBlank()).orElse(b.destinatario()),
                                dest == null ? "" : dest.testo(), progressivo, pallet));
                    }
                }
            }
        }
        if (out.isEmpty()) {
            throw new TransizioneNonAmmessa("Nessuna etichetta da stampare");
        }
        return out;
    }

    private Map<String, IndirizzoSpedizione> indirizzi(Viaggio v) {
        Set<String> codici = new HashSet<>();
        v.bpm().forEach(b -> {
            codici.add(b.destinatario());
            codici.add(b.committente());
        });
        codici.remove(null);
        try {
            return sap.indirizzi(codici);
        } catch (RuntimeException e) {
            return Map.of();   // si stampa con i soli codici
        }
    }

    private String vettore(String societa, String codice) {
        if (codice == null || codice.isBlank()) return "";
        if (vettori == null) return codice;
        try {
            return vettori.apply(societa).trova(societa, codice).map(x -> x.descrizione()).orElse(codice);
        } catch (RuntimeException e) {
            return codice;
        }
    }

    private static String nome(IndirizzoSpedizione i) {
        return i == null || i.nome() == null ? null : i.nome().trim();
    }

    private static String vuoto(String s) {
        return s == null ? "" : s.trim();
    }
}
