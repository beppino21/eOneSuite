package it.eone.anagrafiche.imballi;

import java.util.List;

/** Esito della ricerca dell'imballo. Non c'e' un esito "di ripiego": senza regola o senza tara e' {@link Mancante}. */
public sealed interface Risoluzione {

    /**
     * La regola che ha deciso, con collo e supporto (null se sfusa) e le tare note.
     *
     * @param scartate regole piu' specifiche trovate ma non attive (per "Prova la risoluzione")
     */
    record Trovata(RegolaImballo regola, Collo collo, Supporto supporto, Livello livello, List<RegolaImballo> scartate)
            implements Risoluzione {
        public Trovata {
            scartate = scartate == null ? List.of() : List.copyOf(scartate);
        }
    }

    record Mancante(String motivo, RegolaImballo regola) implements Risoluzione {
        public Mancante(String motivo) {
            this(motivo, null);
        }
    }
}
