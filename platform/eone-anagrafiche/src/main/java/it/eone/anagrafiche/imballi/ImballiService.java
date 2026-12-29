package it.eone.anagrafiche.imballi;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Servizio dell'anagrafica imballi comune (S20): risoluzione per i moduli e manutenzione per le pagine.
 *
 * <p>Ricerca della regola, dal piu' specifico: cliente + materiale, materiale, cliente + gruppo merci, gruppo merci.
 * Vince la prima regola <b>attiva</b>. Nessun ripiego: senza regola, con collo o supporto disattivati o con una tara
 * non nota l'esito e' {@link Risoluzione.Mancante} con il motivo.</p>
 */
public class ImballiService {

    private final ImballiRepository archivio;

    public ImballiService(ImballiRepository archivio) {
        this.archivio = Objects.requireNonNull(archivio, "archivio");
    }

    // ------------------------------------------------------------------ risoluzione

    /**
     * @param cliente     facoltativo
     * @param gruppoMerci facoltativo (senza, si cercano solo le regole per materiale)
     */
    public Risoluzione risolvi(String societa, String cliente, String materiale, String gruppoMerci) {
        String cl = Codici.norma(cliente), mat = Codici.norma(materiale), gr = Codici.norma(gruppoMerci);
        if (mat == null) return new Risoluzione.Mancante("Materiale non indicato");
        List<RegolaImballo> candidate = archivio.candidate(societa, mat, gr);
        List<RegolaImballo> scartate = new ArrayList<>();
        for (Livello l : Livello.values()) {
            Optional<RegolaImballo> r = candidate.stream().filter(x -> x.livello() == l && corrisponde(x, cl, mat, gr))
                    .findFirst();
            if (r.isEmpty()) continue;
            if (!r.get().attiva()) {
                scartate.add(r.get());
                continue;
            }
            return completa(societa, r.get(), scartate);
        }
        String dove = "materiale " + mat + (gr == null ? " (gruppo merci non noto)" : ", gruppo merci " + gr)
                + (cl == null ? "" : ", cliente " + cl);
        return new Risoluzione.Mancante("Nessuna regola imballo per " + dove);
    }

    private static boolean corrisponde(RegolaImballo r, String cliente, String materiale, String gruppo) {
        return switch (r.livello()) {
            case CLIENTE_MATERIALE -> r.cliente().equals(cliente) && r.materiale().equals(materiale);
            case MATERIALE -> r.materiale().equals(materiale);
            case CLIENTE_GRUPPO -> r.cliente().equals(cliente) && r.gruppoMerci().equals(gruppo);
            case GRUPPO -> r.gruppoMerci().equals(gruppo);
        };
    }

    private Risoluzione completa(String societa, RegolaImballo r, List<RegolaImballo> scartate) {
        String regola = "regola " + r.livello().testo().toLowerCase(java.util.Locale.ROOT) + " ("
                + ImballiRepository.descrivi(r) + ")";
        Optional<Collo> c = archivio.collo(societa, r.collo());
        if (c.isEmpty() || !c.get().attivo()) {
            return new Risoluzione.Mancante("Collo " + r.collo() + (c.isEmpty() ? " inesistente" : " disattivato")
                    + " nella " + regola, r);
        }
        if (c.get().taraKg() == null) {
            return new Risoluzione.Mancante("Tara mancante per il collo " + r.collo() + " (" + regola + ")", r);
        }
        Supporto s = null;
        if (!r.sfusa()) {
            Optional<Supporto> sp = archivio.supporto(societa, r.supporto());
            if (sp.isEmpty() || !sp.get().attivo()) {
                return new Risoluzione.Mancante("Supporto " + r.supporto() + (sp.isEmpty() ? " inesistente" : " disattivato")
                        + " nella " + regola, r);
            }
            if (sp.get().taraKg() == null) {
                return new Risoluzione.Mancante("Tara mancante per il supporto " + r.supporto() + " (" + regola + ")", r);
            }
            s = sp.get();
        }
        return new Risoluzione.Trovata(r, c.get(), s, r.livello(), scartate);
    }

    /**
     * Imballo composto a mano (imballo di eccezione del carico) da collo e supporto dell'anagrafica: stesse regole
     * della risoluzione su attivi e tare. Supporto null = colli sfusi.
     */
    public Risoluzione componi(String societa, String collo, String supporto, BigDecimal quantitaPerCollo,
                               Integer colliPerSupporto) {
        RegolaImballo r;
        try {
            r = new RegolaImballo(null, null, "ECCEZIONE", null, collo, quantitaPerCollo,
                    supporto == null || supporto.isBlank() ? null : supporto,
                    supporto == null || supporto.isBlank() ? null : colliPerSupporto, null, true);
        } catch (ImballiException | NullPointerException e) {
            return new Risoluzione.Mancante(e.getMessage() == null ? "Dati dell'imballo incompleti" : e.getMessage());
        }
        return completa(societa, r, List.of());
    }

    // ------------------------------------------------------------------ manutenzione

    public List<Collo> colli(String societa) {
        return archivio.colli(societa);
    }

    /** Colli attivi con la tara: gli unici con cui si compone un imballo. */
    public List<Collo> colliUtilizzabili(String societa) {
        return colli(societa).stream().filter(c -> c.attivo() && c.taraKg() != null).toList();
    }

    public List<Supporto> supporti(String societa) {
        return archivio.supporti(societa);
    }

    public List<Supporto> supportiUtilizzabili(String societa) {
        return supporti(societa).stream().filter(s -> s.attivo() && s.taraKg() != null).toList();
    }

    public List<RegolaImballo> regole(String societa) {
        return archivio.regole(societa).stream()
                .sorted(Comparator.comparing((RegolaImballo r) -> r.livello())
                        .thenComparing(r -> r.materiale() == null ? r.gruppoMerci() : r.materiale())
                        .thenComparing(r -> r.cliente() == null ? "" : r.cliente()))
                .toList();
    }

    public Collo salva(String societa, Collo c) {
        archivio.salva(societa, c);
        return c;
    }

    public Supporto salva(String societa, Supporto s) {
        archivio.salva(societa, s);
        return s;
    }

    /** Il collo e il supporto devono esistere; il "chi" non deve gia' avere una regola. */
    public RegolaImballo salva(String societa, RegolaImballo r) {
        if (archivio.collo(societa, r.collo()).isEmpty()) {
            throw new ImballiException("Collo " + r.collo() + " inesistente: crearlo prima nell'anagrafica dei colli");
        }
        if (!r.sfusa() && archivio.supporto(societa, r.supporto()).isEmpty()) {
            throw new ImballiException("Supporto " + r.supporto() + " inesistente: crearlo prima nell'anagrafica dei supporti");
        }
        return archivio.salva(societa, r);
    }

    public boolean eliminaCollo(String societa, String codice) {
        return archivio.eliminaCollo(societa, codice);
    }

    public boolean eliminaSupporto(String societa, String codice) {
        return archivio.eliminaSupporto(societa, codice);
    }

    public boolean eliminaRegola(String societa, long id) {
        return archivio.eliminaRegola(societa, id);
    }

    /** Regole attive che oggi non risolvono (collo o supporto disattivati o senza tara), per segnalarle nelle pagine. */
    public List<String> problemi(String societa) {
        List<String> out = new ArrayList<>();
        for (RegolaImballo r : regole(societa)) {
            if (!r.attiva()) continue;
            if (completa(societa, r, List.of()) instanceof Risoluzione.Mancante m) {
                out.add(m.motivo());
            }
        }
        return out;
    }
}
