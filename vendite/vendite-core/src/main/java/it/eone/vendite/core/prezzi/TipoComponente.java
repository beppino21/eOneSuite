package it.eone.vendite.core.prezzi;

/** Come un componente agisce sul prezzo unitario. */
public enum TipoComponente {
    /** Prezzo base per unita' di base: uno solo per riga, sempre il primo. */
    PREZZO,
    /** Percentuale sul valore raggiunto fin li' (cascata): negativa = sconto, positiva = maggiorazione. */
    PERCENTUALE,
    /** Importo per unita' di base: negativo = sconto, positivo = addebito. */
    IMPORTO
}
