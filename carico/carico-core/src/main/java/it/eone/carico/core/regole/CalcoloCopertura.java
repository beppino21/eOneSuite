package it.eone.carico.core.regole;

import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Proposta delle partite per le schedulazioni di una posizione d'ordine (MTO, stock E).
 *
 * <p>Regola (decisa il 6/12, al posto della logica R/3 di ZFCS_BPMN):</p>
 * <ul>
 *   <li>le schedulazioni si coprono in ordine di data di consegna promessa
 *       (a parita' di data, per numero di schedulazione);</li>
 *   <li>per ognuna si propone la <b>partita minima che da sola copre</b> il fabbisogno
 *       (a parita' di disponibilita', il codice partita minore);</li>
 *   <li>se nessuna partita basta da sola ma piu' partite insieme si', l'esito e'
 *       {@link EsitoCopertura#ATTENZIONE_PIU_PARTITE}, senza proposta: la logica di
 *       combinazione o di adattamento delle schedulazioni e' rinviata;</li>
 *   <li>se lo stock E c'e' ma non basta, l'esito e' {@link EsitoCopertura#PARZIALE} (aggiunto il 7/12);</li>
 *   <li>se non c'e' stock E disponibile, l'esito e' {@link EsitoCopertura#SCOPERTA}.</li>
 * </ul>
 *
 * <p>La quantita' proposta e' quella della schedulazione, non l'intera partita: l'eccedenza
 * resta disponibile per le schedulazioni successive. La partita proposta e' una proposta:
 * quella effettiva la dice il carico (colli) e va solo in consegna.</p>
 *
 * <p>Ipotesi a carico del chiamante: tutte le quantita' sono nella stessa unita' di misura;
 * la disponibilita' delle partite e' gia' al netto di quanto proposto su altri BPM.</p>
 */
public class CalcoloCopertura {

    /** Schedulazione da coprire. */
    public record Schedulazione(RiferimentoSchedulazione riferimento, LocalDate dataPromessa, BigDecimal quantita) {
        public Schedulazione {
            Objects.requireNonNull(riferimento, "riferimento");
            Objects.requireNonNull(dataPromessa, "dataPromessa");
            Objects.requireNonNull(quantita, "quantita");
            if (quantita.signum() <= 0) {
                throw new IllegalArgumentException("Quantita' non positiva per " + riferimento);
            }
        }
    }

    /** Partita in stock E della posizione, con la quantita' ancora libera. */
    public record PartitaStockE(String partita, BigDecimal disponibile) {
        public PartitaStockE {
            Objects.requireNonNull(partita, "partita");
            Objects.requireNonNull(disponibile, "disponibile");
        }
    }

    /**
     * Esito per una schedulazione.
     *
     * @param proposta    la partita proposta (solo se COPERTA)
     * @param candidate   le partite con disponibilita' residua al momento della valutazione,
     *                    dalla piu' capiente (utili all'operatore se ATTENZIONE o SCOPERTA)
     * @param disponibile la disponibilita' residua totale al momento della valutazione
     */
    public record Copertura(Schedulazione schedulazione, EsitoCopertura esito, Optional<PartitaBpm> proposta,
                            List<PartitaStockE> candidate, BigDecimal disponibile) {
    }

    public List<Copertura> copri(List<Schedulazione> schedulazioni, List<PartitaStockE> stockE) {
        verificaStessaPosizione(schedulazioni);

        Map<String, BigDecimal> residuo = new LinkedHashMap<>();
        for (PartitaStockE p : stockE) {
            if (p.disponibile().signum() > 0) {
                residuo.merge(p.partita(), p.disponibile(), BigDecimal::add);
            }
        }

        List<Schedulazione> ordinate = new ArrayList<>(schedulazioni);
        ordinate.sort(Comparator.comparing(Schedulazione::dataPromessa)
                .thenComparing(s -> numero(s.riferimento().schedulazione())));

        List<Copertura> esiti = new ArrayList<>();
        for (Schedulazione s : ordinate) {
            List<PartitaStockE> candidate = candidate(residuo);
            BigDecimal totale = candidate.stream().map(PartitaStockE::disponibile)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            Optional<PartitaStockE> minima = candidate.stream()
                    .filter(p -> p.disponibile().compareTo(s.quantita()) >= 0)
                    .min(Comparator.comparing(PartitaStockE::disponibile).thenComparing(PartitaStockE::partita));

            if (minima.isPresent()) {
                String partita = minima.get().partita();
                residuo.computeIfPresent(partita, (k, v) -> v.subtract(s.quantita()));
                esiti.add(new Copertura(s, EsitoCopertura.COPERTA,
                        Optional.of(new PartitaBpm(partita, s.quantita(), true)), candidate, totale));
            } else if (totale.compareTo(s.quantita()) >= 0) {
                esiti.add(new Copertura(s, EsitoCopertura.ATTENZIONE_PIU_PARTITE, Optional.empty(), candidate, totale));
            } else if (totale.signum() > 0) {
                esiti.add(new Copertura(s, EsitoCopertura.PARZIALE, Optional.empty(), candidate, totale));
            } else {
                esiti.add(new Copertura(s, EsitoCopertura.SCOPERTA, Optional.empty(), candidate, totale));
            }
        }
        return esiti;
    }

    private static List<PartitaStockE> candidate(Map<String, BigDecimal> residuo) {
        List<PartitaStockE> l = new ArrayList<>();
        residuo.forEach((k, v) -> {
            if (v.signum() > 0) {
                l.add(new PartitaStockE(k, v));
            }
        });
        l.sort(Comparator.comparing(PartitaStockE::disponibile).reversed().thenComparing(PartitaStockE::partita));
        return List.copyOf(l);
    }

    private static void verificaStessaPosizione(List<Schedulazione> schedulazioni) {
        if (schedulazioni.isEmpty()) {
            return;
        }
        RiferimentoSchedulazione primo = schedulazioni.get(0).riferimento();
        for (Schedulazione s : schedulazioni) {
            RiferimentoSchedulazione r = s.riferimento();
            if (!r.ordine().equals(primo.ordine()) || !r.posizione().equals(primo.posizione())) {
                throw new IllegalArgumentException(
                        "Lo stock E e' per posizione d'ordine: " + r + " non e' della posizione "
                                + primo.ordine() + "/" + primo.posizione());
            }
        }
    }

    private static long numero(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }
}
