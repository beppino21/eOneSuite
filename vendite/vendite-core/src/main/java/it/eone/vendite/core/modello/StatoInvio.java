package it.eone.vendite.core.modello;

/**
 * Stato di una richiesta di invio all'ERP (S17).
 * <ul>
 *   <li>DA_INVIARE: appena confermata, mai tentata.</li>
 *   <li>INCERTA: un tentativo e' partito ma l'esito non e' noto (rete, 5xx, interruzione): prima di ritentare si
 *       cerca l'ordine per id del carrello.</li>
 *   <li>INVIATA: l'ordine esiste nell'ERP; il netto non e' ancora stato confrontato (si riprova a leggerlo).</li>
 *   <li>ALLINEATA: l'ordine esiste e il netto di ogni posizione e' uguale all'importo della suite (S18).</li>
 *   <li>PREZZO_DIVERSO: l'ordine esiste ma il netto dell'ERP e' diverso da quello della suite; serve una persona
 *       (condizioni cambiate, ricalcolo nell'ERP, mappatura sbagliata).</li>
 *   <li>RESPINTA: l'ERP ha detto no con un motivo; la vede il commerciale. Non si ritenta da sola.</li>
 *   <li>DA_VERIFICARE: troppi tentativi incerti; serve una persona.</li>
 * </ul>
 */
public enum StatoInvio {
    DA_INVIARE,
    INCERTA,
    INVIATA,
    ALLINEATA,
    PREZZO_DIVERSO,
    RESPINTA,
    DA_VERIFICARE;

    /** Stati che il job riprende: da inviare, incerta, inviata (netto da confrontare). */
    public boolean daElaborare() {
        return this == DA_INVIARE || this == INCERTA || this == INVIATA;
    }
}
