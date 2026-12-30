package it.eone.vendite.connector.fake;

import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.porte.Materiali;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Materiali finti, uguali per tutte le societa'. {@link #esempio()} ne prepara alcuni per demo e test. */
public final class MaterialiFinti implements Materiali {

    private final Map<String, Materiale> materiali = new ConcurrentHashMap<>();

    public MaterialiFinti aggiungi(Materiale m) {
        materiali.put(m.codice(), m);
        return this;
    }

    @Override
    public Optional<Materiale> materiale(String societa, String codice) {
        return Optional.ofNullable(codice == null ? null : materiali.get(codice.trim().toUpperCase()));
    }

    /**
     * Materiali di esempio: una piastrella in m2 (20 kg/m2), un battiscopa in metri lineari, un granulo in kg, un
     * materiale senza peso.
     */
    public static MaterialiFinti esempio() {
        return new MaterialiFinti()
                .aggiungi(new Materiale("PIASTRELLA-60X60", "Gres porcellanato 60x60", "M2", "CERAMICA", new BigDecimal("20")))
                .aggiungi(new Materiale("BATTISCOPA-8X60", "Battiscopa 8x60", "M", "CERAMICA", new BigDecimal("0.9")))
                .aggiungi(new Materiale("GRANULO-PE", "Granulo di polietilene", "KG", "PLASTICA", BigDecimal.ONE))
                .aggiungi(new Materiale("CAMPIONARIO", "Campionario", "PZ", "VARIE", null));
    }
}
