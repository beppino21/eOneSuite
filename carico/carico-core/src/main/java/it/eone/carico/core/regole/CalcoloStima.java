package it.eone.carico.core.regole;

import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.StimaCarico;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Stima di imballi, pallet e pesi di una riga a partire dall'imballo risolto.
 *
 * <p>Ipotesi: la quantita' della riga e' gia' in kg di prodotto (unita' di vendita KG, come Lamplast).
 * Per unita' diverse (es. m2 nelle ceramiche) serve una conversione a monte: in quel caso
 * si sostituisce questa classe con una specifica del verticale.</p>
 */
public class CalcoloStima {

    private static final int SCALA = 3;

    public StimaCarico stima(Imballo imballo, BigDecimal quantitaKg) {
        int imballi = arrotondaSu(quantitaKg.divide(imballo.quantitaPerImballo(), 6, RoundingMode.HALF_UP));
        int pallet = imballo.sfuso() ? 0 : (imballi + imballo.imballiPerPallet() - 1) / imballo.imballiPerPallet();
        BigDecimal netto = quantitaKg.setScale(SCALA, RoundingMode.HALF_UP);

        Optional<BigDecimal> lordo = Optional.empty();
        if (imballo.tareNote()) {
            BigDecimal tare = imballo.taraImballoKg().multiply(BigDecimal.valueOf(imballi))
                    .add(pallet == 0 ? BigDecimal.ZERO : imballo.taraPalletKg().multiply(BigDecimal.valueOf(pallet)));
            lordo = Optional.of(netto.add(tare).setScale(SCALA, RoundingMode.HALF_UP));
        }
        return new StimaCarico(imballi, pallet, netto, lordo);
    }

    private static int arrotondaSu(BigDecimal valore) {
        return valore.setScale(0, RoundingMode.CEILING).intValueExact();
    }
}
