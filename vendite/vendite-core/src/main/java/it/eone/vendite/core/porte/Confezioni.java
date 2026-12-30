package it.eone.vendite.core.porte;

import it.eone.vendite.core.modello.Confezione;
import it.eone.vendite.core.modello.Materiale;

import java.util.Optional;

/**
 * Rapporti di confezione di un materiale per un cliente. Standard: dall'anagrafica imballi comune
 * ({@link it.eone.vendite.core.standard.ConfezioniDaAnagrafica}, S20). Il verticale eTile la sostituisce con una che
 * legge la partita o i default del materiale.
 */
public interface Confezioni {
    Optional<Confezione> confezione(String societa, String cliente, Materiale materiale);
}
