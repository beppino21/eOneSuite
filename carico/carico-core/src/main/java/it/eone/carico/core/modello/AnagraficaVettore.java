package it.eone.carico.core.modello;

import java.util.Objects;

/**
 * Un vettore del carico (12/12): un fornitore di SAP abilitato a fare da vettore. L'anagrafica resta in SAP;
 * qui solo l'abilitazione, il nome letto all'abilitazione (promemoria) e una nota nostra.
 */
public record AnagraficaVettore(String fornitore, String nome, String nota, boolean attivo) {
    public AnagraficaVettore {
        Objects.requireNonNull(fornitore, "fornitore");
    }

    /** "1000123 – Trasporti Rossi Srl" */
    public String descrizione() {
        return fornitore + (nome == null || nome.isBlank() ? "" : " – " + nome);
    }
}
