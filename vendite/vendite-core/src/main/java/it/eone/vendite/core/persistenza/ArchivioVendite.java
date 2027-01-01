package it.eone.vendite.core.persistenza;

import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.StatoCarrello;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Archivio del modulo Vendite (schema {@code vendite_core}). */
public interface ArchivioVendite {

    /** Salva un carrello in bozza, righe comprese (le riscrive). Rifiuta un carrello gia' confermato. */
    void salvaBozza(Carrello c);

    Optional<Carrello> carrello(String id);

    /**
     * Conferma e richiesta di invio <b>nella stessa transazione</b> (S17): o tutte e due o nessuna. Rifiuta se nel
     * frattempo il carrello e' gia' stato confermato.
     */
    RichiestaInvio conferma(Carrello confermato, RichiestaInvio richiesta);

    /** Richieste da elaborare (DA_INVIARE o INCERTA) con il prossimo tentativo scaduto, le piu' vecchie prima. */
    List<RichiestaInvio> daElaborare(Instant adesso, int lotto);

    /**
     * Aggiorna la richiesta e, se {@code ordineErp} non e' null, annota il numero dell'ordine sul carrello: nella
     * stessa transazione.
     */
    void aggiorna(RichiestaInvio richiesta, String ordineErp);

    List<RichiestaInvio> richieste(String carrelloId);

    /** I carrelli piu' recenti della societa', dal piu' nuovo (pagina "Ordini"). */
    List<Carrello> recenti(String societa, int limite);

    /** Archivio in memoria, per i test e per provare senza database. */
    static ArchivioVendite inMemoria() {
        return new InMemoria();
    }

    final class InMemoria implements ArchivioVendite {
        private final Map<String, Carrello> carrelli = new ConcurrentHashMap<>();
        private final Map<Long, RichiestaInvio> richieste = new ConcurrentHashMap<>();
        private final AtomicLong seq = new AtomicLong();

        /** Copia: chi legge non modifica l'archivio senza salvare. */
        private static Carrello copia(Carrello c) {
            return new Carrello(c.id(), c.societa(), c.cliente(), c.valuta(), c.creatoDa(), c.creatoIl(), c.stato(),
                    c.confermatoDa(), c.confermatoIl(), c.ordineErp(), c.righe());
        }

        @Override
        public synchronized void salvaBozza(Carrello c) {
            Carrello esistente = carrelli.get(c.id());
            if (esistente != null && esistente.stato() != StatoCarrello.BOZZA) {
                throw new VenditeException("Carrello " + c.id() + " gia' confermato");
            }
            if (c.stato() != StatoCarrello.BOZZA) throw new VenditeException("salvaBozza con un carrello non in bozza");
            carrelli.put(c.id(), copia(c));
        }

        @Override
        public Optional<Carrello> carrello(String id) {
            return Optional.ofNullable(carrelli.get(id)).map(InMemoria::copia);
        }

        @Override
        public synchronized RichiestaInvio conferma(Carrello confermato, RichiestaInvio richiesta) {
            Carrello esistente = carrelli.get(confermato.id());
            if (esistente == null || esistente.stato() != StatoCarrello.BOZZA) {
                throw new VenditeException("Carrello " + confermato.id() + " inesistente o gia' confermato");
            }
            RichiestaInvio r = richiesta.conId(seq.incrementAndGet());
            carrelli.put(confermato.id(), copia(confermato));
            richieste.put(r.id(), r);
            return r;
        }

        @Override
        public List<RichiestaInvio> daElaborare(Instant adesso, int lotto) {
            return richieste.values().stream()
                    .filter(r -> r.stato().daElaborare() && !r.prossimoTentativo().isAfter(adesso))
                    .sorted(Comparator.comparing(RichiestaInvio::prossimoTentativo).thenComparing(RichiestaInvio::id))
                    .limit(lotto).toList();
        }

        @Override
        public synchronized void aggiorna(RichiestaInvio richiesta, String ordineErp) {
            if (!richieste.containsKey(richiesta.id())) throw new VenditeException("Richiesta " + richiesta.id() + " inesistente");
            if (ordineErp != null) {
                Carrello c = copia(carrelli.get(richiesta.carrelloId()));
                c.ordineErp(ordineErp);
                carrelli.put(c.id(), c);
            }
            richieste.put(richiesta.id(), richiesta);
        }

        @Override
        public List<Carrello> recenti(String societa, int limite) {
            return carrelli.values().stream().filter(c -> c.societa().equals(societa))
                    .sorted(Comparator.comparing(Carrello::creatoIl).reversed()).limit(limite)
                    .map(InMemoria::copia).toList();
        }

        @Override
        public List<RichiestaInvio> richieste(String carrelloId) {
            List<RichiestaInvio> out = new ArrayList<>(richieste.values().stream()
                    .filter(r -> r.carrelloId().equals(carrelloId)).toList());
            out.sort(Comparator.comparing(RichiestaInvio::id));
            return out;
        }
    }
}
