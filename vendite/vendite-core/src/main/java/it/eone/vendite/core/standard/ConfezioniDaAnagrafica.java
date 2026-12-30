package it.eone.vendite.core.standard;

import it.eone.anagrafiche.imballi.ImballiService;
import it.eone.anagrafiche.imballi.Risoluzione;
import it.eone.vendite.core.modello.Confezione;
import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.porte.Confezioni;

import java.util.Objects;
import java.util.Optional;

/**
 * Confezioni dello standard: dalla regola imballo dell'anagrafica comune (S20), la stessa che usa il carico. La
 * quantita' per collo della regola e' nell'unita' di base del materiale (S22). Senza regola, o con una regola che non
 * risolve (collo disattivato, tara mancante), la confezione non e' nota.
 */
public final class ConfezioniDaAnagrafica implements Confezioni {

    private final ImballiService imballi;

    public ConfezioniDaAnagrafica(ImballiService imballi) {
        this.imballi = Objects.requireNonNull(imballi, "imballi");
    }

    @Override
    public Optional<Confezione> confezione(String societa, String cliente, Materiale materiale) {
        Risoluzione r = imballi.risolvi(societa, cliente, materiale.codice(), materiale.gruppoMerci());
        if (r instanceof Risoluzione.Trovata t) {
            return Optional.of(new Confezione(t.regola().quantitaPerCollo(), t.regola().colliPerSupporto()));
        }
        return Optional.empty();
    }
}
