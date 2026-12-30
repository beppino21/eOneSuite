package it.eone.vendite.core.modello;

import it.eone.vendite.core.prezzi.PrezzoRiga;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Riga del carrello (Vendite - Impostazione, cap. 5).
 *
 * @param unitaInserita     e {@code quantitaInserita}: come l'ha scritta l'utente, per mostrargliela di nuovo
 * @param quantitaRichiesta convertita nell'unita' di base; non cambia
 * @param confezione        rapporti usati per il calcolo; null se non noti (solo vincolo LIBERO)
 * @param confezionata      quella ordinata nell'ERP, ricalcolata sempre dalla richiesta
 * @param pesoNettoKg       null se il peso del materiale non e' noto
 */
public record RigaCarrello(int numero, String materiale, String descrizione, String unitaBase,
                           UnitaInserimento unitaInserita, BigDecimal quantitaInserita, BigDecimal quantitaRichiesta,
                           VincoloConfezione vincolo, Confezione confezione, Quantita confezionata,
                           BigDecimal pesoNettoKg, PrezzoRiga prezzo) {

    public RigaCarrello {
        Objects.requireNonNull(materiale, "materiale");
        Objects.requireNonNull(unitaBase, "unitaBase");
        Objects.requireNonNull(unitaInserita, "unitaInserita");
        Objects.requireNonNull(quantitaInserita, "quantitaInserita");
        Objects.requireNonNull(quantitaRichiesta, "quantitaRichiesta");
        Objects.requireNonNull(vincolo, "vincolo");
        Objects.requireNonNull(confezionata, "confezionata");
        Objects.requireNonNull(prezzo, "prezzo");
    }

    public BigDecimal importo() {
        return prezzo.importo(confezionata.quantita());
    }
}
