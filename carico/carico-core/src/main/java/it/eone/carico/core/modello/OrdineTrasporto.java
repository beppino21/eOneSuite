package it.eone.carico.core.modello;

import java.util.Objects;

/**
 * Ordine di trasporto (freight order di SAP TM) del Viaggio (15/12). Si crea a mano dalla pagina del Viaggio dopo
 * le consegne; serve al cliente per il calcolo dei costi di trasporto, non blocca la spedizione.
 *
 * @param numero numero del FO in SAP; null se {@link Esito#NON_PREVISTO}
 * @param uuid   chiave tecnica del FO (le API V4 lavorano per UUID); null se {@link Esito#NON_PREVISTO}
 * @param esito  dove si e' arrivati
 * @param nota   cosa manca o non torna ("tappe 2, 3 senza unita' di trasporto", "sequenza fermate diversa"), o null
 */
public record OrdineTrasporto(String numero, String uuid, Esito esito, String nota) {

    public enum Esito {
        /** Creato in SAP ma non completato (vettore, unita' di trasporto): si riprende ripremendo il pulsante. */
        IN_CORSO,
        /** Tutte le tappe con consegna sono nel FO. */
        COMPLETO,
        /** Nel FO solo le tappe con unita' di trasporto: le altre no (condizione di spedizione non TM). */
        PARZIALE,
        /** Nessuna consegna del Viaggio ha l'unita' di trasporto: il FO non serve. */
        NON_PREVISTO
    }

    public OrdineTrasporto {
        Objects.requireNonNull(esito);
        if (esito != Esito.NON_PREVISTO) {
            Objects.requireNonNull(numero, "numero del FO");
            Objects.requireNonNull(uuid, "UUID del FO");
        }
    }

    /** Il FO c'e' in SAP e va completato o e' fatto: "da creare" no. */
    public boolean esisteInSap() {
        return esito != Esito.NON_PREVISTO;
    }

    /** "6600000351", "6600000351 (parziale)", "6600000351 (incompleto)", "non previsto". */
    public String descrizione() {
        return switch (esito) {
            case COMPLETO -> numero;
            case PARZIALE -> numero + " (parziale)";
            case IN_CORSO -> numero + " (incompleto)";
            case NON_PREVISTO -> "non previsto";
        };
    }
}
