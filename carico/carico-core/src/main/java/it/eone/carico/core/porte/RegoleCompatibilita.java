package it.eone.carico.core.porte;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;

import java.util.List;

/**
 * Adattatore: regole su cosa puo' stare nello stesso BPM o nello stesso Viaggio.
 * Ogni metodo restituisce i motivi di incompatibilita'; lista vuota = ammesso.
 *
 * <p>Esempi: un destinatario per BPM (Lamplast); tono e calibro coerenti, sequenza di scarico (ceramiche).</p>
 */
public interface RegoleCompatibilita {

    List<String> verificaRigaNelBpm(Bpm bpm, SchedulazioneAperta schedulazione);

    List<String> verificaBpmNelViaggio(Viaggio viaggio, Bpm bpm);
}
