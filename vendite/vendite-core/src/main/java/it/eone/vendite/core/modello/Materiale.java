package it.eone.vendite.core.modello;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Materiale come lo legge la suite dall'ERP (S12: i dati che l'ERP ha restano nell'ERP).
 *
 * @param pesoNettoKgPerUnitaBase peso netto per unita' di base; null se non noto. Nel verticale la partita puo'
 *                                sostituirlo ("densita'" al versamento).
 */
public record Materiale(String codice, String descrizione, String unitaBase, String gruppoMerci,
                        BigDecimal pesoNettoKgPerUnitaBase) {

    public Materiale {
        Objects.requireNonNull(codice, "codice");
        Objects.requireNonNull(unitaBase, "unitaBase");
    }
}
