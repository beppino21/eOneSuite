package it.eone.anagrafiche.imballi;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Bancale o altro supporto su cui si mettono i colli. Le dimensioni sono facoltative: serviranno per i metri lineari
 * del camion.
 */
public record Supporto(String codice, String descrizione, BigDecimal taraKg, Integer lunghezzaCm, Integer larghezzaCm,
                       Integer altezzaMaxCm, boolean attivo) {

    public Supporto {
        codice = Codici.imballo(codice);
        Objects.requireNonNull(codice, "codice");
        if (codice.length() > 20) throw new ImballiException("Codice del supporto troppo lungo (al massimo 20 caratteri)");
        descrizione = descrizione == null || descrizione.isBlank() ? null : descrizione.trim();
        if (taraKg != null && taraKg.signum() < 0) throw new ImballiException("La tara del supporto non puo' essere negativa");
        for (Integer d : new Integer[]{lunghezzaCm, larghezzaCm, altezzaMaxCm}) {
            if (d != null && d <= 0) throw new ImballiException("Le dimensioni del supporto devono essere maggiori di zero");
        }
    }

    public Supporto(String codice, String descrizione, BigDecimal taraKg, boolean attivo) {
        this(codice, descrizione, taraKg, null, null, null, attivo);
    }
}
