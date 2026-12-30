package it.eone.vendite.core.modello;

import it.eone.vendite.core.VenditeException;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Rapporti di confezione di un materiale: quanta merce sta in un collo e quanti colli su un supporto.
 *
 * <p>La quantita' per collo e' sempre nell'<b>unita' di base del materiale</b> (S22): kg per un granulo, m2 per una
 * scatola di piastrelle, metri lineari per un battiscopa. Nello standard i rapporti vengono dalla regola imballo
 * comune (S20); nel verticale possono venire dalla partita.</p>
 *
 * @param colliPerSupporto null = colli sfusi, senza supporto
 */
public record Confezione(BigDecimal quantitaPerCollo, Integer colliPerSupporto) {

    public Confezione {
        Objects.requireNonNull(quantitaPerCollo, "quantitaPerCollo");
        if (quantitaPerCollo.signum() <= 0) throw new VenditeException("La quantita' per collo deve essere maggiore di zero");
        if (colliPerSupporto != null && colliPerSupporto <= 0) {
            throw new VenditeException("I colli per supporto devono essere maggiori di zero");
        }
    }

    public boolean haSupporto() {
        return colliPerSupporto != null;
    }

    /** Quantita' nell'unita' di base contenuta in un supporto pieno. */
    public BigDecimal quantitaPerSupporto() {
        if (!haSupporto()) throw new VenditeException("Confezione senza supporto: colli sfusi");
        return quantitaPerCollo.multiply(BigDecimal.valueOf(colliPerSupporto));
    }

    /** Converte nell'unita' di base una quantita' scritta in colli o supporti. */
    public BigDecimal inUnitaBase(UnitaInserimento unita, BigDecimal quantita) {
        return switch (unita) {
            case BASE -> quantita;
            case COLLO -> quantita.multiply(quantitaPerCollo);
            case SUPPORTO -> quantita.multiply(quantitaPerSupporto());
        };
    }
}
