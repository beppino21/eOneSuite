package it.eone.vendite.core.modello;

import java.time.Instant;
import java.util.Objects;

/**
 * Richiesta di scrittura nell'ERP, salvata nella stessa transazione della conferma (S17). Per ora una sola
 * operazione, la creazione; le modifiche dell'ordine confermato useranno lo stesso meccanismo (S16).
 *
 * @param id                null finche' non e' salvata
 * @param tentativi         tentativi gia' partiti; dal primo in poi, prima di creare si cerca l'ordine
 * @param prossimoTentativo quando il job la riprende
 */
public record RichiestaInvio(Long id, String carrelloId, Operazione operazione, StatoInvio stato, int tentativi,
                             Instant prossimoTentativo, String ultimoEsito, String numeroErp, Instant creataIl,
                             Instant aggiornataIl) {

    public enum Operazione { CREA }

    public RichiestaInvio {
        Objects.requireNonNull(carrelloId, "carrelloId");
        Objects.requireNonNull(operazione, "operazione");
        Objects.requireNonNull(stato, "stato");
        Objects.requireNonNull(prossimoTentativo, "prossimoTentativo");
        Objects.requireNonNull(creataIl, "creataIl");
        Objects.requireNonNull(aggiornataIl, "aggiornataIl");
    }

    public static RichiestaInvio nuovaCreazione(String carrelloId, Instant adesso) {
        return new RichiestaInvio(null, carrelloId, Operazione.CREA, StatoInvio.DA_INVIARE, 0, adesso, null, null,
                adesso, adesso);
    }

    public RichiestaInvio conId(long nuovo) {
        return new RichiestaInvio(nuovo, carrelloId, operazione, stato, tentativi, prossimoTentativo, ultimoEsito,
                numeroErp, creataIl, aggiornataIl);
    }

    public RichiestaInvio con(StatoInvio nuovoStato, int nuoviTentativi, Instant prossimo, String esito, String numero,
                              Instant adesso) {
        return new RichiestaInvio(id, carrelloId, operazione, nuovoStato, nuoviTentativi, prossimo, esito, numero,
                creataIl, adesso);
    }
}
