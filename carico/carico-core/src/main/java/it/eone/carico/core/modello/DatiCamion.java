package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.List;

/**
 * Dati del camion registrati al carico (prima in testata BPM, ora sul Viaggio).
 */
public record DatiCamion(String targa, String targaRimorchio, String container, List<String> sigilli,
                         BigDecimal pesoVgmKg) {

    public static final DatiCamion VUOTI = new DatiCamion(null, null, null, List.of(), null);

    public DatiCamion {
        sigilli = sigilli == null ? List.of() : List.copyOf(sigilli);
    }
}
