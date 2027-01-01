package it.eone.vendite.core.servizi;

import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import it.eone.vendite.core.modello.StatoInvio;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.porte.EsitoScrittura;
import it.eone.vendite.core.porte.LetturaOrdine;
import it.eone.vendite.core.porte.OrdineDaCreare;
import it.eone.vendite.core.porte.OrdiniVendita;
import it.eone.vendite.core.porte.Ricerca;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Objects;

/**
 * Esegue le richieste di invio all'ERP (S17), con l'id del carrello come chiave di idempotenza.
 *
 * <p><b>Prima</b> di chiamare l'ERP la richiesta si segna INCERTA con il tentativo contato: se il processo si ferma a
 * meta' (riavvio, crash) il giro successivo sa che un tentativo e' partito e cerca l'ordine prima di crearlo. Dal
 * secondo tentativo in poi si cerca sempre per id del carrello: trovato = fatto, senza doppioni.</p>
 *
 * <p>Attesa tra i tentativi: 1, 2, 4... minuti, al massimo {@link #ATTESA_MASSIMA}. Oltre {@code maxTentativi}
 * tentativi incerti la richiesta passa DA_VERIFICARE e serve una persona.</p>
 *
 * <p>Creato l'ordine (o ritrovato per id), lo si rilegge e si confronta il netto di ogni posizione con l'importo
 * della riga della suite (S17, S18): uguale = ALLINEATA, diverso = PREZZO_DIVERSO, da vedere da una persona. Se la
 * lettura non risponde la richiesta resta INVIATA e il job riprova con la stessa attesa; i tentativi di lettura si
 * contano da zero.</p>
 */
public final class InvioErpService {

    public static final Duration ATTESA_MASSIMA = Duration.ofMinutes(60);
    public static final int MAX_TENTATIVI_DEFAULT = 10;

    private final ArchivioVendite archivio;
    private final OrdiniVendita ordini;
    private final Clock clock;
    private final int maxTentativi;

    public InvioErpService(ArchivioVendite archivio, OrdiniVendita ordini, Clock clock, int maxTentativi) {
        this.archivio = Objects.requireNonNull(archivio, "archivio");
        this.ordini = Objects.requireNonNull(ordini, "ordini");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxTentativi < 1) throw new IllegalArgumentException("maxTentativi < 1");
        this.maxTentativi = maxTentativi;
    }

    public InvioErpService(ArchivioVendite archivio, OrdiniVendita ordini, Clock clock) {
        this(archivio, ordini, clock, MAX_TENTATIVI_DEFAULT);
    }

    /** Conteggi di un giro. */
    /**
     * Conteggi di un giro. {@code inviate}: ordini che esistono nell'ERP (allineati o con il netto ancora da
     * confrontare); {@code prezzoDiverso}: ordini con il netto dell'ERP diverso da quello della suite.
     */
    public record Riepilogo(int elaborate, int inviate, int respinte, int incerte, int daVerificare, int prezzoDiverso) {
        public static final Riepilogo VUOTO = new Riepilogo(0, 0, 0, 0, 0, 0);

        Riepilogo piu(StatoInvio esito) {
            return new Riepilogo(elaborate + 1,
                    inviate + (esito == StatoInvio.INVIATA || esito == StatoInvio.ALLINEATA ? 1 : 0),
                    respinte + (esito == StatoInvio.RESPINTA ? 1 : 0),
                    incerte + (esito == StatoInvio.INCERTA ? 1 : 0),
                    daVerificare + (esito == StatoInvio.DA_VERIFICARE ? 1 : 0),
                    prezzoDiverso + (esito == StatoInvio.PREZZO_DIVERSO ? 1 : 0));
        }

        public Riepilogo piu(Riepilogo o) {
            return new Riepilogo(elaborate + o.elaborate, inviate + o.inviate, respinte + o.respinte,
                    incerte + o.incerte, daVerificare + o.daVerificare, prezzoDiverso + o.prezzoDiverso);
        }
    }

    /** Elabora al massimo {@code lotto} richieste scadute. */
    public Riepilogo elabora(int lotto) {
        Riepilogo r = Riepilogo.VUOTO;
        for (RichiestaInvio richiesta : archivio.daElaborare(clock.instant(), lotto)) {
            r = r.piu(elabora(richiesta));
        }
        return r;
    }

    /** Elabora una richiesta e restituisce lo stato in cui la lascia. */
    public StatoInvio elabora(RichiestaInvio richiesta) {
        if (!richiesta.stato().daElaborare()) return richiesta.stato();
        Carrello carrello = archivio.carrello(richiesta.carrelloId())
                .orElseThrow(() -> new VenditeException("Carrello " + richiesta.carrelloId() + " inesistente"));
        if (richiesta.stato() == StatoInvio.INVIATA) {
            return confronta(richiesta, carrello);
        }
        int tentativo = richiesta.tentativi() + 1;
        boolean giaTentata = richiesta.tentativi() > 0;

        // 1. il tentativo si registra prima di toccare l'ERP
        Instant adesso = clock.instant();
        RichiestaInvio inCorso = richiesta.con(StatoInvio.INCERTA, tentativo, adesso.plus(attesa(tentativo)),
                "Tentativo " + tentativo + " in corso", null, adesso);
        archivio.aggiorna(inCorso, null);

        // 2. dopo un tentativo gia' partito, prima si cerca
        if (giaTentata) {
            Ricerca ricerca = ordini.cercaPerIdEsterno(carrello.societa(), carrello.id());
            switch (ricerca) {
                case Ricerca.Trovato t -> {
                    return inviata(inCorso, carrello, t.numero(), "Ordine " + t.numero() + " trovato per id carrello");
                }
                case Ricerca.Incerta i -> {
                    return incerta(inCorso, "Ricerca senza risposta: " + i.motivo());
                }
                case Ricerca.NonTrovato n -> {
                    // si crea
                }
            }
        }

        // 3. creazione
        EsitoScrittura esito = ordini.crea(ordine(carrello));
        return switch (esito) {
            case EsitoScrittura.Fatto f -> inviata(inCorso, carrello, f.numero(), "Ordine " + f.numero() + " creato");
            case EsitoScrittura.Respinto rs -> chiudi(inCorso, StatoInvio.RESPINTA, rs.motivo(), null);
            case EsitoScrittura.Incerto in -> incerta(inCorso, in.motivo());
        };
    }

    /** L'ordine esiste: si registra subito (con il numero) e si confronta il netto. */
    private StatoInvio inviata(RichiestaInvio r, Carrello carrello, String numero, String esito) {
        Instant adesso = clock.instant();
        RichiestaInvio inviata = r.con(StatoInvio.INVIATA, 0, adesso, esito + "; netto da confrontare", numero, adesso);
        archivio.aggiorna(inviata, numero);
        return confronta(inviata, carrello);
    }

    /** Rilegge l'ordine e confronta il netto di ogni posizione con l'importo della riga della suite. */
    private StatoInvio confronta(RichiestaInvio r, Carrello carrello) {
        String numero = r.numeroErp();
        LetturaOrdine lettura = ordini.leggi(carrello.societa(), numero);
        Instant adesso = clock.instant();
        if (lettura instanceof LetturaOrdine.NonLetto nl) {
            int tentativo = r.tentativi() + 1;
            StatoInvio stato = tentativo >= maxTentativi ? StatoInvio.DA_VERIFICARE : StatoInvio.INVIATA;
            String esito = "Ordine " + numero + " creato; netto non confrontato"
                    + (stato == StatoInvio.DA_VERIFICARE ? " dopo " + tentativo + " letture, da verificare nell'ERP" : "")
                    + ": " + nl.motivo();
            archivio.aggiorna(r.con(stato, tentativo, adesso.plus(attesa(tentativo)), esito, numero, adesso), numero);
            return stato;
        }
        List<String> differenze = differenze(carrello, ((LetturaOrdine.Letto) lettura).posizioni());
        StatoInvio stato = differenze.isEmpty() ? StatoInvio.ALLINEATA : StatoInvio.PREZZO_DIVERSO;
        String esito = differenze.isEmpty()
                ? "Ordine " + numero + ": netto uguale a quello della suite"
                : "Ordine " + numero + ": netto dell'ERP diverso da quello della suite - " + String.join("; ", differenze);
        archivio.aggiorna(r.con(stato, r.tentativi(), adesso, esito, numero, adesso), numero);
        return stato;
    }

    /** Differenze posizione per posizione, al centesimo; vuota se tutto torna. */
    static List<String> differenze(Carrello carrello, List<LetturaOrdine.PosizioneLetta> lette) {
        Map<Integer, LetturaOrdine.PosizioneLetta> erp = new TreeMap<>();
        for (LetturaOrdine.PosizioneLetta p : lette) erp.put(p.numero(), p);
        List<String> out = new ArrayList<>();
        for (RigaCarrello riga : carrello.righe()) {
            LetturaOrdine.PosizioneLetta p = erp.remove(riga.numero());
            BigDecimal suite = riga.importo();
            if (p == null) {
                out.add("pos " + riga.numero() + " assente nell'ERP (suite " + suite.toPlainString() + ")");
            } else if (p.netto().compareTo(suite) != 0) {
                out.add("pos " + riga.numero() + ": ERP " + p.netto().toPlainString() + ", suite " + suite.toPlainString());
            }
        }
        for (LetturaOrdine.PosizioneLetta p : erp.values()) {
            out.add("pos " + p.numero() + " solo nell'ERP (" + p.netto().toPlainString() + ")");
        }
        return out;
    }

    private StatoInvio chiudi(RichiestaInvio r, StatoInvio stato, String esito, String numero) {
        archivio.aggiorna(r.con(stato, r.tentativi(), r.prossimoTentativo(), esito, numero, clock.instant()), numero);
        return stato;
    }

    private StatoInvio incerta(RichiestaInvio r, String motivo) {
        StatoInvio stato = r.tentativi() >= maxTentativi ? StatoInvio.DA_VERIFICARE : StatoInvio.INCERTA;
        String esito = stato == StatoInvio.DA_VERIFICARE
                ? "Esito incerto dopo " + r.tentativi() + " tentativi, da verificare nell'ERP: " + motivo
                : motivo;
        archivio.aggiorna(r.con(stato, r.tentativi(), r.prossimoTentativo(), esito, null, clock.instant()), null);
        return stato;
    }

    /** 1, 2, 4, 8... minuti dopo il tentativo n, al massimo un'ora. */
    static Duration attesa(int tentativo) {
        long minuti = tentativo >= 7 ? ATTESA_MASSIMA.toMinutes() : 1L << (tentativo - 1);
        return Duration.ofMinutes(Math.min(minuti, ATTESA_MASSIMA.toMinutes()));
    }

    /** L'ordine come lo vede la porta: quantita' confezionata nell'unita' di base, prezzo con la derivazione. */
    public static OrdineDaCreare ordine(Carrello c) {
        List<OrdineDaCreare.Posizione> posizioni = c.righe().stream().map((RigaCarrello r) -> new OrdineDaCreare.Posizione(
                r.numero(), r.materiale(), r.confezionata().quantita(), r.unitaBase(), r.prezzo().componenti(),
                r.prezzo().nettoUnitario())).toList();
        return new OrdineDaCreare(c.id(), c.societa(), c.cliente(), c.valuta(), posizioni);
    }
}
