package it.eone.anagrafiche.imballi;

/** Chi riguarda una regola, dal piu' specifico: e' anche l'ordine in cui si cerca. */
public enum Livello {
    CLIENTE_MATERIALE("Cliente + materiale"),
    MATERIALE("Materiale"),
    CLIENTE_GRUPPO("Cliente + gruppo merci"),
    GRUPPO("Gruppo merci");

    private final String testo;

    Livello(String testo) {
        this.testo = testo;
    }

    public String testo() {
        return testo;
    }
}
