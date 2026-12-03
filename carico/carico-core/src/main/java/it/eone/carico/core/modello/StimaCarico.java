package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Stima di imballi, pallet e pesi di una riga, calcolata dagli imballi (non da MARM).
 *
 * @param imballi       numero di imballi (arrotondato per eccesso)
 * @param pallet        numero di pallet (arrotondato per eccesso)
 * @param pesoNettoKg   peso netto stimato in kg
 * @param pesoLordoKg   peso lordo stimato in kg; vuoto se le tare non sono note
 */
public record StimaCarico(int imballi, int pallet, BigDecimal pesoNettoKg, Optional<BigDecimal> pesoLordoKg) {

    public static final StimaCarico VUOTA = new StimaCarico(0, 0, BigDecimal.ZERO, Optional.of(BigDecimal.ZERO));

    /** Somma due stime; il lordo resta valorizzato solo se lo e' in entrambe. */
    public StimaCarico piu(StimaCarico altra) {
        Optional<BigDecimal> lordo = pesoLordoKg.isPresent() && altra.pesoLordoKg.isPresent()
                ? Optional.of(pesoLordoKg.get().add(altra.pesoLordoKg.get()))
                : Optional.empty();
        return new StimaCarico(imballi + altra.imballi, pallet + altra.pallet,
                pesoNettoKg.add(altra.pesoNettoKg), lordo);
    }
}
