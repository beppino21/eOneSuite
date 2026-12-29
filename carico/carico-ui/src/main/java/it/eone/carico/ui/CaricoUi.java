package it.eone.carico.ui;

import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.OperazioniCaricoService;
import java.util.function.Predicate;
import java.util.function.Supplier;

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

    /**
     * Configurazione delle schermate per l'installazione.
     *
     * @param operazioni          carico e spedizione (per il carico manuale); null se la webapp non li offre
     * @param caricoManuale       quali utenti possono prendere in mano il carico quando FCS non e' disponibile
     * @param utenteCollegato     login dell'utente della sessione, per il registro delle operazioni
     */
    public record Installazione(FonteCruscotto fonte, GestioneViaggiService viaggi, String societa,
                                String stabilimentoPredefinito, Runnable verificaAccesso,
                                OperazioniCaricoService operazioni, Predicate<String> caricoManuale,
                                Supplier<String> utenteCollegato, String linkConsegna,
                                Integer giorniPrima, Integer giorniDopo, Predicate<String> spedizioni) {
        public Installazione {
            Objects.requireNonNull(fonte, "fonte");
            Objects.requireNonNull(viaggi, "viaggi");
            Objects.requireNonNull(societa, "societa");
            Objects.requireNonNull(verificaAccesso, "verificaAccesso");
            caricoManuale = caricoManuale == null ? u -> false : caricoManuale;
            utenteCollegato = utenteCollegato == null ? () -> null : utenteCollegato;
            spedizioni = spedizioni == null ? u -> true : spedizioni;
        }

        /** Come sopra, senza restrizione per l'ufficio spedizioni (tutti possono cambiare l'imballo). */
        public Installazione(FonteCruscotto fonte, GestioneViaggiService viaggi, String societa,
                             String stabilimentoPredefinito, Runnable verificaAccesso, OperazioniCaricoService operazioni,
                             Predicate<String> caricoManuale, Supplier<String> utenteCollegato, String linkConsegna,
                             Integer giorniPrima, Integer giorniDopo) {
            this(fonte, viaggi, societa, stabilimentoPredefinito, verificaAccesso, operazioni, caricoManuale,
                    utenteCollegato, linkConsegna, giorniPrima, giorniDopo, null);
        }

        /** Vero se l'utente collegato e' dell'ufficio spedizioni (puo' cambiare l'imballo delle righe). */
        public boolean ufficioSpedizioni() {
            return spedizioni.test(utenteCollegato.get());
        }

        /** Senza carico manuale. */
        public Installazione(FonteCruscotto fonte, GestioneViaggiService viaggi, String societa,
                             String stabilimentoPredefinito, Runnable verificaAccesso) {
            this(fonte, viaggi, societa, stabilimentoPredefinito, verificaAccesso, null, null, null, null, null, null, null);
        }

        /**
         * Indirizzo della consegna nel Launchpad SAP, dal modello di configurazione ({consegna} sostituito);
         * null se non configurato.
         */
        public String linkConsegna(String consegna) {
            return linkConsegna == null || linkConsegna.isBlank() || consegna == null ? null
                    : linkConsegna.replace("{consegna}", java.net.URLEncoder.encode(consegna, java.nio.charset.StandardCharsets.UTF_8));
        }

        /**
         * Allinea il Viaggio a SAP (uscite merci registrate o consegne cancellate dal backoffice). Un errore di
         * collegamento non blocca la schermata: si lavora con quello che si sa e lo si dice.
         */
        public String allineaConSap(long idViaggio) {
            if (operazioni == null) return null;
            try {
                operazioni.allineaConSap(societa, idViaggio, utenteCollegato.get());
                return null;
            } catch (RuntimeException e) {
                return "Stato delle consegne in SAP non verificato: " + e.getMessage();
            }
        }

        /** Vero se l'utente collegato puo' condurre il carico a mano (e la webapp lo offre). */
        public boolean caricoManualeAmmesso() {
            String u = utenteCollegato.get();
            return operazioni != null && u != null && caricoManuale.test(u);
        }
    }

    private static volatile Installazione installazione;

    private CaricoUi() {
    }

    public static void installa(Installazione i) {
        installazione = Objects.requireNonNull(i);
    }

    /** Anagrafica imballi comune (S20), con la lettura del gruppo merci dall'ERP; vedi {@link #installaImballi}. */
    public record Imballi(it.eone.anagrafiche.imballi.ImballiService servizio,
                          java.util.function.Function<String, String> gruppoMerci) {
        public Imballi {
            Objects.requireNonNull(servizio, "servizio");
            gruppoMerci = gruppoMerci == null ? m -> null : gruppoMerci;
        }
    }

    private static volatile Imballi imballi;

    /**
     * Le pagine Imballi esistono solo dove gli imballi stanno nell'anagrafica comune (webapp standard). Una webapp
     * con gli imballi nell'ERP (Lamplast) non chiama questo metodo e le pagine non compaiono.
     */
    public static void installaImballi(Imballi i) {
        imballi = i;
    }

    /** Null dove l'anagrafica imballi comune non si usa. */
    public static Imballi imballi() {
        return imballi;
    }

    public static Installazione get() {
        Installazione i = installazione;
        if (i == null) {
            throw new IllegalStateException("Schermate del carico non installate: chiamare CaricoUi.installa all'avvio della webapp");
        }
        return i;
    }
}
