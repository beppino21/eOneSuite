package it.eone.vendite.core.porte;

/**
 * Porta verso gli ordini di vendita dell'ERP (Connettore Vendite, cap. 5). Implementazioni: S/4 Public (OData),
 * R/3 (JCo), finta per i test (R24). Per ora creazione, ricerca e lettura del netto; le modifiche dell'ordine confermato verranno con
 * lo spike 5 (S16).
 */
public interface OrdiniVendita {

    /**
     * Crea l'ordine scrivendo {@code idEsterno} in un campo che si possa cercare. Non lancia per errori dell'ERP o
     * di rete: li restituisce come {@link EsitoScrittura.Respinto} o {@link EsitoScrittura.Incerto}.
     */
    EsitoScrittura crea(OrdineDaCreare ordine);

    /** Cerca l'ordine creato con questo id esterno. */
    Ricerca cercaPerIdEsterno(String societa, String idEsterno);

    /**
     * Legge il netto delle posizioni dell'ordine, per confrontarlo con l'importo della suite (S18): dopo la creazione
     * e, in seguito, dopo le modifiche e prima della fattura. Non lancia per errori dell'ERP o di rete.
     */
    LetturaOrdine leggi(String societa, String numero);
}
