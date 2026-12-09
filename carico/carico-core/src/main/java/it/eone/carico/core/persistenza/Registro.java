package it.eone.carico.core.persistenza;

/**
 * Registro delle operazioni (tabella carico_core.registro): chi ha fatto cosa su un Viaggio, da dove.
 * Per carico_app solo inserimento: quello che e' scritto non si cambia.
 */
public interface Registro {

    /** Da dove arriva l'operazione (vincolo registro_origine_ck). */
    enum Origine { UI, WMS, SISTEMA }

    void annota(String societa, Long idViaggio, Long idBpm, String operazione, String dettaglio,
                String utente, Origine origine);

    /** Per i test e per chi non vuole il registro: non annota nulla. */
    Registro NESSUNO = (societa, idViaggio, idBpm, operazione, dettaglio, utente, origine) -> { };
}
