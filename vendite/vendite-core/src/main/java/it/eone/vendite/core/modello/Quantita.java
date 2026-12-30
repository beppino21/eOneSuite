package it.eone.vendite.core.modello;

import java.math.BigDecimal;

/**
 * Quantita' confezionata di una riga, in tutte le unita'.
 *
 * @param quantita quella ordinata nell'ERP, nell'unita' di base
 * @param colli    null se la confezione non e' nota (solo con vincolo LIBERO)
 * @param supporti null se la confezione non ha supporto o non e' nota; puo' avere decimali (supporto parziale)
 */
public record Quantita(BigDecimal quantita, BigDecimal colli, BigDecimal supporti) {
}
