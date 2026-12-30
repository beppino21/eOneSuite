package it.eone.vendite.core.porte;

/** Esito della ricerca di un ordine nell'ERP per id esterno (id del carrello). */
public sealed interface Ricerca {

    record Trovato(String numero) implements Ricerca {}

    record NonTrovato() implements Ricerca {}

    /** La ricerca stessa non ha risposto: non si crea, si riprova piu' tardi. */
    record Incerta(String motivo) implements Ricerca {}
}
