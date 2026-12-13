package it.eone.carico.core.persistenza;

import java.sql.SQLException;

/**
 * Errore di persistenza (incapsula SQLException).
 *
 * <p>Il messaggio mostrato a video porta anche la causa vera, letta dal database, e per i casi tipici di un
 * aggiornamento non completato un suggerimento su cosa fare: "Lettura dei vettori fallita" da solo non dice che
 * manca lo script dello schema (13/12).</p>
 */
public class PersistenzaException extends RuntimeException {

    private final String messaggio;

    public PersistenzaException(String messaggio, Throwable causa) {
        super(messaggio, causa);
        this.messaggio = messaggio;
    }

    /** Il messaggio dell'operazione, senza la causa. */
    public String messaggioOperazione() {
        return messaggio;
    }

    @Override
    public String getMessage() {
        String causa = causa(getCause());
        return causa.isEmpty() ? messaggio : messaggio + " – " + causa;
    }

    /** Prima riga del messaggio del database, con il suggerimento per gli errori di schema, permessi e connessione. */
    static String causa(Throwable t) {
        SQLException sql = null;
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof SQLException s) {
                sql = s;
                break;
            }
        }
        if (sql == null) {
            return t == null || t.getMessage() == null ? "" : primaRiga(t.getMessage());
        }
        String testo = sql.getMessage() == null ? "" : primaRiga(sql.getMessage());
        String stato = sql.getSQLState() == null ? "" : sql.getSQLState();
        String suggerimento = switch (stato) {
            case "42P01", "42703", "42704", "42883" ->
                    " (lo schema del database non e' aggiornato: eseguire gli script di migrazione, poi carico_grants_app.sql)";
            case "42501" -> " (permessi mancanti per l'utente dell'applicazione: eseguire carico_grants_app.sql)";
            default -> stato.startsWith("08") ? " (database non raggiungibile: controllare URL, utente e che PostgreSQL sia attivo)"
                    : stato.startsWith("28") ? " (accesso al database rifiutato: controllare utente e password nelle variabili d'ambiente)"
                    : "";
        };
        return testo + suggerimento;
    }

    private static String primaRiga(String s) {
        int a = s.indexOf('\n');
        return (a < 0 ? s : s.substring(0, a)).trim();
    }
}
