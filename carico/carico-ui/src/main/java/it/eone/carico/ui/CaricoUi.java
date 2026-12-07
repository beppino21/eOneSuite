package it.eone.carico.ui;

import it.eone.carico.core.servizi.GestioneViaggiService;

import java.util.Objects;

/**
 * Punto di aggancio tra le schermate del carico e la webapp del cliente.
 *
 * <p>Le schermate non costruiscono servizi: all'avvio la webapp (per Lamplast, il listener di avvio) chiama
 * {@link #installa} con la fonte dati del cruscotto e i valori predefiniti. Come {@code EwfApp.get()} in eWF.</p>
 *
 * <p>{@code verificaAccesso} e' il secondo livello di difesa (il primo e' system.xml, che avvia solo la pagina
 * principale): ogni schermata lo chiama nel costruttore e la webapp ci mette il suo controllo dell'utente
 * collegato, che deve lanciare {@link SecurityException} se nessuno e' entrato.</p>
 */
public final class CaricoUi {

    /** Configurazione delle schermate per l'installazione. */
    public record Installazione(FonteCruscotto fonte, GestioneViaggiService viaggi, String societa,
                                String stabilimentoPredefinito, Runnable verificaAccesso) {
        public Installazione {
            Objects.requireNonNull(fonte, "fonte");
            Objects.requireNonNull(viaggi, "viaggi");
            Objects.requireNonNull(societa, "societa");
            Objects.requireNonNull(verificaAccesso, "verificaAccesso");
        }
    }

    private static volatile Installazione installazione;

    private CaricoUi() {
    }

    public static void installa(Installazione i) {
        installazione = Objects.requireNonNull(i);
    }

    public static Installazione get() {
        Installazione i = installazione;
        if (i == null) {
            throw new IllegalStateException("Schermate del carico non installate: chiamare CaricoUi.installa all'avvio della webapp");
        }
        return i;
    }
}
