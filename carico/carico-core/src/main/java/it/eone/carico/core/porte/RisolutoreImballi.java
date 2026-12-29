package it.eone.carico.core.porte;

import it.eone.carico.core.modello.EsitoImballo;

/**
 * Adattatore: da Cliente + Materiale all'imballo da usare per la stima di pallet e pesi.
 *
 * <p>Contratto: l'implementazione NON deve ricadere su dati "di ripiego" non affidabili
 * (es. unita' di misura del materiale in MARM). Se l'imballo non e' definito restituisce
 * {@link EsitoImballo.Mancante}: un dato mancante si vede e si corregge, uno sbagliato ma credibile no.</p>
 */
public interface RisolutoreImballi {

    EsitoImballo risolvi(String societa, String cliente, String materiale);

    /**
     * Avviso che stanno per arrivare questi materiali (cruscotto: tutte le righe insieme), per leggere in un colpo
     * quello che serve dall'ERP (es. il gruppo merci) invece che riga per riga. Di base niente.
     */
    default void prepara(java.util.Collection<String> materiali) {
    }

    /** Colli selezionabili per un imballo di eccezione (Lamplast: ZIMBAL_1). Di base nessuno. */
    default java.util.List<String> colli() {
        return java.util.List.of();
    }

    /** Bancali selezionabili per un imballo di eccezione (Lamplast: ZIMBAL_2). Di base nessuno. */
    default java.util.List<String> bancali() {
        return java.util.List.of();
    }

    /**
     * Imballo composto a mano da collo e bancale, con le tare delle anagrafiche: serve all'imballo di eccezione.
     * Stesse regole di {@link #risolvi}: tara mancante = {@link EsitoImballo.Mancante}, mai un peso con tara zero.
     */
    default EsitoImballo componi(String collo, String bancale, java.math.BigDecimal quantitaPerCollo, int colliPerBancale) {
        return new EsitoImballo.Mancante("Composizione degli imballi non disponibile in questa installazione");
    }
}
