package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.Viaggio;

import java.math.BigDecimal;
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

    /** Cancella il Viaggio con BPM, righe, partite e colli. false se non c'era. */
    boolean elimina(String societa, long idViaggio);

    /**
     * Schedulazione gia' in un BPM di un Viaggio non ancora spedito, con la partita proposta (se c'e').
     * Una riga per partita; {@code partita} e {@code quantita} null se la riga non ha partite.
     */
    record Impegno(long idViaggio, RiferimentoSchedulazione schedulazione, String partita, BigDecimal quantita) {
    }

    /** Impegni dei Viaggi non ancora spediti (stato diverso da SPEDITO): il cruscotto li esclude e li toglie dallo stock E. */
    List<Impegno> impegniAperti(String societa);
}
