package it.eone.carico.core.servizi;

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

    /** Righe del cruscotto, ordinate per data di consegna e ordine. */
    public List<RigaCruscotto> righe(FiltroSchedulazioni filtro) {
        List<Impegno> impegni = viaggi.impegniAperti(filtro.societa());
        Set<RiferimentoSchedulazione> giaInBpm = new HashSet<>();
        Map<String, BigDecimal> partiteImpegnate = new HashMap<>();
        for (Impegno i : impegni) {
            giaInBpm.add(i.schedulazione());
            if (i.partita() != null && i.quantita() != null) {
                partiteImpegnate.merge(chiavePartita(i.schedulazione(), i.partita()), i.quantita(), BigDecimal::add);
            }
        }

        Map<String, List<SchedulazioneAperta>> perPosizione = new LinkedHashMap<>();
        for (SchedulazioneAperta s : sap.schedulazioniAperte(filtro)) {
            if (giaInBpm.contains(s.riferimento()) || s.dataConsegna() == null
                    || s.quantitaDaCaricare() == null || s.quantitaDaCaricare().signum() <= 0) {
                continue;
            }
            perPosizione.computeIfAbsent(chiavePosizione(s.riferimento()), k -> new ArrayList<>()).add(s);
        }

        Map<String, BigDecimal> stockLibero = new HashMap<>();
        List<RigaCruscotto> righe = new ArrayList<>();
        for (List<SchedulazioneAperta> gruppo : perPosizione.values()) {
            RiferimentoSchedulazione pos = gruppo.get(0).riferimento();
            List<PartitaStockE> stock = new ArrayList<>();
            for (StockPartita sp : sap.stockSuOrdine(pos.ordine(), pos.posizione())) {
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
                BigDecimal libero = stockLibero.computeIfAbsent(s.materiale() + "|" + s.stabilimento(),
                        k -> s.materiale() == null ? BigDecimal.ZERO : sap.stockLibero(s.materiale(), s.stabilimento()));
                righe.add(new RigaCruscotto(s, c, libero,
                        preparazione.stima(filtro.societa(), s.destinatario(), s.materiale(), s.quantitaDaCaricare())));
            }
        }
        righe.sort(Comparator.comparing((RigaCruscotto r) -> r.schedulazione().dataConsegna())
                .thenComparing(r -> r.schedulazione().riferimento().ordine())
                .thenComparing(r -> r.schedulazione().riferimento().posizione())
                .thenComparing(r -> r.schedulazione().riferimento().schedulazione()));
        return righe;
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
        viaggi.impegniAperti(societa).forEach(i -> giaInBpm.add(i.schedulazione()));
        List<String> occupate = scelte.stream().map(r -> r.schedulazione().riferimento())
                .filter(giaInBpm::contains).map(RiferimentoSchedulazione::toString).toList();
        if (!occupate.isEmpty()) {
            throw new TransizioneNonAmmessa("Schedulazioni gia' in un altro Viaggio: " + String.join(", ", occupate)
                    + ". Aggiornare il cruscotto");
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
                rc.copertura().proposta().ifPresent(r.partite()::add);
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

    private static String chiavePosizione(RiferimentoSchedulazione r) {
        return r.ordine() + "/" + r.posizione();
    }

    private static String chiavePartita(RiferimentoSchedulazione r, String partita) {
        return chiavePosizione(r) + "/" + partita;
    }
}
