package it.eone.vendite.core.modello;

/**
 * Stato di una richiesta di invio all'ERP (S17).
 * <ul>
 *   <li>DA_INVIARE: appena confermata, mai tentata.</li>
 *   <li>INCERTA: un tentativo e' partito ma l'esito non e' noto (rete, 5xx, interruzione): prima di ritentare si
 *       cerca l'ordine per id del carrello.</li>
 *   <li>INVIATA: l'ordine esiste nell'ERP.</li>
 *   <li>RESPINTA: l'ERP ha detto no con un motivo; la vede il commerciale. Non si ritenta da sola.</li>
 *   <li>DA_VERIFICARE: troppi tentativi incerti; serve una persona.</li>
 * </ul>
 */
public enum StatoInvio {
    DA_INVIARE,
    INCERTA,
    INVIATA,
    RESPINTA,
    DA_VERIFICARE;

    public boolean daElaborare() {
        return this == DA_INVIARE || this == INCERTA;
    }
}
