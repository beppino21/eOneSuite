package it.eone.carico.core.modello;

import java.util.Objects;

/**
 * Riferimento a una schedulazione d'ordine di vendita (posizione + schedulazione).
 * I numeri sono memorizzati senza zeri iniziali, come li restituiscono le API TM
 * (es. TranspBaseDocument = "623"); la conversione verso SAP e' compito del connettore.
 */
public record RiferimentoSchedulazione(String ordine, String posizione, String schedulazione) {

    public RiferimentoSchedulazione {
        Objects.requireNonNull(ordine, "ordine");
        Objects.requireNonNull(posizione, "posizione");
        Objects.requireNonNull(schedulazione, "schedulazione");
        ordine = senzaZeri(ordine);
        posizione = senzaZeri(posizione);
        schedulazione = senzaZeri(schedulazione);
    }

    private static String senzaZeri(String s) {
        String t = s.strip().replaceFirst("^0+(?!$)", "");
        return t.isEmpty() ? "0" : t;
    }

    @Override
    public String toString() {
        return ordine + "/" + posizione + "/" + schedulazione;
    }
}
