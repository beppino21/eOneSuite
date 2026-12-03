package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.Viaggio;

import java.util.List;
import java.util.Optional;

/**
 * Persistenza dei Viaggi con i loro BPM, righe, partite e colli.
 */
public interface ViaggioRepository {

    /** Inserisce o aggiorna il Viaggio e tutto il suo contenuto; assegna gli id mancanti. */
    void salva(Viaggio viaggio);

    Optional<Viaggio> trova(String societa, long idViaggio);

    List<Viaggio> perStato(String societa, StatoCarico stato);
}
