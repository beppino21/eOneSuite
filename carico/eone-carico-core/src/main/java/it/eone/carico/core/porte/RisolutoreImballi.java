package it.eone.carico.core.porte;

import it.eone.carico.core.modello.EsitoImballo;

/**
 * Adattatore: da Cliente + Materiale all'imballo da usare per la stima di pallet e pesi.
 *
 * <p>Contratto: l'implementazione NON deve ricadere su dati "di ripiego" non affidabili
 * (es. unita' di misura del materiale in MARM). Se l'imballo non e' definito restituisce
 * {@link EsitoImballo.Mancante}: un dato mancante si vede e si corregge, uno sbagliato ma credibile no.</p>
 */
public interface RisolutoreImballi {

    EsitoImballo risolvi(String societa, String cliente, String materiale);
}
