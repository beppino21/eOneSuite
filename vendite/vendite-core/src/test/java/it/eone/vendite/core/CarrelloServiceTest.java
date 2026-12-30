package it.eone.vendite.core;

import it.eone.anagrafiche.imballi.Collo;
import it.eone.anagrafiche.imballi.ImballiRepository;
import it.eone.anagrafiche.imballi.ImballiService;
import it.eone.anagrafiche.imballi.RegolaImballo;
import it.eone.anagrafiche.imballi.Supporto;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import it.eone.vendite.core.modello.StatoCarrello;
import it.eone.vendite.core.modello.StatoInvio;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.porte.Materiali;
import it.eone.vendite.core.servizi.CarrelloService;
import it.eone.vendite.core.standard.ConfezioniDaAnagrafica;
import it.eone.vendite.core.standard.PassiListino;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static it.eone.vendite.core.CalcoloConfezioneTest.bd;
import static it.eone.vendite.core.CalcoloConfezioneTest.uguale;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CarrelloServiceTest {

    static final Clock OROLOGIO = Clock.fixed(Instant.parse("2027-01-15T09:00:00Z"), ZoneId.of("Europe/Rome"));

    static final Materiali MATERIALI = (societa, codice) -> Optional.ofNullable(Map.of(
            "PIASTRELLA-60X60", new Materiale("PIASTRELLA-60X60", "Gres 60x60", "M2", "CERAMICA", bd("20")),
            "CAMPIONARIO", new Materiale("CAMPIONARIO", "Campionario", "PZ", "VARIE", null)).get(codice));

    /** Anagrafica imballi comune con la scatola da 1,08 m2 e 40 scatole per pallet (S20, S22). */
    static ImballiService imballi() {
        ImballiService s = new ImballiService(ImballiRepository.inMemoria());
        s.salva("1000", new Collo("SC60", "Scatola 60x60", bd("0.4"), true));
        s.salva("1000", new Supporto("EPAL", "Bancale EPAL", bd("25"), true));
        s.salva("1000", new RegolaImballo(null, null, null, "CERAMICA", "SC60", bd("1.08"), "EPAL", 40, null, true));
        return s;
    }

    static CarrelloService servizio(ArchivioVendite archivio) {
        return new CarrelloService(archivio, MATERIALI, new ConfezioniDaAnagrafica(imballi()),
                PassiListino.motore(MotorePrezziTest.listino()), OROLOGIO);
    }

    @Test
    void rigaConConfezionePrezzoEPeso() {
        CarrelloService s = servizio(ArchivioVendite.inMemoria());
        Carrello c = s.nuovo("1000", "C1", "EUR", "mario");
        RigaCarrello r = s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE, bd("100"),
                VincoloConfezione.COLLI_INTERI);
        assertEquals(10, r.numero());
        uguale("100", r.quantitaRichiesta());
        uguale("100.44", r.confezionata().quantita());
        uguale("93", r.confezionata().colli());
        uguale("2008.8", r.pesoNettoKg());          // 100,44 m2 x 20 kg/m2
        uguale("17.10", r.prezzo().nettoUnitario());
        uguale("1717.52", r.importo());
        assertEquals(1, s.carrello(c.id()).righe().size());
    }

    @Test
    void inserimentoInPallet() {
        CarrelloService s = servizio(ArchivioVendite.inMemoria());
        Carrello c = s.nuovo("1000", "C1", "EUR", "mario");
        RigaCarrello r = s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.SUPPORTO, bd("2"),
                VincoloConfezione.SUPPORTI_INTERI);
        assertEquals(UnitaInserimento.SUPPORTO, r.unitaInserita());
        uguale("86.4", r.quantitaRichiesta());
        uguale("2", r.confezionata().supporti());
        uguale("86.4", r.confezionata().quantita());
    }

    @Test
    void senzaRegolaImballoSoloLiberoInUnitaBase() {
        CarrelloService s = new CarrelloService(ArchivioVendite.inMemoria(), MATERIALI,
                new ConfezioniDaAnagrafica(new ImballiService(ImballiRepository.inMemoria())),
                PassiListino.motore(MotorePrezziTest.listino()), OROLOGIO);
        Carrello c = s.nuovo("1000", "C1", "EUR", "mario");
        assertThrows(VenditeException.class, () -> s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE,
                bd("100"), VincoloConfezione.COLLI_INTERI));
        assertThrows(VenditeException.class, () -> s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.COLLO,
                bd("10"), VincoloConfezione.LIBERO));
        RigaCarrello r = s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE, bd("100"),
                VincoloConfezione.LIBERO);
        uguale("100", r.confezionata().quantita());
        assertNull(r.confezione());
    }

    @Test
    void materialeSenzaPrezzoRifiutato() {
        CarrelloService s = servizio(ArchivioVendite.inMemoria());
        Carrello c = s.nuovo("1000", "C1", "EUR", "mario");
        assertThrows(VenditeException.class, () -> s.aggiungiRiga(c.id(), "CAMPIONARIO", UnitaInserimento.BASE,
                bd("1"), VincoloConfezione.LIBERO));
        assertEquals(0, s.carrello(c.id()).righe().size());
    }

    @Test
    void confermaSalvaCarrelloERichiestaInsieme() {
        ArchivioVendite archivio = ArchivioVendite.inMemoria();
        CarrelloService s = servizio(archivio);
        Carrello c = s.nuovo("1000", "C1", "EUR", "mario");
        assertThrows(VenditeException.class, () -> s.conferma(c.id(), "mario"));   // senza righe
        s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE, bd("100"), VincoloConfezione.COLLI_INTERI);
        RichiestaInvio r = s.conferma(c.id(), "mario");
        assertEquals(StatoInvio.DA_INVIARE, r.stato());
        assertEquals(StatoCarrello.CONFERMATO, s.carrello(c.id()).stato());
        assertEquals(List.of(r), archivio.richieste(c.id()));
        assertEquals(1, archivio.daElaborare(OROLOGIO.instant(), 10).size());
        // confermato: non si modifica e non si riconferma
        assertThrows(VenditeException.class, () -> s.aggiungiRiga(c.id(), "PIASTRELLA-60X60", UnitaInserimento.BASE,
                bd("10"), VincoloConfezione.COLLI_INTERI));
        assertThrows(VenditeException.class, () -> s.conferma(c.id(), "mario"));
    }
}
