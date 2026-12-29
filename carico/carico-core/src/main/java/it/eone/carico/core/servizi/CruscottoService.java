package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.MacchinaStati;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.persistenza.ViaggioRepository.Impegno;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.porte.ConnettoreSap.StockPartita;
import it.eone.carico.core.porte.RegoleCompatibilita;
import it.eone.carico.core.regole.CalcoloCopertura;
import it.eone.carico.core.regole.CalcoloCopertura.Copertura;
import it.eone.carico.core.regole.CalcoloCopertura.PartitaStockE;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Cruscotto di approntamento: dalle schedulazioni aperte degli ordini al Viaggio con i suoi BPM.
 *
 * <ul>
 *   <li>{@link #righe}: schedulazioni aperte non ancora in un BPM, con copertura dallo stock E
 *       (al netto delle partite gia' proposte su altri Viaggi) e stock libero del materiale;</li>
 *   <li>{@link #componiViaggio}: le righe scelte (a mano o da un'aggregazione) diventano un Viaggio,
 *       un BPM per committente e destinatario, con la partita proposta dove c'e'.</li>
 * </ul>
 */
public class CruscottoService {

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;
    private final PreparazioneCaricoService preparazione;
    private final RegoleCompatibilita regole;
    private final CalcoloCopertura copertura = new CalcoloCopertura();

    public CruscottoService(ViaggioRepository viaggi, ConnettoreSap sap, PreparazioneCaricoService preparazione,
                            RegoleCompatibilita regole) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
        this.preparazione = Objects.requireNonNull(preparazione);
        this.regole = Objects.requireNonNull(regole);
    }

    /**
     * Risultato dell'estrazione: le righe e quante schedulazioni aperte sono piu' vecchie della data "da"
     * (in ritardo, fuori dalla finestra): non spariscono in silenzio, il cruscotto le segnala.
     */
    public record Estrazione(List<RigaCruscotto> righe, int arretrate, LocalDate piuVecchia) {
    }

    // ------------------------------------------------------------------ nomi dei destinatari (18/12)

    /** Nomi gia' letti da SAP, per codice; si rileggono dopo {@value #ORE_NOMI} ore. */
    private final java.util.concurrent.ConcurrentHashMap<String, NomeLetto> nomi = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int ORE_NOMI = 12;

    private record NomeLetto(String nome, java.time.Instant il) {
    }

    /**
     * Nome dei destinatari merci (anagrafica BP), per il cruscotto. Si leggono da SAP solo quelli non ancora in
     * memoria; se SAP non risponde mancano (la pagina mostra il solo codice).
     */
    public java.util.Map<String, String> nomiDestinatari(java.util.Collection<String> codici) {
        java.time.Instant limite = java.time.Instant.now().minus(java.time.Duration.ofHours(ORE_NOMI));
        List<String> daLeggere = codici.stream().filter(c -> c != null && !c.isBlank()).distinct()
                .filter(c -> { NomeLetto n = nomi.get(c); return n == null || n.il().isBefore(limite); }).toList();
        if (!daLeggere.isEmpty()) {
            try {
                java.time.Instant ora = java.time.Instant.now();
                var letti = sap.indirizzi(daLeggere);
                for (String c : daLeggere) {
                    var i = letti.get(c);
                    nomi.put(c, new NomeLetto(i == null || i.nome() == null ? "" : i.nome().trim(), ora));
                }
            } catch (RuntimeException e) {
                System.getLogger(CruscottoService.class.getName()).log(System.Logger.Level.WARNING,
                        "Nomi dei destinatari non letti: " + e.getMessage());
            }
        }
        java.util.Map<String, String> out = new java.util.HashMap<>();
        for (String c : codici) {
            NomeLetto n = c == null ? null : nomi.get(c);
            if (n != null && !n.nome().isEmpty()) out.put(c, n.nome());
        }
        return out;
    }

    /** Dettaglio in sola lettura delle schedulazioni di una posizione (23/12). */
    public PreparazioneCaricoService.DettaglioPosizione dettaglioPosizione(RiferimentoSchedulazione rif) {
        return preparazione.dettaglioPosizione(rif);
    }

    /** Righe del cruscotto, ordinate per data di consegna e ordine. */
    public List<RigaCruscotto> righe(FiltroSchedulazioni filtro) {
        return estrai(filtro).righe();
    }

    /**
     * Righe del cruscotto con il conto delle schedulazioni in ritardo rimaste fuori dalla finestra. SAP si legge
     * senza la data "da" (il filtro per data si applica comunque dopo la lettura): le arretrate si contano e basta,
     * senza calcolarne copertura e stima.
     */
    public Estrazione estrai(FiltroSchedulazioni filtro) {
        return estrai(filtro, Avanzamento.NESSUNO);
    }

    /**
     * Come {@link #estrai(FiltroSchedulazioni)}, raccontando a che punto e'. Le letture da SAP sono raggruppate
     * (stock E di tutte le posizioni, stock libero di tutti i materiali) e l'imballo si risolve una volta per
     * destinatario e materiale: prima erano due o tre chiamate per riga. I tempi di ogni fase vanno nel log.
     */
    public Estrazione estrai(FiltroSchedulazioni filtro, Avanzamento avanzamento) {
        Avanzamento av = avanzamento == null ? Avanzamento.NESSUNO : avanzamento;
        long t0 = System.nanoTime();
        List<Impegno> impegni = viaggi.impegniAperti(filtro.societa());
        Set<RiferimentoSchedulazione> giaInBpm = new HashSet<>();
        Map<String, BigDecimal> partiteImpegnate = new HashMap<>();
        // Posizioni dei Viaggi ancora nello stato iniziale: si mostrano "in coda" (11/12)
        Map<RiferimentoSchedulazione, RigaCruscotto.InCoda> inCoda = new HashMap<>();
        for (Impegno i : impegni) {
            giaInBpm.add(posizione(i.schedulazione()));
            if (i.partita() != null && i.quantita() != null) {
                partiteImpegnate.merge(chiavePartita(i.schedulazione(), i.partita()), i.quantita(), BigDecimal::add);
            }
            if (i.inComposizione()) {
                RigaCruscotto.InCoda c = inCoda.get(posizione(i.schedulazione()));
                List<String> partite = new ArrayList<>(c == null ? List.of() : c.partite());
                if (i.partita() != null && !i.partita().isEmpty() && !partite.contains(i.partita())) {
                    partite.add(i.partita());
                }
                inCoda.put(posizione(i.schedulazione()), new RigaCruscotto.InCoda(i.idViaggio(), partite));
            }
        }

        av.passo("Lettura degli ordini aperti da SAP...", 5);
        Map<String, List<SchedulazioneAperta>> perPosizione = new LinkedHashMap<>();
        LocalDate da = filtro.dataDa();
        FiltroSchedulazioni senzaDa = new FiltroSchedulazioni(filtro.societa(), filtro.stabilimento(),
                filtro.puntoSpedizione(), null, filtro.dataA(), filtro.committente(), filtro.destinatario(),
                filtro.itinerario(), filtro.zona());
        int arretrate = 0;
        LocalDate piuVecchia = null;
        List<SchedulazioneAperta> aperte = sap.schedulazioniAperte(senzaDa);
        long tOrdini = System.nanoTime();
        List<SchedulazioneAperta> inCodaAperte = new ArrayList<>();
        for (SchedulazioneAperta s : aperte) {
            if (s.dataConsegna() == null || s.quantitaDaCaricare() == null || s.quantitaDaCaricare().signum() <= 0) {
                continue;
            }
            if (giaInBpm.contains(posizione(s.riferimento()))) {
                // in un Viaggio: si vede solo se il Viaggio e' nello stato iniziale e la data e' nella finestra
                if (inCoda.containsKey(posizione(s.riferimento())) && (da == null || !s.dataConsegna().isBefore(da))) {
                    inCodaAperte.add(s);
                }
                continue;
            }
            if (da != null && s.dataConsegna().isBefore(da)) {
                arretrate++;
                piuVecchia = piuVecchia == null || s.dataConsegna().isBefore(piuVecchia) ? s.dataConsegna() : piuVecchia;
                continue;
            }
            perPosizione.computeIfAbsent(chiavePosizione(s.riferimento()), k -> new ArrayList<>()).add(s);
        }

        av.passo("Consegne fuori flusso: " + perPosizione.size() + " posizioni...", 25);
        Map<String, List<String>> fuoriFlusso = fuoriFlusso(filtro.societa(),
                perPosizione.values().stream().map(g -> g.get(0).riferimento()).toList());
        long tConsegne = System.nanoTime();

        av.passo("Stock sugli ordini (stock E): " + perPosizione.size() + " posizioni...", 35);
        Map<String, List<StockPartita>> stockE = sap.stockSuOrdini(
                perPosizione.values().stream().map(g -> g.get(0).riferimento()).toList());
        long tStockE = System.nanoTime();

        av.passo("Stock libero dei materiali...", 55);
        Map<String, Set<String>> materialiPerStabilimento = new LinkedHashMap<>();
        java.util.stream.Stream.concat(perPosizione.values().stream().flatMap(List::stream), inCodaAperte.stream()).forEach(s -> {
            if (s.materiale() != null) {
                materialiPerStabilimento.computeIfAbsent(s.stabilimento() == null ? "" : s.stabilimento(),
                        k -> new java.util.TreeSet<>()).add(s.materiale());
            }
        });
        Map<String, BigDecimal> stockLibero = new HashMap<>();
        materialiPerStabilimento.forEach((stab, materiali) -> sap.stockLiberoMateriali(materiali, stab.isEmpty() ? null : stab)
                .forEach((m, q) -> stockLibero.put(m + "|" + stab, q)));
        long tLibero = System.nanoTime();

        Map<String, EsitoImballo> imballi = new HashMap<>();
        // imballi cambiati a mano per schedulazione (12/12): una lettura per estrazione
        Map<RiferimentoSchedulazione, it.eone.carico.core.persistenza.EccezioniImballo.Eccezione> eccezioni =
                preparazione.eccezioni().tutte(filtro.societa());
        List<RigaCruscotto> righe = new ArrayList<>();
        int n = 0, totale = perPosizione.size();
        preparazione.preparaImballi(perPosizione.values().stream().flatMap(List::stream)
                .map(SchedulazioneAperta::materiale).filter(java.util.Objects::nonNull).distinct().toList());
        for (List<SchedulazioneAperta> gruppo : perPosizione.values()) {
            n++;
            if (n == 1 || n % 5 == 0 || n == totale) {
                av.passo("Imballi e coperture: posizione " + n + " di " + totale, 60 + 35 * n / Math.max(1, totale));
            }
            RiferimentoSchedulazione pos = gruppo.get(0).riferimento();
            List<PartitaStockE> stock = new ArrayList<>();
            for (StockPartita sp : stockE.getOrDefault(pos.ordine() + "/" + pos.posizione(), List.of())) {
                BigDecimal impegnata = partiteImpegnate.getOrDefault(chiavePartita(pos, sp.partita()), BigDecimal.ZERO);
                stock.add(new PartitaStockE(sp.partita(), sp.quantita().subtract(impegnata)));
            }
            Map<RiferimentoSchedulazione, SchedulazioneAperta> perRiferimento = new HashMap<>();
            List<CalcoloCopertura.Schedulazione> daCoprire = new ArrayList<>();
            for (SchedulazioneAperta s : gruppo) {
                perRiferimento.put(s.riferimento(), s);
                daCoprire.add(new CalcoloCopertura.Schedulazione(s.riferimento(), s.dataConsegna(), s.quantitaDaCaricare()));
            }
            for (Copertura c : copertura.copri(daCoprire, stock)) {
                SchedulazioneAperta s = perRiferimento.get(c.schedulazione().riferimento());
                BigDecimal libero = s.materiale() == null ? BigDecimal.ZERO
                        : stockLibero.getOrDefault(s.materiale() + "|" + (s.stabilimento() == null ? "" : s.stabilimento()),
                        BigDecimal.ZERO);
                EsitoImballo imballo = imballoDi(s, filtro.societa(), imballi, eccezioni);
                righe.add(new RigaCruscotto(s, c, libero, preparazione.stima(imballo, s.quantitaDaCaricare()), imballo,
                        null, fuoriFlusso.getOrDefault(senzaZeri(pos.ordine()) + "/" + senzaZeri(pos.posizione()), List.of())));
            }
        }
        for (SchedulazioneAperta s : inCodaAperte) {
            BigDecimal libero = s.materiale() == null ? BigDecimal.ZERO
                    : stockLibero.getOrDefault(s.materiale() + "|" + (s.stabilimento() == null ? "" : s.stabilimento()),
                    BigDecimal.ZERO);
            EsitoImballo imballo = imballoDi(s, filtro.societa(), imballi, eccezioni);
            // copertura gia' decisa nel BPM: qui non si ricalcola sullo stock (le sue partite sono impegnate)
            Copertura c = new Copertura(new CalcoloCopertura.Schedulazione(s.riferimento(), s.dataConsegna(),
                    s.quantitaDaCaricare()), it.eone.carico.core.regole.EsitoCopertura.COPERTA, java.util.Optional.empty(),
                    List.of(), s.quantitaDaCaricare());
            righe.add(new RigaCruscotto(s, c, libero, preparazione.stima(imballo, s.quantitaDaCaricare()), imballo,
                    inCoda.get(posizione(s.riferimento()))));
        }
        long tFine = System.nanoTime();
        righe.sort(Comparator.comparing((RigaCruscotto r) -> r.schedulazione().dataConsegna())
                .thenComparing(r -> r.schedulazione().riferimento().ordine())
                .thenComparing(r -> r.schedulazione().riferimento().posizione())
                .thenComparing(r -> r.schedulazione().riferimento().schedulazione()));
        System.getLogger(CruscottoService.class.getName()).log(System.Logger.Level.INFO,
                "Cruscotto: " + righe.size() + " righe (" + inCodaAperte.size() + " in coda), " + totale + " posizioni, " + imballi.size() + " imballi in "
                        + ms(t0, tFine) + " ms (ordini " + ms(t0, tOrdini) + ", consegne " + ms(tOrdini, tConsegne)
                        + ", stock E " + ms(tConsegne, tStockE)
                        + ", stock libero " + ms(tStockE, tLibero) + ", imballi e coperture " + ms(tLibero, tFine) + ")");
        av.passo("Fatto: " + righe.size() + " righe", 100);
        return new Estrazione(righe, arretrate, piuVecchia);
    }

    /**
     * Consegne aperte (senza uscita merci) sulle posizioni che nessun BPM del modulo ha creato, per posizione
     * "ordine/pos" senza zeri (24/12). Le consegne chiuse sono storia: la loro quantita' e' gia' tolta dall'aperto.
     * Se SAP non risponde non si segnala niente: il cruscotto resta usabile e l'allineamento del Viaggio ricontrolla.
     */
    private Map<String, List<String>> fuoriFlusso(String societa, List<RiferimentoSchedulazione> posizioni) {
        Map<String, List<String>> out = new HashMap<>();
        if (posizioni.isEmpty()) {
            return out;
        }
        try {
            List<ConnettoreSap.ConsegnaDiPosizione> aperte = sap.consegneDellePosizioni(posizioni).stream()
                    .filter(c -> !c.uscitaMerciRegistrata()).toList();
            if (aperte.isEmpty()) {
                return out;
            }
            Set<String> delFlusso = viaggi.consegneDelFlusso(societa,
                    aperte.stream().map(ConnettoreSap.ConsegnaDiPosizione::consegna).distinct().toList());
            for (ConnettoreSap.ConsegnaDiPosizione c : aperte) {
                if (!delFlusso.contains(c.consegna())) {
                    List<String> l = out.computeIfAbsent(senzaZeri(c.ordine()) + "/" + senzaZeri(c.posizione()),
                            k -> new ArrayList<>());
                    if (!l.contains(c.consegna())) l.add(c.consegna());
                }
            }
        } catch (RuntimeException e) {
            System.getLogger(CruscottoService.class.getName()).log(System.Logger.Level.WARNING,
                    "Cruscotto: consegne fuori flusso non lette da SAP (" + e.getMessage() + ")");
            return Map.of();
        }
        return out;
    }

    private static String senzaZeri(String s) {
        if (s == null) return "";
        String t = s.replaceFirst("^0+(?=.)", "");
        return t;
    }

    /** Imballo della riga: l'eccezione della schedulazione, altrimenti l'anagrafica (una volta per destinatario e materiale). */
    private EsitoImballo imballoDi(SchedulazioneAperta s, String societa, Map<String, EsitoImballo> anagrafica,
                                   Map<RiferimentoSchedulazione, it.eone.carico.core.persistenza.EccezioniImballo.Eccezione> eccezioni) {
        var e = eccezioni.get(s.riferimento());
        if (e != null) {
            return preparazione.controllaUnita(preparazione.applicaEccezione(e, s.quantitaDaCaricare()), s.unitaMisura());
        }
        return s.materiale() == null ? null : preparazione.controllaUnita(anagrafica.computeIfAbsent(
                s.destinatario() + "|" + s.materiale(),
                k -> preparazione.imballo(societa, s.destinatario(), s.materiale())), s.unitaMisura());
    }

    private static long ms(long da, long a) {
        return (a - da) / 1_000_000;
    }

    /**
     * Crea un Viaggio dalle righe scelte: un BPM per committente e destinatario, nell'ordine in cui compaiono.
     * Ricontrolla che nessuna riga sia finita nel frattempo in un altro BPM (due operatori sullo stesso cruscotto).
     */
    public Viaggio componiViaggio(String societa, LocalDate dataCarico, List<RigaCruscotto> scelte) {
        if (scelte.isEmpty()) {
            throw new TransizioneNonAmmessa("Nessuna riga scelta");
        }
        Set<RiferimentoSchedulazione> giaInBpm = new HashSet<>();
        viaggi.impegniAperti(societa).forEach(i -> giaInBpm.add(posizione(i.schedulazione())));
        List<String> occupate = scelte.stream().map(r -> r.schedulazione().riferimento())
                .filter(r -> giaInBpm.contains(posizione(r))).map(RiferimentoSchedulazione::toString).toList();
        if (!occupate.isEmpty()) {
            throw new TransizioneNonAmmessa("Posizioni gia' in un altro Viaggio: " + String.join(", ", occupate)
                    + ". Aggiornare il cruscotto");
        }
        List<String> fuori = scelte.stream().filter(RigaCruscotto::isFuoriFlusso)
                .map(r -> r.schedulazione().riferimento() + " (" + String.join(", ", r.fuoriFlusso()) + ")").toList();
        if (!fuori.isEmpty()) {
            // il Viaggio si fermerebbe al primo passaggio di stato (allineamento con SAP): meglio adesso (24/12)
            throw new TransizioneNonAmmessa("Posizioni con consegne aperte create in SAP fuori dal flusso: "
                    + String.join(", ", fuori) + ". Registrare l'uscita merci o cancellare la consegna in SAP, poi"
                    + " aggiornare il cruscotto");
        }
        List<String> bloccate = scelte.stream().filter(r -> r.schedulazione().bloccata())
                .map(r -> r.schedulazione().riferimento() + " (" + r.schedulazione().blocco() + ")").toList();
        if (!bloccate.isEmpty()) {
            // la consegna verrebbe rifiutata da SAP a camion chiuso: meglio fermarsi adesso
            throw new TransizioneNonAmmessa("Ordini bloccati in SAP, da sbloccare prima di caricarli: "
                    + String.join(", ", bloccate));
        }

        Map<String, List<RigaCruscotto>> perBpm = new LinkedHashMap<>();
        for (RigaCruscotto r : scelte) {
            perBpm.computeIfAbsent(r.schedulazione().committente() + "|" + r.schedulazione().destinatario(),
                    k -> new ArrayList<>()).add(r);
        }

        verificaRegole(societa, dataCarico, perBpm);

        Viaggio v = null;
        for (List<RigaCruscotto> righeBpm : perBpm.values()) {
            SchedulazioneAperta primo = righeBpm.get(0).schedulazione();
            Bpm b;
            if (v == null) {
                v = preparazione.nuovoViaggio(societa, dataCarico, primo.committente(), primo.destinatario());
                b = v.bpm().get(0);
            } else {
                b = preparazione.aggiungiBpm(v, primo.committente(), primo.destinatario());
            }
            for (RigaCruscotto rc : righeBpm) {
                RigaBpm r = preparazione.aggiungiSchedulazione(v, b, rc.schedulazione());
                r.partite().addAll(rc.copertura().proposte());
            }
            MacchinaStati.aggiornaDaStock(b);
        }
        viaggi.salva(v);
        return v;
    }

    /**
     * Applica le regole del cliente prima di scrivere: se una riga non e' ammessa non nasce nessun Viaggio,
     * invece di un Viaggio a meta'.
     */
    private void verificaRegole(String societa, LocalDate dataCarico, Map<String, List<RigaCruscotto>> perBpm) {
        List<String> motivi = new ArrayList<>();
        Viaggio prova = new Viaggio(societa, dataCarico);
        for (List<RigaCruscotto> righeBpm : perBpm.values()) {
            SchedulazioneAperta primo = righeBpm.get(0).schedulazione();
            Bpm b = new Bpm(societa, primo.committente(), primo.destinatario());
            if (!prova.bpm().isEmpty()) {
                motivi.addAll(regole.verificaBpmNelViaggio(prova, b));
            }
            for (RigaCruscotto r : righeBpm) {
                regole.verificaRigaNelBpm(b, r.schedulazione())
                        .forEach(m -> motivi.add(r.schedulazione().riferimento() + ": " + m));
            }
            prova.bpm().add(b);
        }
        if (!motivi.isEmpty()) {
            throw new TransizioneNonAmmessa(String.join("; ", motivi));
        }
    }

    /**
     * Le righe gia' nei Viaggi si riconoscono per posizione d'ordine (23/12): una posizione in un Viaggio non si
     * rimette in un altro, qualunque schedulazione abbia la riga salvata (anche le righe di prima del passaggio alla
     * posizione, 645/10/1).
     */
    private static RiferimentoSchedulazione posizione(RiferimentoSchedulazione r) {
        return RiferimentoSchedulazione.posizione(r.ordine(), r.posizione());
    }

    private static String chiavePosizione(RiferimentoSchedulazione r) {
        return r.ordine() + "/" + r.posizione();
    }

    private static String chiavePartita(RiferimentoSchedulazione r, String partita) {
        return chiavePosizione(r) + "/" + partita;
    }
}
