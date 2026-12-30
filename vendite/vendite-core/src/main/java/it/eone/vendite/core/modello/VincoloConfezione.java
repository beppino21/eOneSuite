package it.eone.vendite.core.modello;

/**
 * Come si arrotonda la quantita' richiesta: per eccesso a colli interi (default), a supporti interi, oppure per
 * niente. Il motore prezzi lo legge (addebiti per colli o supporti parziali, nel verticale).
 */
public enum VincoloConfezione {
    COLLI_INTERI,
    SUPPORTI_INTERI,
    LIBERO
}
