package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Imballo risolto per una coppia Cliente + Materiale (o solo Materiale).
 *
 * @param codice             codice imballo (es. sacco, fusto, big bag)
 * @param quantitaPerImballo quantita' di prodotto in un imballo, nell'unita' di vendita della riga
 * @param imballiPerPallet   numero di imballi su un pallet
 * @param tipoPallet         tipo di pallet (es. EPL)
 * @param taraImballoKg      tara del singolo imballo in kg; null se non nota
 * @param taraPalletKg       tara del pallet vuoto in kg; null se non nota
 * @param collo              componente collo (es. ZIMBAL_1 di Lamplast); null se non distinto dal codice
 */
public record Imballo(
        String codice,
        BigDecimal quantitaPerImballo,
        int imballiPerPallet,
        String tipoPallet,
        BigDecimal taraImballoKg,
        BigDecimal taraPalletKg,
        String collo) {

    public Imballo {
        Objects.requireNonNull(codice, "codice");
        Objects.requireNonNull(quantitaPerImballo, "quantitaPerImballo");
        if (quantitaPerImballo.signum() <= 0) {
            throw new IllegalArgumentException("quantitaPerImballo deve essere > 0");
        }
        if (imballiPerPallet <= 0) {
            throw new IllegalArgumentException("imballiPerPallet deve essere > 0");
        }
    }

    /** Senza il componente collo distinto (imballi letti da un BPM salvato, test). */
    public Imballo(String codice, BigDecimal quantitaPerImballo, int imballiPerPallet, String tipoPallet,
                   BigDecimal taraImballoKg, BigDecimal taraPalletKg) {
        this(codice, quantitaPerImballo, imballiPerPallet, tipoPallet, taraImballoKg, taraPalletKg, null);
    }

    /** Vero se le tare sono note e il peso lordo stimato si puo' calcolare. */
    public boolean tareNote() {
        return taraImballoKg != null && taraPalletKg != null;
    }
}
