package it.eone.carico.core.regole;

import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.Viaggio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Saturazione del mezzo rispetto al carico stimato del Viaggio.
 */
public class CalcoloSaturazione {

    /**
     * @param pesoLordoKg     peso lordo stimato; vuoto se qualche riga non ha le tare
     * @param pallet          pallet stimati
     * @param residuoKg       portata residua; vuoto se il peso non e' calcolabile
     * @param postiResidui    posti pallet residui
     * @param percentualePeso saturazione a peso (0-100+); vuota se il peso non e' calcolabile
     */
    public record Saturazione(Optional<BigDecimal> pesoLordoKg, int pallet, Optional<BigDecimal> residuoKg,
                              int postiResidui, Optional<BigDecimal> percentualePeso) {

        public boolean superaPortata() {
            return residuoKg.map(r -> r.signum() < 0).orElse(false);
        }

        public boolean superaPosti() {
            return postiResidui < 0;
        }
    }

    public Saturazione calcola(Viaggio viaggio) {
        Mezzo mezzo = viaggio.mezzo().orElseThrow(() ->
                new IllegalStateException("Viaggio " + viaggio.id().orElse(null) + " senza mezzo"));
        StimaCarico stima = viaggio.stimaTotale();
        Optional<BigDecimal> residuo = stima.pesoLordoKg().map(mezzo.portataKg()::subtract);
        Optional<BigDecimal> perc = stima.pesoLordoKg().map(p -> mezzo.portataKg().signum() == 0
                ? BigDecimal.ZERO
                : p.multiply(BigDecimal.valueOf(100)).divide(mezzo.portataKg(), 1, RoundingMode.HALF_UP));
        return new Saturazione(stima.pesoLordoKg(), stima.pallet(), residuo,
                mezzo.postiPallet() - stima.pallet(), perc);
    }
}
