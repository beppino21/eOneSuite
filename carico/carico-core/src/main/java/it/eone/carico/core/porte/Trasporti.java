package it.eone.carico.core.porte;

import it.eone.carico.core.modello.Viaggio;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Adattatore opzionale per percorso e costo del trasporto (SAP TM, tariffe interne, ...).
 * Se il cliente non lo usa si configura {@link #NESSUNO}.
 */
public interface Trasporti {

    /** Costo del trasporto con valuta. */
    record Costo(BigDecimal importo, String valuta) {
    }

    /**
     * Crea (o aggiorna) l'ordine di trasporto del Viaggio con i pesi stimati.
     * Restituisce l'identificativo esterno (es. UUID del Freight Order), se creato.
     */
    Optional<String> creaOrdineTrasporto(Viaggio viaggio);

    /** Aggiorna i pesi effettivi alla chiusura del camion. */
    void aggiornaPesiEffettivi(Viaggio viaggio);

    /** Calcola il costo del trasporto; vuoto se non calcolabile (es. tariffa mancante). */
    Optional<Costo> calcolaCosto(Viaggio viaggio);

    /** Implementazione nulla: nessuna integrazione trasporti. */
    Trasporti NESSUNO = new Trasporti() {
        @Override
        public Optional<String> creaOrdineTrasporto(Viaggio viaggio) {
            return Optional.empty();
        }

        @Override
        public void aggiornaPesiEffettivi(Viaggio viaggio) {
            // nessuna integrazione
        }

        @Override
        public Optional<Costo> calcolaCosto(Viaggio viaggio) {
            return Optional.empty();
        }
    };
}
