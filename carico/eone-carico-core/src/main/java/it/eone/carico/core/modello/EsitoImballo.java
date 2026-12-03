package it.eone.carico.core.modello;

import java.util.Objects;

/**
 * Esito della risoluzione dell'imballo. Non esiste un esito "di ripiego":
 * se l'imballo non e' definito il risultato e' {@link Mancante} e la riga va in errore.
 */
public sealed interface EsitoImballo {

    /** Origine dell'imballo trovato. */
    enum Origine {
        /** Specifico per Cliente + Materiale. */
        SPECIFICO,
        /** Generale per il solo Materiale. */
        GENERALE
    }

    record Risolto(Imballo imballo, Origine origine) implements EsitoImballo {
        public Risolto {
            Objects.requireNonNull(imballo, "imballo");
            Objects.requireNonNull(origine, "origine");
        }
    }

    record Mancante(String motivo) implements EsitoImballo {
        public Mancante {
            Objects.requireNonNull(motivo, "motivo");
        }
    }
}
