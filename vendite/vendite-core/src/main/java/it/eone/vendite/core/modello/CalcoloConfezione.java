package it.eone.vendite.core.modello;

import it.eone.vendite.core.VenditeException;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Dalla quantita' richiesta alla quantita' confezionata (Vendite - Impostazione, cap. 5).
 *
 * <ul>
 *   <li>La quantita' non scende mai sotto la richiesta: si arrotonda sempre per eccesso.</li>
 *   <li>Si calcola <b>sempre dalla richiesta</b>, mai da una confezionata precedente: piu' cambi di confezione non
 *       fanno crescere la quantita' un passo alla volta.</li>
 *   <li>Senza confezione nota si accetta solo il vincolo LIBERO.</li>
 * </ul>
 */
public final class CalcoloConfezione {

    /** Decimali delle quantita' (come nell'ERP). */
    public static final int SCALA_QUANTITA = 3;

    /** Decimali di colli e supporti parziali mostrati all'utente. */
    public static final int SCALA_PARZIALI = 3;

    private static final MathContext PRECISIONE = MathContext.DECIMAL128;

    private CalcoloConfezione() {
    }

    public static Quantita confeziona(BigDecimal richiesta, Confezione confezione, VincoloConfezione vincolo) {
        Objects.requireNonNull(richiesta, "richiesta");
        Objects.requireNonNull(vincolo, "vincolo");
        if (richiesta.signum() <= 0) throw new VenditeException("La quantita' richiesta deve essere maggiore di zero");
        if (confezione == null) {
            if (vincolo != VincoloConfezione.LIBERO) {
                throw new VenditeException("Confezione non nota: non si puo' arrotondare a colli o supporti interi");
            }
            return new Quantita(richiesta, null, null);
        }
        return switch (vincolo) {
            case LIBERO -> new Quantita(richiesta, parziale(richiesta, confezione.quantitaPerCollo()),
                    confezione.haSupporto() ? parziale(richiesta, confezione.quantitaPerSupporto()) : null);
            case COLLI_INTERI -> {
                BigDecimal colli = perEccesso(richiesta, confezione.quantitaPerCollo());
                yield new Quantita(colli.multiply(confezione.quantitaPerCollo()), colli,
                        confezione.haSupporto() ? parziale(colli, BigDecimal.valueOf(confezione.colliPerSupporto())) : null);
            }
            case SUPPORTI_INTERI -> {
                if (!confezione.haSupporto()) {
                    throw new VenditeException("Supporti interi richiesti ma la confezione non ha supporto (colli sfusi)");
                }
                BigDecimal supporti = perEccesso(richiesta, confezione.quantitaPerSupporto());
                BigDecimal colli = supporti.multiply(BigDecimal.valueOf(confezione.colliPerSupporto()));
                yield new Quantita(colli.multiply(confezione.quantitaPerCollo()), colli, supporti);
            }
        };
    }

    /** Numero intero di contenitori necessario per contenere la quantita', per eccesso. */
    static BigDecimal perEccesso(BigDecimal quantita, BigDecimal perContenitore) {
        return quantita.divide(perContenitore, PRECISIONE).setScale(0, RoundingMode.CEILING);
    }

    static BigDecimal parziale(BigDecimal quantita, BigDecimal perContenitore) {
        return quantita.divide(perContenitore, PRECISIONE).setScale(SCALA_PARZIALI, RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }
}
