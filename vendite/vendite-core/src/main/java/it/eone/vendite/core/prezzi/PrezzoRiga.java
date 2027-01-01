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

    /**
     * Importo della riga calcolato come l'ERP (spike 4, ordine 726): ogni componente si applica al valore della
     * riga e si arrotonda a {@value #SCALA_IMPORTO} decimali prima del successivo. Il prezzo base e gli importi per
     * unita' si moltiplicano per la quantita'; le percentuali agiscono sul valore raggiunto fin li' (cascata).
     * Moltiplicare il netto unitario per la quantita' darebbe differenze di un centesimo rispetto all'ERP
     * (12,50 -10% -5% +0,30 per 1234 kg: 13.558,57 nell'ERP, 1234 x 10,9875 = 13.558,58).
     */
    public BigDecimal importo(BigDecimal quantita) {
        Objects.requireNonNull(quantita, "quantita");
        BigDecimal valore = BigDecimal.ZERO.setScale(SCALA_IMPORTO);
        for (ComponentePrezzo c : componenti) {
            BigDecimal effetto = switch (c.tipo()) {
                case PREZZO, IMPORTO -> c.valore().multiply(quantita);
                case PERCENTUALE -> valore.multiply(c.valore()).movePointLeft(2);
            };
            valore = valore.add(effetto.setScale(SCALA_IMPORTO, RoundingMode.HALF_UP));
        }
        return valore;
    }
}
