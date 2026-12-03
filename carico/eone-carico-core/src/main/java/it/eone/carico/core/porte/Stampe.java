package it.eone.carico.core.porte;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Viaggio;

/**
 * Adattatore per le stampe (layout per cliente). Ogni metodo restituisce un PDF.
 */
public interface Stampe {

    byte[] etichettePallet(Bpm bpm);

    byte[] buonoPrelievo(Bpm bpm);

    byte[] documentoCarico(Viaggio viaggio);
}
