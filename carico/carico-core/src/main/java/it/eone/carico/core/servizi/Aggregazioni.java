package it.eone.carico.core.servizi;


import it.eone.carico.core.regole.EsitoCopertura;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Aggregazioni automatiche del cruscotto: ciascuna e' un bottone della griglia che propone gruppi di righe.
 * L'operatore sceglie un gruppo (o seleziona a mano riga per riga) e lo trasforma in Viaggio.
 *
 * <p>Le aggregazioni non decidono nulla: raggruppano. Le regole di compatibilita' del cliente si applicano
 * quando il Viaggio viene composto.</p>
 */
public final class Aggregazioni {

    /** Gruppo proposto: chiave leggibile e righe, gia' ordinate per data e ordine. */
    public record Gruppo(String chiave, List<RigaCruscotto> righe) {
        public Gruppo {
            Objects.requireNonNull(chiave, "chiave");
            righe = List.copyOf(righe);
        }

        /** Righe da caricare: i totali del gruppo contano solo queste, non quelle gia' in coda in un Viaggio. */
        public List<RigaCruscotto> daCaricare() {
            return righe.stream().filter(r -> !r.isInCoda()).toList();
        }

        public List<RigaCruscotto> inCoda() {
            return righe.stream().filter(RigaCruscotto::isInCoda).toList();
        }

        public BigDecimal quantitaTotale() {
            return daCaricare().stream().map(RigaCruscotto::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        /** Kg delle righe in coda, mostrati a parte ("in coda"). */
        public BigDecimal quantitaInCoda() {
            return inCoda().stream().map(RigaCruscotto::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        /** Peso lordo stimato del gruppo; vuoto se manca la stima di almeno una riga. */
        public java.util.Optional<BigDecimal> pesoLordoStimatoKg() {
            BigDecimal totale = BigDecimal.ZERO;
            for (RigaCruscotto r : daCaricare()) {
                java.util.Optional<BigDecimal> p = r.pesoLordoStimatoKg();
                if (p.isEmpty()) {
                    return java.util.Optional.empty();
                }
                totale = totale.add(p.get());
            }
            return java.util.Optional.of(totale);
        }

        /** Pallet stimati del gruppo (le righe senza stima non contano). */
        public int pallet() {
            return daCaricare().stream().mapToInt(r -> r.pallet().orElse(0)).sum();
        }

        /** Righe del gruppo non coperte da una sola partita (attenzione o scoperte). */
        public long righeNonCoperte() {
            return daCaricare().stream().filter(r -> r.esito() != EsitoCopertura.COPERTA).count();
        }
    }

    private static final Comparator<RigaCruscotto> ORDINE_RIGHE = Comparator
            .comparing((RigaCruscotto r) -> r.schedulazione().dataConsegna(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(r -> r.schedulazione().riferimento().toString());

    private Aggregazioni() {
    }

    /** Un gruppo per destinatario merce. */
    public static List<Gruppo> perDestinatario(List<RigaCruscotto> righe) {
        return per(righe, r -> "Destinatario " + vuoto(r.schedulazione().destinatario()));
    }

    /** Un gruppo per destinatario e data di consegna. */
    public static List<Gruppo> perDestinatarioEData(List<RigaCruscotto> righe) {
        return per(righe, r -> "Destinatario " + vuoto(r.schedulazione().destinatario())
                + " del " + data(r.schedulazione().dataConsegna()));
    }

    /** Un gruppo per itinerario (groupage su un percorso). */
    public static List<Gruppo> perItinerario(List<RigaCruscotto> righe) {
        return per(righe, r -> "Itinerario " + vuoto(r.schedulazione().itinerario()));
    }

    /** Un gruppo per zona di trasporto del destinatario. */
    public static List<Gruppo> perZona(List<RigaCruscotto> righe) {
        return per(righe, r -> "Zona " + vuoto(r.schedulazione().zona()));
    }

    /**
     * Un gruppo per zona di trasporto e data di consegna: il groupage tipico, un camion per zona e per giorno.
     * La data e' quella di consegna richiesta, non quella di carico: per le zone lontane il camion parte prima.
     */
    public static List<Gruppo> perZonaEData(List<RigaCruscotto> righe) {
        return per(righe, r -> "Zona " + vuoto(r.schedulazione().zona()) + " del " + data(r.schedulazione().dataConsegna()));
    }

    static List<Gruppo> per(List<RigaCruscotto> righe, Function<RigaCruscotto, String> chiave) {
        Map<String, List<RigaCruscotto>> mappa = new LinkedHashMap<>();
        righe.stream().sorted(ORDINE_RIGHE).forEach(r -> mappa.computeIfAbsent(chiave.apply(r), k -> new ArrayList<>()).add(r));
        List<Gruppo> gruppi = new ArrayList<>();
        mappa.forEach((k, v) -> gruppi.add(new Gruppo(k, v)));
        gruppi.sort(Comparator.comparing((Gruppo g) -> g.righe().get(0).schedulazione().dataConsegna(),
                Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(Gruppo::chiave));
        return gruppi;
    }

    private static String vuoto(String s) {
        return s == null || s.isBlank() ? "(non indicato)" : s;
    }

    private static String data(LocalDate d) {
        return d == null ? "(senza data)" : d.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
    }
}
