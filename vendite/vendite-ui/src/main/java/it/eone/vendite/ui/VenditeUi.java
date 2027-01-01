package it.eone.vendite.ui;

import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.servizi.CarrelloService;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Punto di aggancio tra le pagine Vendite e la webapp, come {@code CaricoUi}: all'avvio la webapp chiama
 * {@link #installa}; le pagine non costruiscono servizi.
 *
 * <p>Societa' e valuta vengono dalla configurazione dell'installazione (S24: prima di {@code eone_org}).
 * {@code verificaAccesso} e' il secondo livello di difesa: ogni pagina lo chiama nel costruttore.</p>
 */
public final class VenditeUi {

    /**
     * @param erp       descrizione dell'ERP collegato, per la barra della pagina (es. "ERP finto", "S/4 TEST")
     * @param inviaOra  chiede allo scheduler di eseguire subito il job di invio
     */
    public record Installazione(CarrelloService carrelli, ArchivioVendite archivio, String societa, String valuta,
                                VincoloConfezione vincoloPredefinito, String erp, Runnable verificaAccesso,
                                Supplier<String> utenteCollegato, Runnable inviaOra) {
        public Installazione {
            Objects.requireNonNull(carrelli, "carrelli");
            Objects.requireNonNull(archivio, "archivio");
            Objects.requireNonNull(societa, "societa");
            Objects.requireNonNull(valuta, "valuta");
            Objects.requireNonNull(verificaAccesso, "verificaAccesso");
            vincoloPredefinito = vincoloPredefinito == null ? VincoloConfezione.COLLI_INTERI : vincoloPredefinito;
            erp = erp == null ? "" : erp;
            utenteCollegato = utenteCollegato == null ? () -> null : utenteCollegato;
            inviaOra = inviaOra == null ? () -> { } : inviaOra;
        }

        public String utente() {
            String u = utenteCollegato.get();
            return u == null || u.isBlank() ? "anonimo" : u;
        }
    }

    private static volatile Installazione installazione;

    private VenditeUi() {
    }

    public static void installa(Installazione i) {
        installazione = Objects.requireNonNull(i);
    }

    public static Installazione get() {
        Installazione i = installazione;
        if (i == null) {
            throw new IllegalStateException("Pagine Vendite non installate: chiamare VenditeUi.installa all'avvio della webapp");
        }
        return i;
    }
}
