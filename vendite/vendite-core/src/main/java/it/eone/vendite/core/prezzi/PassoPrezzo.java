package it.eone.vendite.core.prezzi;

/**
 * Un passo del motore prezzi. Lo standard ha i passi del listino di riferimento (prezzo base, sconti in cascata);
 * il verticale aggiunge i suoi (es. addebito per scatole o pallet parziali, dimensioni ceramiche) e il cliente le
 * sue eccezioni, con la tecnica di R27.
 */
@FunctionalInterface
public interface PassoPrezzo {
    void applica(ContestoPrezzo contesto);
}
