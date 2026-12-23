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

    // ------------------------------------------------------------------ richiesta di trasporto (15/12)

    /**
     * La richiesta di trasporto al vettore: cosa caricare, dove e quando, senza prezzi. La spedisce l'ufficio
     * spedizioni (mail, fax...): qui solo i dati.
     *
     * @param mezzo         descrizione del mezzo richiesto (dall'anagrafica mezzi; il codice se manca)
     * @param pesoSoloNetto true se per qualche riga manca il lordo stimato: i kg sono (in parte) netti
     */
    public record RichiestaTrasporto(long idViaggio, int revisione, java.time.LocalDateTime emessaIl,
                                     String vettore, String nomeVettore, String indirizzoVettore,
                                     LocalDate dataCarico, String finestraCarico, String mezzo,
                                     List<TappaTrasporto> tappe, String note, boolean pesoSoloNetto) {
        public RichiestaTrasporto {
            tappe = List.copyOf(tappe);
        }

        public int pallet() {
            return tappe.stream().mapToInt(TappaTrasporto::pallet).sum();
        }

        public BigDecimal kg() {
            return tappe.stream().map(TappaTrasporto::kg).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    /** Una tappa: destinatario, consegna richiesta (dal/al se le righe hanno date diverse), pallet e kg stimati. */
    public record TappaTrasporto(int numero, String destinatario, String nome, String indirizzo,
                                 LocalDate consegnaDal, LocalDate consegnaAl, int pallet, BigDecimal kg) {
    }

    /** Quanto basta della richiesta per riconoscerne la revisione: dati, non quando e' stata emessa. */
    private record Contenuto(String vettore, LocalDate dataCarico, String finestra, String mezzo, String note,
                             List<String> tappe) {
    }

    /**
     * Impronta dei dati del Viaggio che finiscono nella richiesta, letti solo dal Viaggio (senza SAP): se cambia
     * dopo l'emissione, la richiesta va rimandata con una revisione nuova. Le date di consegna (da SAP) non entrano.
     */
    public static String impronta(Viaggio v, String finestra) {
        List<String> tappe = new ArrayList<>();
        for (Bpm b : v.bpm()) {
            StringBuilder t = new StringBuilder(vuoto(b.destinatario()));
            for (RigaBpm r : b.righe()) {
                StimaCarico s = r.stima().orElse(null);
                t.append('|').append(r.schedulazione()).append(':').append(r.quantita().stripTrailingZeros().toPlainString())
                        .append(':').append(s == null ? 0 : s.pallet())
                        .append(':').append(s == null ? "" : s.pesoLordoKg().map(x -> x.stripTrailingZeros().toPlainString()).orElse(""));
            }
            tappe.add(t.toString());
        }
        Contenuto c = new Contenuto(v.vettore().orElse(""), v.dataCarico().orElse(null),
                vuoto(finestra), v.mezzo().map(m -> m.codice()).orElse(""),
                v.noteTrasporto().orElse(""), tappe);
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(c.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(h, 0, 16);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * I dati della richiesta di trasporto, con la revisione indicata. Non serve la merce in stock: la richiesta parte
     * presto, per prenotare il camion.
     */
    public RichiestaTrasporto richiestaTrasporto(Viaggio v, int revisione, java.time.LocalDateTime emessaIl,
                                                 String finestra) {
        long id = v.id().orElseThrow(() -> new TransizioneNonAmmessa("Viaggio non ancora salvato"));
        if (v.bpm().isEmpty()) {
            throw new TransizioneNonAmmessa("Viaggio " + id + " senza tappe: niente da chiedere al vettore");
        }
        String codiceVettore = v.vettore().filter(x -> !x.isBlank())
                .orElseThrow(() -> new TransizioneNonAmmessa("Indicare il vettore del Viaggio: la richiesta e' per lui"));
        Set<String> codici = new HashSet<>();
        v.bpm().forEach(b -> codici.add(b.destinatario()));
        codici.add(codiceVettore);
        codici.remove(null);
        Map<String, IndirizzoSpedizione> indirizzi;
        try {
            indirizzi = sap.indirizzi(codici);
        } catch (RuntimeException e) {
            indirizzi = Map.of();
        }
        List<RiferimentoSchedulazione> schedulazioni = new ArrayList<>();
        v.bpm().forEach(b -> b.righe().forEach(r -> schedulazioni.add(r.schedulazione())));
        Map<RiferimentoSchedulazione, LocalDate> date;
        try {
            date = schedulazioni.isEmpty() ? Map.of() : sap.dateConsegna(schedulazioni);
        } catch (RuntimeException e) {
            date = Map.of();   // si stampa "da confermare"
        }
        boolean soloNetto = false;
        List<TappaTrasporto> tappe = new ArrayList<>();
        int n = 0;
        for (Bpm b : v.bpm()) {
            n++;
            int pallet = 0;
            BigDecimal kg = BigDecimal.ZERO;
            LocalDate dal = null, al = null;
            for (RigaBpm r : b.righe()) {
                StimaCarico s = r.stima().orElse(null);
                if (s != null) {
                    pallet += s.pallet();
                    if (s.pesoLordoKg().isPresent()) {
                        kg = kg.add(s.pesoLordoKg().get());
                    } else {
                        kg = kg.add(s.pesoNettoKg());
                        soloNetto = true;
                    }
                } else {
                    kg = kg.add(r.quantita());
                    soloNetto = true;
                }
                LocalDate d = date.get(r.schedulazione());
                if (d != null) {
                    dal = dal == null || d.isBefore(dal) ? d : dal;
                    al = al == null || d.isAfter(al) ? d : al;
                }
            }
            IndirizzoSpedizione dest = indirizzi.get(b.destinatario());
            tappe.add(new TappaTrasporto(n, b.destinatario(), Optional.ofNullable(nome(dest)).filter(x -> !x.isBlank())
                    .orElse(b.destinatario()), dest == null ? "" : dest.testo(), dal, al, pallet, kg));
        }
        IndirizzoSpedizione iv = indirizzi.get(codiceVettore);
        String nomeVettore = Optional.ofNullable(nome(iv)).filter(x -> !x.isBlank())
                .orElse(vettore(v.societa(), codiceVettore));
        String mezzo = v.mezzo().map(m -> mezzi == null ? m.codice()
                : mezzi.apply(v.societa(), m.codice()).filter(x -> !x.isBlank()).orElse(m.codice())).orElse("");
        return new RichiestaTrasporto(id, revisione, emessaIl, codiceVettore, nomeVettore, iv == null ? "" : iv.testo(),
                v.dataCarico().orElse(null), vuoto(finestra), mezzo, tappe,
                v.noteTrasporto().orElse(""), soloNetto);
    }

    private final ConnettoreSap sap;
    private final Function<String, VettoriService> vettori;
    private java.util.function.BiFunction<String, String, Optional<String>> mezzi;

    /** Descrizione del mezzo per codice (societa', codice), per la richiesta di trasporto. */
    public DocumentiCarico conMezzi(java.util.function.BiFunction<String, String, Optional<String>> descrizioneMezzo) {
        this.mezzi = descrizioneMezzo;
        return this;
    }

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
        return datiViaggio(v);
    }

    // ------------------------------------------------------------------ programma spedizione (17/12)

    /** Il programma dei Viaggi da spedire in un periodo: un riepilogo dettagliato che l'ufficio distribuisce. */
    public record ProgrammaSpedizione(LocalDate dal, LocalDate al, java.time.LocalDateTime stampatoIl,
                                      List<ViaggioInProgramma> viaggi) {
        public ProgrammaSpedizione {
            viaggi = List.copyOf(viaggi);
        }
    }

    /**
     * Un Viaggio del programma: i dati del buono (tappe, righe, partite, imballi; senza obbligo di copertura) piu'
     * stato, finestra di carico, mezzo e saturazione.
     */
    public record ViaggioInProgramma(Buono dati, String stato, String finestra, String mezzo, BigDecimal portataKg,
                                     int postiPallet, BigDecimal lordoStimatoKg, String note) {
    }

    /**
     * Il programma: i Viaggi gia' scelti e ordinati dal chiamante. La copertura e' quella dell'ultima lettura dello
     * stock E registrata sul Viaggio (non si rilegge SAP per ogni riga).
     */
    public ProgrammaSpedizione programma(List<Viaggio> viaggi, LocalDate dal, LocalDate al,
                                         java.util.function.Function<Viaggio, String> stato,
                                         java.util.function.Function<Viaggio, String> finestra) {
        List<ViaggioInProgramma> out = new ArrayList<>();
        for (Viaggio v : viaggi) {
            if (v.id().isEmpty() || v.bpm().isEmpty()) {
                continue;
            }
            String mezzo = v.mezzo().map(m -> mezzi == null ? m.codice()
                    : m.codice() + " – " + mezzi.apply(v.societa(), m.codice()).filter(x -> !x.isBlank()).orElse("")).orElse("");
            if (mezzo.endsWith(" – ")) mezzo = mezzo.substring(0, mezzo.length() - 3);
            BigDecimal lordo = v.bpm().stream().map(b -> b.stimaTotale().pesoLordoKg().orElse(BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            out.add(new ViaggioInProgramma(datiViaggio(v), stato.apply(v), finestra.apply(v), mezzo,
                    v.mezzo().map(m -> m.portataKg()).orElse(null), v.mezzo().map(m -> m.postiPallet()).orElse(0),
                    lordo, v.noteTrasporto().orElse("")));
        }
        return new ProgrammaSpedizione(dal, al, java.time.LocalDateTime.now().withNano(0), out);
    }

    // ------------------------------------------------------------------ programma compatto (23/12)

    /**
     * Programma spedizione "compatto" (23/12): lo stesso periodo e gli stessi Viaggi del programma, in una tabella
     * sola come il foglio Excel che Lamplast usava, fino alla colonna Famiglia. Una riga per posizione d'ordine; con
     * piu' partite, le partite sotto la posizione.
     */
    public record ProgrammaCompatto(LocalDate dal, LocalDate al, java.time.LocalDateTime stampatoIl,
                                    List<ViaggioCompatto> viaggi) {
        public ProgrammaCompatto {
            viaggi = List.copyOf(viaggi);
        }
    }

    /** Un Viaggio del programma compatto: data e ora di carico, nome del vettore, righe in ordine di tappa. */
    public record ViaggioCompatto(long idViaggio, LocalDate dataCarico, java.time.LocalTime oraCarico, String vettore,
                                  List<RigaCompatta> righe) {
        public ViaggioCompatto {
            righe = List.copyOf(righe);
        }
    }

    /**
     * Una posizione nel programma compatto. Localita', provincia (Region di SAP: per l'Italia la provincia, per
     * l'estero quella che c'e', spesso vuota) e paese sono del destinatario merci; committente con codice e nome.
     */
    public record RigaCompatta(String ordine, String posizione, String committente, String nomeCommittente,
                               String localita, String provincia, String paese, String ordineCliente,
                               String ufficioVendite, String materiale, String descrizione, BigDecimal quantita,
                               String unitaMisura, List<PartitaCompatta> partite, EsitoImballo imballo, int pallet,
                               String famiglia) {
        public RigaCompatta {
            partite = List.copyOf(partite);
        }
    }

    /** Partita della posizione: la linea e' il terzo carattere del lotto. */
    public record PartitaCompatta(String partita, String linea, BigDecimal quantita) {
    }

    /** Terzo carattere della partita (la linea di produzione Lamplast), vuoto se piu' corta. */
    public static String linea(String partita) {
        return partita == null || partita.trim().length() < 3 ? "" : partita.trim().substring(2, 3);
    }

    /** Primo carattere del gruppo merci (la famiglia), vuoto se manca. */
    public static String famiglia(String gruppoMerci) {
        return gruppoMerci == null || gruppoMerci.isBlank() ? "" : gruppoMerci.trim().substring(0, 1);
    }

    /** I Viaggi gia' scelti e ordinati dal chiamante; una lettura in SAP per indirizzi e una per i dati degli ordini. */
    public ProgrammaCompatto programmaCompatto(List<Viaggio> viaggi, LocalDate dal, LocalDate al,
                                               Function<Viaggio, java.time.LocalTime> ora) {
        Set<String> codici = new HashSet<>();
        List<RiferimentoSchedulazione> posizioni = new ArrayList<>();
        for (Viaggio v : viaggi) {
            for (Bpm b : v.bpm()) {
                codici.add(b.destinatario());
                codici.add(b.committente());
                b.righe().forEach(r -> posizioni.add(r.schedulazione()));
            }
        }
        codici.remove(null);
        Map<String, IndirizzoSpedizione> indirizzi;
        try {
            indirizzi = codici.isEmpty() ? Map.of() : sap.indirizzi(codici);
        } catch (RuntimeException e) {
            indirizzi = Map.of();   // si stampa con i soli codici
        }
        Map<String, DatiClientePosizione> clienti;
        try {
            clienti = posizioni.isEmpty() ? Map.of() : sap.datiClienteDellePosizioni(posizioni);
        } catch (RuntimeException e) {
            clienti = Map.of();     // senza ordine cliente, ufficio e famiglia
        }
        List<ViaggioCompatto> out = new ArrayList<>();
        for (Viaggio v : viaggi) {
            if (v.id().isEmpty() || v.bpm().isEmpty()) {
                continue;
            }
            List<RigaCompatta> righe = new ArrayList<>();
            for (Bpm b : v.bpm()) {
                IndirizzoSpedizione dest = indirizzi.get(b.destinatario());
                IndirizzoSpedizione comm = indirizzi.get(b.committente());
                for (RigaBpm r : b.righe()) {
                    RiferimentoSchedulazione s = r.schedulazione();
                    DatiClientePosizione dc = clienti.getOrDefault(s.ordine() + "/" + s.posizione(),
                            new DatiClientePosizione("", ""));
                    List<PartitaCompatta> partite = r.partite().stream()
                            .map(p -> new PartitaCompatta(p.partita(), linea(p.partita()), p.quantita())).toList();
                    righe.add(new RigaCompatta(s.ordine(), s.posizione(), vuoto(b.committente()), vuoto(nome(comm)),
                            dest == null ? "" : vuoto(dest.citta()), dest == null ? "" : vuoto(dest.provincia()),
                            dest == null ? "" : vuoto(dest.paese()), vuoto(dc.ordineCliente()), vuoto(dc.ufficioVendite()),
                            r.materiale(), vuoto(r.descrizione()), r.quantita(), r.unitaMisura(), partite,
                            r.imballo().orElse(null), r.stima().map(StimaCarico::pallet).orElse(0),
                            famiglia(dc.gruppoMerci())));
                }
            }
            out.add(new ViaggioCompatto(v.id().orElseThrow(), v.dataCarico().orElse(null), ora.apply(v),
                    vettore(v.societa(), v.vettore().orElse(null)), righe));
        }
        return new ProgrammaCompatto(dal, al, java.time.LocalDateTime.now().withNano(0), out);
    }

    /** Testata, tappe e righe del Viaggio come nel buono, senza controlli di copertura. */
    private Buono datiViaggio(Viaggio v) {
        long id = v.id().orElseThrow();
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
