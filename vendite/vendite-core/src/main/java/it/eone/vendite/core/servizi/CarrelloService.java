package it.eone.vendite.core.servizi;

import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.CalcoloConfezione;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.Confezione;
import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.modello.Quantita;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.porte.Confezioni;
import it.eone.vendite.core.porte.Materiali;
import it.eone.vendite.core.prezzi.ContestoPrezzo;
import it.eone.vendite.core.prezzi.MotorePrezzi;
import it.eone.vendite.core.prezzi.PrezzoRiga;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Carrello: inserimento delle righe con quantita' confezionata e prezzo dal motore, conferma con richiesta di invio
 * all'ERP (S16, S17). Il servizio non chiama mai l'ERP per scrivere: lo fa il job di invio.
 */
public final class CarrelloService {

    private final ArchivioVendite archivio;
    private final Materiali materiali;
    private final Confezioni confezioni;
    private final MotorePrezzi motore;
    private final Clock clock;

    public CarrelloService(ArchivioVendite archivio, Materiali materiali, Confezioni confezioni, MotorePrezzi motore,
                           Clock clock) {
        this.archivio = Objects.requireNonNull(archivio, "archivio");
        this.materiali = Objects.requireNonNull(materiali, "materiali");
        this.confezioni = Objects.requireNonNull(confezioni, "confezioni");
        this.motore = Objects.requireNonNull(motore, "motore");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Carrello nuovo(String societa, String cliente, String valuta, String utente) {
        Carrello c = new Carrello(UUID.randomUUID().toString(), societa, cliente, valuta, utente, clock.instant());
        archivio.salvaBozza(c);
        return c;
    }

    public Carrello carrello(String id) {
        return archivio.carrello(id).orElseThrow(() -> new VenditeException("Carrello " + id + " inesistente"));
    }

    /**
     * Aggiunge una riga: conversione nell'unita' di base, arrotondamento a colli o supporti interi (mostrato, non
     * chiesto), peso, prezzo sulla quantita' confezionata.
     */
    public RigaCarrello aggiungiRiga(String carrelloId, String codiceMateriale, UnitaInserimento unita,
                                     BigDecimal quantita, VincoloConfezione vincolo) {
        Objects.requireNonNull(unita, "unita");
        Objects.requireNonNull(quantita, "quantita");
        Objects.requireNonNull(vincolo, "vincolo");
        if (quantita.signum() <= 0) throw new VenditeException("La quantita' deve essere maggiore di zero");
        Carrello c = carrello(carrelloId);
        if (!c.modificabile()) throw new VenditeException("Carrello " + carrelloId + " gia' confermato");
        Materiale m = materiali.materiale(c.societa(), codiceMateriale)
                .orElseThrow(() -> new VenditeException("Materiale " + codiceMateriale + " inesistente"));
        Optional<Confezione> conf = confezioni.confezione(c.societa(), c.cliente(), m);
        if (unita != UnitaInserimento.BASE && conf.isEmpty()) {
            throw new VenditeException("Confezione non nota per " + m.codice()
                    + ": la quantita' si puo' inserire solo in " + m.unitaBase());
        }
        if (vincolo != VincoloConfezione.LIBERO && conf.isEmpty()) {
            throw new VenditeException("Confezione non nota per " + m.codice()
                    + ": manca la regola imballo; usare il vincolo libero o definire la regola");
        }
        // per eccesso ai decimali dell'ERP: la quantita' non scende mai sotto quella chiesta
        BigDecimal richiesta = conf.map(x -> x.inUnitaBase(unita, quantita)).orElse(quantita)
                .setScale(CalcoloConfezione.SCALA_QUANTITA, RoundingMode.CEILING);
        Quantita confezionata = CalcoloConfezione.confeziona(richiesta, conf.orElse(null), vincolo);
        BigDecimal peso = m.pesoNettoKgPerUnitaBase() == null ? null
                : m.pesoNettoKgPerUnitaBase().multiply(confezionata.quantita()).setScale(3, RoundingMode.HALF_UP);
        PrezzoRiga prezzo = motore.calcola(new ContestoPrezzo(c.societa(), c.cliente(), m, confezionata, vincolo,
                LocalDate.now(clock), c.valuta()));
        RigaCarrello r = new RigaCarrello(c.prossimoNumeroRiga(), m.codice(), m.descrizione(), m.unitaBase(), unita,
                quantita, richiesta, vincolo, conf.orElse(null), confezionata, peso, prezzo);
        c.aggiungi(r);
        archivio.salvaBozza(c);
        return r;
    }

    public void rimuoviRiga(String carrelloId, int numero) {
        Carrello c = carrello(carrelloId);
        if (!c.rimuovi(numero)) throw new VenditeException("Riga " + numero + " inesistente");
        archivio.salvaBozza(c);
    }

    /** Conferma: carrello confermato e richiesta di invio salvati insieme (S17). L'ERP lo scrive il job. */
    public RichiestaInvio conferma(String carrelloId, String utente) {
        Carrello c = carrello(carrelloId);
        c.conferma(utente, clock.instant());
        return archivio.conferma(c, RichiestaInvio.nuovaCreazione(c.id(), clock.instant()));
    }
}
