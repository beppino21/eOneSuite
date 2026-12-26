package it.eone.carico.core.modello;

import java.util.Objects;

/**
 * Un vettore del carico (12/12): un fornitore di SAP abilitato a fare da vettore. L'anagrafica resta in SAP;
 * qui solo l'abilitazione, il nome letto all'abilitazione (promemoria) e una nota nostra.
 */
public record AnagraficaVettore(String fornitore, String nome, String nota, boolean attivo,
                                java.time.LocalTime oraCarico, Integer oreFinestra) {
    public AnagraficaVettore {
        Objects.requireNonNull(fornitore, "fornitore");
        if (oreFinestra != null && (oreFinestra < 1 || oreFinestra > 24)) {
            throw new TransizioneNonAmmessa("Ampiezza della finestra di carico: da 1 a 24 ore");
        }
    }

    /** Senza finestra propria: valgono quelle del file. */
    public AnagraficaVettore(String fornitore, String nome, String nota, boolean attivo) {
        this(fornitore, nome, nota, attivo, null, null);
    }

    /** Stessa anagrafica con un altro nome, nota e stato; la finestra resta (26/12). */
    public AnagraficaVettore con(String nome, String nota, boolean attivo) {
        return new AnagraficaVettore(fornitore, nome, nota, attivo, oraCarico, oreFinestra);
    }

    /** "1000123 – Trasporti Rossi Srl" */
    public String descrizione() {
        return fornitore + (nome == null || nome.isBlank() ? "" : " – " + nome);
    }
}
