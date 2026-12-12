package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Un mezzo dell'anagrafica (12/12): tipo di camion con le sue capacita'. Il Viaggio ne copia codice, portata e posti
 * pallet ({@link Mezzo}), cosi' resta com'era anche se l'anagrafica cambia dopo.
 *
 * @param codice      codice del mezzo (es. BILICO, MOTRICE)
 * @param descrizione descrizione libera
 * @param portataKg   portata utile in kg (maggiore di zero)
 * @param postiPallet posti pallet (zero = non si controllano)
 * @param volumeM3    volume utile in m3; null se non noto (oggi non si controlla: manca il volume per imballo)
 * @param mezzoTm     mezzo di trasporto di SAP TM da usare nel Freight Order; null se non indicato
 * @param attivo      proposto nella scelta del mezzo del Viaggio
 */
public record AnagraficaMezzo(String codice, String descrizione, BigDecimal portataKg, int postiPallet,
                              BigDecimal volumeM3, String mezzoTm, boolean attivo) {
    public AnagraficaMezzo {
        Objects.requireNonNull(codice, "codice");
        Objects.requireNonNull(portataKg, "portataKg");
    }

    /** Quello che il Viaggio ne copia. */
    public Mezzo perViaggio() {
        return new Mezzo(codice, portataKg, postiPallet);
    }
}
