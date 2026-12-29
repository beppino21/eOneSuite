package it.eone.carico.core.imballi;

import it.eone.anagrafiche.imballi.Collo;
import it.eone.anagrafiche.imballi.ImballiService;
import it.eone.anagrafiche.imballi.Livello;
import it.eone.anagrafiche.imballi.Risoluzione;
import it.eone.anagrafiche.imballi.Supporto;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.porte.RisolutoreImballi;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Imballi del carico standard dall'anagrafica comune della suite ({@code eone-anagrafiche}, S20). Un cliente con gli
 * imballi nell'ERP (Lamplast, ZIMBAL_1/2/3) sostituisce questa classe con la sua.
 *
 * <p>Il gruppo merci del materiale serve per le regole per famiglia: si legge dall'ERP con la funzione data e si tiene
 * in memoria per {@link #DURATA}. Se l'ERP non risponde si cerca solo per materiale (le regole per famiglia non
 * trovano niente e l'esito lo dice).</p>
 */
public class RisolutoreImballiStandard implements RisolutoreImballi {

    /** Per quanto tempo si tiene in memoria il gruppo merci di un materiale. */
    public static final Duration DURATA = Duration.ofMinutes(30);

    private record Gruppo(String valore, Instant letto) {
    }

    private final ImballiService imballi;
    private final String societa;
    private final Function<Collection<String>, Map<String, String>> gruppiMerci;
    private final Map<String, Gruppo> memoria = new ConcurrentHashMap<>();

    /**
     * @param societa     societa' dell'installazione: colli e supporti delle pagine di eccezione sono i suoi
     * @param gruppiMerci materiali → gruppo merci, dall'ERP (es. {@code ConnettoreSap::gruppiMerci})
     */
    public RisolutoreImballiStandard(ImballiService imballi, String societa,
                                     Function<Collection<String>, Map<String, String>> gruppiMerci) {
        this.imballi = Objects.requireNonNull(imballi, "imballi");
        this.societa = Objects.requireNonNull(societa, "societa");
        this.gruppiMerci = gruppiMerci == null ? m -> Map.of() : gruppiMerci;
    }

    @Override
    public EsitoImballo risolvi(String societa, String cliente, String materiale) {
        Risoluzione r = imballi.risolvi(societa, cliente, materiale, gruppo(materiale));
        if (r instanceof Risoluzione.Mancante m) {
            return new EsitoImballo.Mancante(m.motivo());
        }
        Risoluzione.Trovata t = (Risoluzione.Trovata) r;
        return new EsitoImballo.Risolto(imballo(t), origine(t.livello()));
    }

    /** Gruppo merci del materiale, dalla memoria o dall'ERP; null se non noto. */
    public String gruppo(String materiale) {
        if (materiale == null || materiale.isBlank()) return null;
        String m = materiale.trim();
        Gruppo g = memoria.get(m);
        if (g != null && g.letto().plus(DURATA).isAfter(Instant.now())) {
            return g.valore();
        }
        try {
            String v = gruppiMerci.apply(List.of(m)).get(m);
            memoria.put(m, new Gruppo(v, Instant.now()));
            return v;
        } catch (RuntimeException e) {
            return g == null ? null : g.valore();   // ERP non raggiungibile: l'ultimo valore noto, se c'e'
        }
    }

    /** Legge in un colpo i gruppi merci dei materiali indicati (cruscotto: tutte le righe insieme). */
    @Override
    public void prepara(Collection<String> materiali) {
        List<String> da = materiali.stream().filter(x -> x != null && !x.isBlank()).map(String::trim).distinct()
                .filter(x -> { Gruppo g = memoria.get(x); return g == null || !g.letto().plus(DURATA).isAfter(Instant.now()); })
                .toList();
        if (da.isEmpty()) return;
        try {
            Map<String, String> letti = gruppiMerci.apply(da);
            Instant ora = Instant.now();
            da.forEach(x -> memoria.put(x, new Gruppo(letti.get(x), ora)));
        } catch (RuntimeException e) {
            // si riprova riga per riga
        }
    }

    static Imballo imballo(Risoluzione.Trovata t) {
        Collo c = t.collo();
        Supporto s = t.supporto();
        var r = t.regola();
        return new Imballo(c.codice() + (s == null ? "" : s.codice()), r.quantitaPerCollo(),
                s == null ? 0 : r.colliPerSupporto(), s == null ? null : s.codice(), c.taraKg(),
                s == null ? BigDecimal.ZERO : s.taraKg(), c.codice());
    }

    static EsitoImballo.Origine origine(Livello l) {
        return switch (l) {
            case CLIENTE_MATERIALE -> EsitoImballo.Origine.SPECIFICO;
            case MATERIALE -> EsitoImballo.Origine.GENERALE;
            case CLIENTE_GRUPPO -> EsitoImballo.Origine.CLIENTE_GRUPPO;
            case GRUPPO -> EsitoImballo.Origine.GRUPPO;
        };
    }

    @Override
    public List<String> colli() {
        return imballi.colliUtilizzabili(societa).stream().map(Collo::codice).toList();
    }

    @Override
    public List<String> bancali() {
        return imballi.supportiUtilizzabili(societa).stream().map(Supporto::codice).toList();
    }

    @Override
    public EsitoImballo componi(String collo, String bancale, BigDecimal quantitaPerCollo, int colliPerBancale) {
        Risoluzione r = imballi.componi(societa, collo, bancale, quantitaPerCollo, colliPerBancale);
        if (r instanceof Risoluzione.Mancante m) {
            return new EsitoImballo.Mancante(m.motivo());
        }
        return new EsitoImballo.Risolto(imballo((Risoluzione.Trovata) r), EsitoImballo.Origine.SPECIFICO);
    }
}
