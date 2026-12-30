package it.eone.vendite.core.porte;

import it.eone.vendite.core.prezzi.ComponentePrezzo;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Ordine da creare nell'ERP, con vocabolario neutro (R14). Quantita' nell'unita' di base, prezzo con la sua
 * derivazione: come scriverlo (componenti o netto + testo) lo decide l'implementazione con la strategia
 * dell'installazione (S18).
 *
 * @param idEsterno id del carrello, chiave di idempotenza (S17)
 */
public record OrdineDaCreare(String idEsterno, String societa, String cliente, String valuta,
                             List<Posizione> posizioni) {

    public OrdineDaCreare {
        Objects.requireNonNull(idEsterno, "idEsterno");
        posizioni = List.copyOf(posizioni);
    }

    public record Posizione(int numero, String materiale, BigDecimal quantita, String unitaBase,
                            List<ComponentePrezzo> componenti, BigDecimal nettoUnitario) {
        public Posizione {
            componenti = List.copyOf(componenti);
        }
    }
}
