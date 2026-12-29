package it.eone.anagrafiche.imballi;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Contenitore della merce: sacco, scatola, fusto, tanica, rotolo, big bag.
 *
 * @param taraKg tara del collo vuoto; null se non nota (le regole che lo usano danno "Mancante", mai una tara zero)
 */
public record Collo(String codice, String descrizione, BigDecimal taraKg, boolean attivo) {

    public Collo {
        codice = Codici.imballo(codice);
        Objects.requireNonNull(codice, "codice");
        if (codice.length() > 20) throw new ImballiException("Codice del collo troppo lungo (al massimo 20 caratteri)");
        descrizione = descrizione == null || descrizione.isBlank() ? null : descrizione.trim();
        if (taraKg != null && taraKg.signum() < 0) throw new ImballiException("La tara del collo non puo' essere negativa");
    }
}
