package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.List;

/**
 * Dati del camion registrati al carico (prima in testata BPM, ora sul Viaggio).
 */
public record DatiCamion(String targa, String targaRimorchio, String container, List<String> sigilli,
                         BigDecimal pesoVgmKg, String paeseTarga) {

    public static final DatiCamion VUOTI = new DatiCamion(null, null, null, List.of(), null, null);

    public DatiCamion {
        sigilli = sigilli == null ? List.of() : List.copyOf(sigilli);
        paeseTarga = paeseTarga == null || paeseTarga.isBlank() ? null : paeseTarga.trim().toUpperCase(java.util.Locale.ROOT);
    }

    /** Senza paese della targa (16/12: il paese va sul FO con la targa; vuoto = quello predefinito). */
    public DatiCamion(String targa, String targaRimorchio, String container, List<String> sigilli, BigDecimal pesoVgmKg) {
        this(targa, targaRimorchio, container, sigilli, pesoVgmKg, null);
    }
}
