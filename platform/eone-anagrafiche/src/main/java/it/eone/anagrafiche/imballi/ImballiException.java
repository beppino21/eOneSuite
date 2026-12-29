package it.eone.anagrafiche.imballi;

/** Dato non valido o operazione non ammessa sull'anagrafica imballi: il messaggio e' per l'utente. */
public class ImballiException extends RuntimeException {
    public ImballiException(String messaggio) {
        super(messaggio);
    }

    public ImballiException(String messaggio, Throwable causa) {
        super(messaggio, causa);
    }
}
