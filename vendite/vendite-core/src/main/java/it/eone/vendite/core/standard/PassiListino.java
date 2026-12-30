package it.eone.vendite.core.standard;

import it.eone.vendite.core.prezzi.ContestoPrezzo;
import it.eone.vendite.core.prezzi.Listini;
import it.eone.vendite.core.prezzi.MotorePrezzi;
import it.eone.vendite.core.prezzi.PassoPrezzo;

import java.util.List;
import java.util.Objects;

/**
 * Passi del listino di riferimento dello standard (S13: lo standard e' funzionante da solo): prezzo base e sconti in
 * cascata. Codici dei componenti: {@value #BASE} e i codici degli sconti del listino.
 */
public final class PassiListino {

    public static final String BASE = "BASE";

    private PassiListino() {
    }

    /** Motore con i soli passi standard. */
    public static MotorePrezzi motore(Listini listini) {
        return new MotorePrezzi(List.of(prezzoBase(listini), scontiInCascata(listini)));
    }

    public static PassoPrezzo prezzoBase(Listini listini) {
        Objects.requireNonNull(listini, "listini");
        return (ContestoPrezzo c) -> listini.prezzoBase(c.societa(), c.materiale().codice(), c.valuta(), c.data())
                .ifPresent(p -> c.prezzo(BASE, p, "Prezzo di listino"));
    }

    public static PassoPrezzo scontiInCascata(Listini listini) {
        Objects.requireNonNull(listini, "listini");
        return (ContestoPrezzo c) -> {
            if (!c.haPrezzo()) return;
            for (Listini.Sconto s : listini.sconti(c.societa(), c.cliente(), c.materiale().codice(), c.data())) {
                c.percentuale(s.codice(), s.percentuale().negate(), s.descrizione());
            }
        };
    }
}
