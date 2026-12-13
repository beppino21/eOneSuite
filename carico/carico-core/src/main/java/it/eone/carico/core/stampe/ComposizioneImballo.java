package it.eone.carico.core.stampe;

import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.regole.CalcoloStima;

import java.math.BigDecimal;
import java.util.List;

/**
 * Composizione di un imballo di eccezione ("Misto"), parte per parte: cosa il magazzino deve prendere. Colli e pallet
 * con lo stesso calcolo della stima della riga, cosi' i numeri del buono tornano con quelli a video.
 */
public final class ComposizioneImballo {

    /** Una parte: "2 × X5 da 500 = 1.000 kg, 1 pallet EPL". */
    public record Componente(String imballo, int colli, BigDecimal quantitaPerCollo, BigDecimal quantita,
                             int pallet, String tipoPallet) {
    }

    private static final CalcoloStima CALCOLO = new CalcoloStima();

    private ComposizioneImballo() {
    }

    /** Le parti di un'eccezione; vuota per un imballo normale (li' basta il codice). */
    public static List<Componente> di(EsitoImballo esito) {
        if (!(esito instanceof EsitoImballo.Eccezione e) || e.parti().size() < 2) {
            return List.of();
        }
        return e.parti().stream().map(p -> {
            StimaCarico s = CALCOLO.stima(p.imballo(), p.quantita());
            return new Componente(p.imballo().codice(), s.imballi(), p.imballo().quantitaPerImballo(), p.quantita(),
                    s.pallet(), p.imballo().tipoPallet());
        }).toList();
    }
}
