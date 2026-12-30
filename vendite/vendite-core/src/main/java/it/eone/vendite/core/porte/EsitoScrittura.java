package it.eone.vendite.core.porte;

/**
 * Esito di una scrittura nell'ERP, il contratto comune di S06: fatto / respinto / incerto. Un errore di rete o un 5xx
 * durante una scrittura e' sempre incerto, mai "non fatto".
 */
public sealed interface EsitoScrittura {

    /** @param numero numero del documento nell'ERP */
    record Fatto(String numero) implements EsitoScrittura {}

    /** L'ERP ha rifiutato, con un motivo da mostrare al commerciale. Ritentare uguale non serve. */
    record Respinto(String motivo) implements EsitoScrittura {}

    /** Non si sa se e' andata: prima di ritentare si cerca il documento per id esterno. */
    record Incerto(String motivo) implements EsitoScrittura {}
}
