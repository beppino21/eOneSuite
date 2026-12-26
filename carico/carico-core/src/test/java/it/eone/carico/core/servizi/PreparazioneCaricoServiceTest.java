package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.persistenza.ViaggioRepository.Impegno;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.ConsegnaDiPosizione;
import it.eone.carico.core.porte.RegoleCompatibilita;
import it.eone.carico.core.porte.RisolutoreImballi;
import it.eone.carico.core.regole.CalcoloStima;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreparazioneCaricoServiceTest {

    // ---------------------------------------------------------------- doppioni in memoria

    static class RepositoryInMemoria implements ViaggioRepository {
        final Map<Long, Viaggio> dati = new HashMap<>();
        final AtomicLong seqViaggio = new AtomicLong(100);
        final AtomicLong seqBpm = new AtomicLong(1);

        @Override
        public void salva(Viaggio v) {
            if (v.id().isEmpty()) {
                v.assegnaId(seqViaggio.incrementAndGet());
            }
            for (Bpm b : v.bpm()) {
                if (b.id().isEmpty()) {
                    b.assegnaId(seqBpm.getAndIncrement());
                }
                b.assegnaViaggio(v.id().get());
            }
            dati.put(v.id().get(), v);
        }

        @Override
        public Optional<Viaggio> trova(String societa, long idViaggio) {
            return Optional.ofNullable(dati.get(idViaggio));
        }

        @Override
        public List<Viaggio> perStato(String societa, StatoCarico stato) {
            return dati.values().stream().filter(v -> v.stato() == stato).toList();
        }

        @Override
        public boolean elimina(String societa, long idViaggio) {
            return dati.remove(idViaggio) != null;
        }

        @Override
        public java.util.Set<String> consegneDelFlusso(String societa, java.util.Collection<String> consegne) {
            java.util.Set<String> out = new java.util.HashSet<>();
            dati.values().forEach(v -> v.bpm().forEach(b -> b.consegna().filter(consegne::contains).ifPresent(out::add)));
            return out;
        }

        @Override
        public List<Impegno> impegniAperti(String societa) {
            List<Impegno> out = new ArrayList<>();
            for (Viaggio v : dati.values()) {
                if (v.stato() == StatoCarico.SPEDITO || !v.societa().equals(societa)) {
                    continue;
                }
                for (Bpm b : v.bpm()) {
                    for (RigaBpm r : b.righe()) {
                        if (r.partite().isEmpty()) {
                            out.add(new Impegno(v.id().get(), r.schedulazione(), null, null, v.stato()));
                        }
                        r.partite().forEach(p -> out.add(new Impegno(v.id().get(), r.schedulazione(), p.partita(),
                                p.quantita(), v.stato())));
                    }
                }
            }
            return out;
        }
    }

    static class SapFinto implements ConnettoreSap {
        final List<StockPartita> stock = new ArrayList<>();
        final List<SchedulazioneAperta> aperte = new ArrayList<>();
        final Map<String, BigDecimal> libero = new HashMap<>();
        /** Consegne di SAP sulle posizioni (24/12, consegne fuori flusso nel cruscotto). */
        final List<ConsegnaDiPosizione> consegne = new ArrayList<>();

        @Override
        public List<ConsegnaDiPosizione> consegneDellePosizioni(java.util.Collection<RiferimentoSchedulazione> posizioni) {
            return consegne;
        }

        @Override
        public List<SchedulazioneAperta> schedulazioniAperte(FiltroSchedulazioni filtro) {
            return List.copyOf(aperte);
        }

        @Override
        public BigDecimal stockLibero(String materiale, String stabilimento) {
            return libero.getOrDefault(materiale, BigDecimal.ZERO);
        }

        @Override
        public List<StockPartita> stockSuOrdine(String ordine, String posizione) {
            return stock.stream().filter(s -> s.riferimento().ordine().equals(ordine)
                    && s.riferimento().posizione().equals(posizione)).toList();
        }

        @Override
        public void spostaDataSchedulazione(RiferimentoSchedulazione riferimento, LocalDate nuovaData) {
        }

        @Override
        public String creaConsegna(List<RigaConsegna> righe) {
            return "80000001";
        }

        @Override
        public void registraUscitaMerci(String consegna) {
        }

        @Override
        public StatoConsegna statoConsegna(String consegna) {
            return StatoConsegna.USCITA_MERCI_DA_REGISTRARE;
        }
    }

    /** Imballo solo per il materiale A62915; per gli altri nessun ripiego. */
    static final RisolutoreImballi IMBALLI = (societa, cliente, materiale) -> "A62915".equals(materiale)
            ? new EsitoImballo.Risolto(new Imballo("SACCO25", new BigDecimal("25"), 40, "EPL",
            new BigDecimal("0.15"), new BigDecimal("25")), EsitoImballo.Origine.GENERALE)
            : new EsitoImballo.Mancante("Nessun imballo per " + materiale);

    static final RegoleCompatibilita UN_DESTINATARIO = new RegoleCompatibilita() {
        @Override
        public List<String> verificaRigaNelBpm(Bpm bpm, ConnettoreSap.SchedulazioneAperta s) {
            return bpm.destinatario().equals(s.destinatario())
                    ? List.of() : List.of("Destinatario diverso: " + s.destinatario());
        }

        @Override
        public List<String> verificaBpmNelViaggio(Viaggio viaggio, Bpm bpm) {
            return List.of();
        }
    };

    private static ConnettoreSap.SchedulazioneAperta schedulazione(String materiale, String destinatario) {
        return new ConnettoreSap.SchedulazioneAperta(new RiferimentoSchedulazione("625", "10", "1"),
                "1000076", destinatario, materiale, "test", new BigDecimal("2000"), new BigDecimal("2000"),
                "KG", LocalDate.now(), "ZOC", "PL01", "SP01", null, null, "06", null, null, null);
    }

    // ---------------------------------------------------------------- test

    @Test
    void flussoCompletoFinoADisponibile() {
        RepositoryInMemoria repo = new RepositoryInMemoria();
        SapFinto sap = new SapFinto();
        PreparazioneCaricoService svc = new PreparazioneCaricoService(repo, sap, IMBALLI, UN_DESTINATARIO, new CalcoloStima());

        Viaggio v = svc.nuovoViaggio("LAMP", LocalDate.now(), "1000076", "1000076");
        Bpm b = v.bpm().get(0);
        RigaBpm r = svc.aggiungiSchedulazione(v, b, schedulazione("A62915", "1000076"));

        assertEquals(80, r.stima().orElseThrow().imballi());
        assertEquals(2, r.stima().orElseThrow().pallet());

        sap.stock.add(new ConnettoreSap.StockPartita(r.schedulazione(), "A62915", "S7A50224",
                new BigDecimal("2000"), "KG"));
        svc.aggiornaDaStock(v);
        assertEquals(StatoPreparazione.COMPLETO, b.statoPreparazione());

        svc.segnaPrelievoPreparato(v, b);
        svc.rendiDisponibile(v);
        assertEquals(StatoCarico.DISPONIBILE, v.stato());
    }

    @Test
    void imballoMancanteLasciaLaRigaInErrore() {
        RepositoryInMemoria repo = new RepositoryInMemoria();
        PreparazioneCaricoService svc = new PreparazioneCaricoService(repo, new SapFinto(), IMBALLI,
                UN_DESTINATARIO, new CalcoloStima());

        Viaggio v = svc.nuovoViaggio("LAMP", LocalDate.now(), "1000076", "1000076");
        RigaBpm r = svc.aggiungiSchedulazione(v, v.bpm().get(0), schedulazione("X99999", "1000076"));

        assertTrue(r.inErrore());
        assertTrue(r.stima().isEmpty());
    }

    @Test
    void destinatarioDiversoRifiutato() {
        RepositoryInMemoria repo = new RepositoryInMemoria();
        PreparazioneCaricoService svc = new PreparazioneCaricoService(repo, new SapFinto(), IMBALLI,
                UN_DESTINATARIO, new CalcoloStima());

        Viaggio v = svc.nuovoViaggio("LAMP", LocalDate.now(), "1000076", "1000076");
        assertThrows(TransizioneNonAmmessa.class,
                () -> svc.aggiungiSchedulazione(v, v.bpm().get(0), schedulazione("A62915", "627")));
    }
}
