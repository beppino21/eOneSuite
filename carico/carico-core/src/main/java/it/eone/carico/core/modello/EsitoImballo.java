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

    /**
     * Imballo cambiato a mano per la schedulazione (12/12): una o piu' parti, ognuna con il suo imballo e la sua
     * quantita'. La somma delle quantita' e' la quantita' della schedulazione.
     */
    record Eccezione(java.util.List<Parte> parti) implements EsitoImballo {
        public Eccezione {
            Objects.requireNonNull(parti, "parti");
            if (parti.isEmpty()) {
                throw new IllegalArgumentException("Un'eccezione d'imballo ha almeno una parte");
            }
            parti = java.util.List.copyOf(parti);
        }

        /** Codice dell'imballo se e' uno solo, altrimenti "Misto". */
        public String codice() {
            return parti.size() == 1 ? parti.get(0).imballo().codice() : "Misto";
        }

        public java.math.BigDecimal quantita() {
            return parti.stream().map(Parte::quantita).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        }
    }

    /** Una parte di un'eccezione: questo imballo per questa quantita'. */
    record Parte(Imballo imballo, java.math.BigDecimal quantita) {
        public Parte {
            Objects.requireNonNull(imballo, "imballo");
            Objects.requireNonNull(quantita, "quantita");
        }
    }
}
