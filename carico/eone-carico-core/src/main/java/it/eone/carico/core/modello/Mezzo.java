package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Tipo di mezzo con le sue capacita'.
 *
 * @param codice      codice automezzo
 * @param portataKg   portata utile in kg
 * @param postiPallet posti pallet disponibili
 */
public record Mezzo(String codice, BigDecimal portataKg, int postiPallet) {

    public Mezzo {
        Objects.requireNonNull(codice, "codice");
        Objects.requireNonNull(portataKg, "portataKg");
    }
}
