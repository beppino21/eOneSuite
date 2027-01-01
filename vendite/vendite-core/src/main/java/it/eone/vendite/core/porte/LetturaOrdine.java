package it.eone.vendite.core.porte;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Esito della lettura di un ordine dell'ERP per confrontarlo con la copia della suite (S16, S18). */
public sealed interface LetturaOrdine {

    /** Netto di ogni posizione come lo calcola l'ERP. */
    record Letto(List<PosizioneLetta> posizioni) implements LetturaOrdine {
        public Letto {
            posizioni = List.copyOf(posizioni);
        }
    }

    /** L'ordine non si e' potuto leggere (rete, ERP fermo): si riprova piu' tardi. */
    record NonLetto(String motivo) implements LetturaOrdine {}

    /**
     * @param numero numero di posizione, lo stesso della riga del carrello (10, 20...)
     * @param netto  valore netto della posizione nell'ERP
     */
    record PosizioneLetta(int numero, BigDecimal netto, String valuta) {
        public PosizioneLetta {
            Objects.requireNonNull(netto, "netto");
        }
    }
}
