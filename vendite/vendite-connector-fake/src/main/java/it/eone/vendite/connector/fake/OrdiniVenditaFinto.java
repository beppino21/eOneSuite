package it.eone.vendite.connector.fake;

import it.eone.vendite.core.porte.EsitoScrittura;
import it.eone.vendite.core.porte.LetturaOrdine;
import it.eone.vendite.core.porte.OrdineDaCreare;
import it.eone.vendite.core.porte.OrdiniVendita;
import it.eone.vendite.core.porte.Ricerca;
import it.eone.vendite.core.prezzi.PrezzoRiga;

import java.math.BigDecimal;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ERP finto per gli ordini di vendita (R24): tiene gli ordini in memoria e risponde secondo i comportamenti
 * programmati, uno per chiamata, poi {@link Comportamento#ACCETTA}. Serve a provare l'invio con idempotenza senza
 * un ERP, e al mockup.
 */
public final class OrdiniVenditaFinto implements OrdiniVendita {

    /** Cosa fa la prossima chiamata. */
    public enum Comportamento {
        /** Crea l'ordine e risponde fatto. */
        ACCETTA,
        /** Non crea e risponde respinto. */
        RESPINGI,
        /** Non crea e risponde incerto (la richiesta non e' arrivata). */
        INCERTO_SENZA_CREARE,
        /** Crea l'ordine ma risponde incerto (la risposta si e' persa): il caso che l'idempotenza deve coprire. */
        INCERTO_DOPO_CREAZIONE
    }

    private final Deque<Comportamento> prossimeCreazioni = new ArrayDeque<>();
    private final Deque<Boolean> prossimeRicercheIncerte = new ArrayDeque<>();
    private final Deque<Boolean> prossimeLettureIncerte = new ArrayDeque<>();
    private final Map<String, BigDecimal> nettoCambiato = new ConcurrentHashMap<>();
    private final AtomicInteger chiamateLeggi = new AtomicInteger();
    private final Map<String, String> numeroPerIdEsterno = new ConcurrentHashMap<>();
    private final Map<String, OrdineDaCreare> ordini = new ConcurrentHashMap<>();
    private final AtomicLong numeratore = new AtomicLong(1000);
    private final AtomicInteger chiamateCrea = new AtomicInteger();
    private final AtomicInteger chiamateCerca = new AtomicInteger();
    private volatile String motivoRespinta = "Cliente bloccato per le vendite (finto)";

    /** Programma le prossime creazioni, nell'ordine. */
    public synchronized OrdiniVenditaFinto poi(Comportamento... comportamenti) {
        prossimeCreazioni.addAll(List.of(comportamenti));
        return this;
    }

    /** La prossima ricerca non risponde. */
    public synchronized OrdiniVenditaFinto ricercaIncerta() {
        prossimeRicercheIncerte.add(Boolean.TRUE);
        return this;
    }

    /** La prossima lettura non risponde. */
    public synchronized OrdiniVenditaFinto letturaIncerta() {
        prossimeLettureIncerte.add(Boolean.TRUE);
        return this;
    }

    /**
     * Cambia nell'ERP il netto di una posizione, come farebbe un ricalcolo o una modifica in Fiori (es. ricalcolo B:
     * prezzo azzerato). Vale anche per un ordine non ancora creato: si applica quando nasce con quel numero.
     */
    public OrdiniVenditaFinto cambiaNetto(String numero, int posizione, BigDecimal netto) {
        nettoCambiato.put(numero + "/" + posizione, netto);
        return this;
    }

    /** Il numero che avra' il prossimo ordine creato. */
    public String prossimoNumero() {
        return String.valueOf(numeratore.get() + 1);
    }

    public OrdiniVenditaFinto motivoRespinta(String motivo) {
        this.motivoRespinta = motivo;
        return this;
    }

    @Override
    public synchronized EsitoScrittura crea(OrdineDaCreare ordine) {
        chiamateCrea.incrementAndGet();
        Comportamento c = prossimeCreazioni.isEmpty() ? Comportamento.ACCETTA : prossimeCreazioni.poll();
        return switch (c) {
            case ACCETTA -> new EsitoScrittura.Fatto(registra(ordine));
            case RESPINGI -> new EsitoScrittura.Respinto(motivoRespinta);
            case INCERTO_SENZA_CREARE -> new EsitoScrittura.Incerto("Timeout di rete (finto), ordine non creato");
            case INCERTO_DOPO_CREAZIONE -> {
                registra(ordine);
                yield new EsitoScrittura.Incerto("Timeout di rete (finto), ordine creato ma risposta persa");
            }
        };
    }

    private String registra(OrdineDaCreare o) {
        String numero = String.valueOf(numeratore.incrementAndGet());
        numeroPerIdEsterno.put(o.idEsterno(), numero);
        ordini.put(numero, o);
        return numero;
    }

    @Override
    public synchronized Ricerca cercaPerIdEsterno(String societa, String idEsterno) {
        chiamateCerca.incrementAndGet();
        if (!prossimeRicercheIncerte.isEmpty()) {
            prossimeRicercheIncerte.poll();
            return new Ricerca.Incerta("Ricerca senza risposta (finto)");
        }
        String n = numeroPerIdEsterno.get(idEsterno);
        return n == null ? new Ricerca.NonTrovato() : new Ricerca.Trovato(n);
    }

    /**
     * Netto di ogni posizione come lo calcolerebbe l'ERP: componenti applicati al valore della posizione, ognuno
     * arrotondato al centesimo (lo stesso calcolo verificato sul tenant, {@link PrezzoRiga#importo}).
     */
    @Override
    public synchronized LetturaOrdine leggi(String societa, String numero) {
        chiamateLeggi.incrementAndGet();
        if (!prossimeLettureIncerte.isEmpty()) {
            prossimeLettureIncerte.poll();
            return new LetturaOrdine.NonLetto("Lettura senza risposta (finto)");
        }
        OrdineDaCreare o = ordini.get(numero);
        if (o == null) return new LetturaOrdine.NonLetto("Ordine " + numero + " inesistente (finto)");
        return new LetturaOrdine.Letto(o.posizioni().stream().map(p -> new LetturaOrdine.PosizioneLetta(p.numero(),
                nettoCambiato.getOrDefault(numero + "/" + p.numero(),
                        new PrezzoRiga(p.componenti(), p.nettoUnitario(), o.valuta()).importo(p.quantita())),
                o.valuta())).toList());
    }

    public int chiamateLeggi() {
        return chiamateLeggi.get();
    }

    /** Ordini creati, per i test: numero → ordine. */
    public Map<String, OrdineDaCreare> ordini() {
        return Map.copyOf(ordini);
    }

    public Optional<OrdineDaCreare> ordine(String numero) {
        return Optional.ofNullable(ordini.get(numero));
    }

    public int chiamateCrea() {
        return chiamateCrea.get();
    }

    public int chiamateCerca() {
        return chiamateCerca.get();
    }
}
