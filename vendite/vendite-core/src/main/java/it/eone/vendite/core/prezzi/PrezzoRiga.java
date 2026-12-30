package it.eone.vendite.core.prezzi;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Prezzo di una riga con tutta la sua derivazione, che resta nella riga (Vendite - Impostazione, cap. 4).
 *
 * @param nettoUnitario per unita' di base, a {@link MotorePrezzi#SCALA_UNITARIO} decimali
 */
public record PrezzoRiga(List<ComponentePrezzo> componenti, BigDecimal nettoUnitario, String valuta) {

    /** Decimali dell'importo della riga. */
    public static final int SCALA_IMPORTO = 2;

    public PrezzoRiga {
        componenti = List.copyOf(componenti);
        Objects.requireNonNull(nettoUnitario, "nettoUnitario");
        Objects.requireNonNull(valuta, "valuta");
    }

    public BigDecimal importo(BigDecimal quantita) {
        return nettoUnitario.multiply(quantita).setScale(SCALA_IMPORTO, RoundingMode.HALF_UP);
    }
}
