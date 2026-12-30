package it.eone.vendite.core.prezzi;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Un pezzo della derivazione del prezzo. Il codice e' quello del motore (es. BASE, SCONTO_CLIENTE): la porta verso
 * l'ERP lo traduce in un tipo condizione con la mappatura dell'installazione (S18). Il modulo non conosce i codici
 * condizione dell'ERP.
 *
 * @param valore          prezzo, percentuale o importo, come indicato dal tipo
 * @param effettoUnitario di quanto cambia il prezzo per unita' di base
 */
public record ComponentePrezzo(String codice, TipoComponente tipo, BigDecimal valore, BigDecimal effettoUnitario,
                               String descrizione) {

    public ComponentePrezzo {
        Objects.requireNonNull(codice, "codice");
        Objects.requireNonNull(tipo, "tipo");
        Objects.requireNonNull(valore, "valore");
        Objects.requireNonNull(effettoUnitario, "effettoUnitario");
    }
}
