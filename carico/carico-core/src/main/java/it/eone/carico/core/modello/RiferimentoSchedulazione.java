package it.eone.carico.core.modello;

import java.util.Objects;

/**
 * Riferimento a una posizione d'ordine di vendita, con l'eventuale schedulazione.
 * I numeri sono memorizzati senza zeri iniziali, come li restituiscono le API TM
 * (es. TranspBaseDocument = "623"); la conversione verso SAP e' compito del connettore.
 *
 * <p>Dal 23/12 il modulo lavora per <b>posizione</b> (la posizione parte intera; le schedulazioni sono le date del
 * piano di produzione): le righe del cruscotto e dei BPM hanno schedulazione {@value #POSIZIONE}, la stessa
 * convenzione gia' usata per lo stock E. Un numero diverso da {@value #POSIZIONE} indica una singola schedulazione
 * (dettaglio in sola lettura, dati storici).</p>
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

    /** Schedulazione che indica la posizione intera. */
    public static final String POSIZIONE = "0";

    /** Riferimento alla posizione intera. */
    public static RiferimentoSchedulazione posizione(String ordine, String posizione) {
        return new RiferimentoSchedulazione(ordine, posizione, POSIZIONE);
    }

    /** Vero se il riferimento e' alla posizione intera, non a una schedulazione. */
    public boolean diPosizione() {
        return POSIZIONE.equals(schedulazione);
    }

    private static String senzaZeri(String s) {
        String t = s.strip().replaceFirst("^0+(?!$)", "");
        return t.isEmpty() ? "0" : t;
    }

    @Override
    public String toString() {
        return diPosizione() ? ordine + "/" + posizione : ordine + "/" + posizione + "/" + schedulazione;
    }
}
