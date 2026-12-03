package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Partita assegnata a una riga del BPM (ex ZFCS_BPMN).
 */
public record PartitaBpm(String partita, BigDecimal quantita, boolean disponibileInStockE) {

    public PartitaBpm {
        Objects.requireNonNull(partita, "partita");
        Objects.requireNonNull(quantita, "quantita");
    }
}
