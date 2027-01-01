package it.eone.vendite.connector.fake;

import it.eone.connect.scheduler.JobContext;
import it.eone.connect.scheduler.JobResult;
import it.eone.vendite.connector.fake.OrdiniVenditaFinto.Comportamento;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.StatoInvio;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.servizi.CarrelloService;
import it.eone.vendite.core.servizi.InvioErpJob;
import it.eone.vendite.core.servizi.InvioErpService;
import it.eone.vendite.core.standard.ListiniInMemoria;
import it.eone.vendite.core.standard.PassiListino;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La prima pietra da capo a fondo (S16, S17): carrello -> prezzo -> conferma -> richiesta di invio -> job -> porta ->
 * ERP finto, con i tre esiti e l'idempotenza per id del carrello.
 */
class InvioErpTest {

    /** Orologio che si sposta a mano. */
    static final class Orologio extends Clock {
        Instant adesso = Instant.parse("2027-01-15T09:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return adesso; }

        void avanti(Duration d) { adesso = adesso.plus(d); }
    }

    final Orologio orologio = new Orologio();
    final ArchivioVendite archivio = ArchivioVendite.inMemoria();
    final OrdiniVenditaFinto erp = new OrdiniVenditaFinto();
    final InvioErpService invio = new InvioErpService(archivio, erp, orologio, 3);
    final CarrelloService carrelli = new CarrelloService(archivio, MaterialiFinti.esempio(),
            (societa, cliente, m) -> Optional.empty(),
            PassiListino.motore(new ListiniInMemoria()
                    .prezzo("1000", "GRANULO-PE", "EUR", new BigDecimal("1.25"), LocalDate.of(2027, 1, 1), null)
                    .sconto("1000", "C1", null, "SCONTO_CLIENTE", new BigDecimal("4"), "Sconto cliente", null, null)),
            orologio);

    String confermato() {
        Carrello c = carrelli.nuovo("1000", "C1", "EUR", "mario");
        carrelli.aggiungiRiga(c.id(), "GRANULO-PE", UnitaInserimento.BASE, new BigDecimal("2500"), VincoloConfezione.LIBERO);
        carrelli.conferma(c.id(), "mario");
        return c.id();
    }

    RichiestaInvio richiesta(String carrelloId) {
        return archivio.richieste(carrelloId).get(0);
    }

    @Test
    void fattoAlPrimoTentativo() {
        String id = confermato();
        InvioErpService.Riepilogo r = invio.elabora(10);
        assertEquals(1, r.inviate());
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.ALLINEATA, x.stato());
        assertEquals(0, x.tentativi(), "i tentativi ripartono da zero per la lettura");
        assertTrue(x.ultimoEsito().contains("netto uguale"));
        assertEquals(1, erp.chiamateLeggi());
        String numero = carrelli.carrello(id).ordineErp();
        assertEquals(x.numeroErp(), numero);
        // l'ERP ha ricevuto quantita' e derivazione del prezzo; nessuna ricerca al primo tentativo
        var ordine = erp.ordine(numero).orElseThrow();
        assertEquals(id, ordine.idEsterno());
        assertEquals(0, new BigDecimal("2500").compareTo(ordine.posizioni().get(0).quantita()));
        assertEquals(0, new BigDecimal("1.2").compareTo(ordine.posizioni().get(0).nettoUnitario()));
        assertEquals(2, ordine.posizioni().get(0).componenti().size());
        assertEquals(0, erp.chiamateCerca());
        // non si rielabora
        assertEquals(0, invio.elabora(10).elaborate());
    }

    @Test
    void respintoNonSiRitenta() {
        erp.poi(Comportamento.RESPINGI);
        String id = confermato();
        assertEquals(1, invio.elabora(10).respinte());
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.RESPINTA, x.stato());
        assertTrue(x.ultimoEsito().contains("bloccato"));
        orologio.avanti(Duration.ofHours(2));
        assertEquals(0, invio.elabora(10).elaborate());
        assertEquals(1, erp.chiamateCrea());
    }

    @Test
    void incertoDopoCreazioneNessunDoppione() {
        erp.poi(Comportamento.INCERTO_DOPO_CREAZIONE);
        String id = confermato();
        assertEquals(1, invio.elabora(10).incerte());
        assertEquals(StatoInvio.INCERTA, richiesta(id).stato());
        // prima dell'attesa non si riprova
        assertEquals(0, invio.elabora(10).elaborate());
        orologio.avanti(Duration.ofMinutes(1));
        assertEquals(1, invio.elabora(10).inviate());
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.ALLINEATA, x.stato());
        assertEquals(1, erp.ordini().size(), "un solo ordine nell'ERP");
        assertEquals(1, erp.chiamateCrea(), "il secondo giro ha cercato, non creato");
        assertEquals(1, erp.chiamateCerca());
    }

    @Test
    void incertoSenzaCreareSiCreaAlSecondoGiro() {
        erp.poi(Comportamento.INCERTO_SENZA_CREARE);
        String id = confermato();
        invio.elabora(10);
        orologio.avanti(Duration.ofMinutes(1));
        assertEquals(1, invio.elabora(10).inviate());
        assertEquals(2, erp.chiamateCrea());
        assertEquals(1, erp.ordini().size());
        assertEquals(StatoInvio.ALLINEATA, richiesta(id).stato());
    }

    @Test
    void ricercaIncertaNonCrea() {
        erp.poi(Comportamento.INCERTO_DOPO_CREAZIONE).ricercaIncerta();
        String id = confermato();
        invio.elabora(10);
        orologio.avanti(Duration.ofMinutes(1));
        assertEquals(1, invio.elabora(10).incerte());
        assertEquals(1, erp.chiamateCrea(), "senza risposta della ricerca non si crea");
        orologio.avanti(Duration.ofMinutes(2));
        assertEquals(1, invio.elabora(10).inviate());
        assertEquals(1, erp.ordini().size());
        assertEquals(StatoInvio.ALLINEATA, richiesta(id).stato());
    }

    @Test
    void troppiTentativiDaVerificare() {
        erp.poi(Comportamento.INCERTO_SENZA_CREARE, Comportamento.INCERTO_SENZA_CREARE, Comportamento.INCERTO_SENZA_CREARE);
        String id = confermato();
        for (int i = 0; i < 3; i++) {
            invio.elabora(10);
            orologio.avanti(Duration.ofHours(1));
        }
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.DA_VERIFICARE, x.stato());
        assertEquals(3, x.tentativi());
        assertTrue(x.ultimoEsito().contains("da verificare"));
        assertEquals(0, invio.elabora(10).elaborate());
    }

    @Test
    void interruzioneDopoIlSegnoDelTentativo() {
        // il processo si e' fermato dopo aver segnato il tentativo e dopo che l'ERP aveva creato l'ordine
        String id = confermato();
        RichiestaInvio r = richiesta(id);
        erp.crea(InvioErpService.ordine(carrelli.carrello(id)));
        archivio.aggiorna(r.con(StatoInvio.INCERTA, 1, orologio.instant(), "Tentativo 1 in corso", null,
                orologio.instant()), null);
        assertEquals(1, invio.elabora(10).inviate());
        assertEquals(1, erp.ordini().size());
        assertEquals(1, erp.chiamateCrea());
    }

    @Test
    void jobScheduler() {
        InvioErpJob job = new InvioErpJob(invio);
        JobContext ctx = new JobContext(InvioErpJob.CODE, 1, "test", Map.of("lotto", "2"), () -> false);
        assertEquals(JobResult.Status.IDLE, job.run(ctx).status());
        confermato();
        confermato();
        confermato();
        JobResult ok = job.run(ctx);
        assertEquals(JobResult.Status.OK, ok.status());
        assertEquals(Long.valueOf(3), ok.counts().get("inviate"));
        erp.poi(Comportamento.RESPINGI);
        confermato();
        assertEquals(JobResult.Status.WARNING, job.run(ctx).status());
    }

    @Test
    void nettoDiversoNellErp() {
        // come un ricalcolo B in Fiori: prezzo azzerato (spike 4, 1/1/2027)
        erp.cambiaNetto(erp.prossimoNumero(), 10, new BigDecimal("0.00"));
        String id = confermato();
        InvioErpService.Riepilogo r = invio.elabora(10);
        assertEquals(1, r.prezzoDiverso());
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.PREZZO_DIVERSO, x.stato());
        assertTrue(x.ultimoEsito().contains("pos 10: ERP 0.00, suite 3000.00"), x.ultimoEsito());
        assertEquals(x.numeroErp(), carrelli.carrello(id).ordineErp(), "l'ordine c'e': il numero resta");
        orologio.avanti(Duration.ofHours(2));
        assertEquals(0, invio.elabora(10).elaborate(), "serve una persona: il job non lo riprende");
    }

    @Test
    void letturaSenzaRispostaSiRiprovaSenzaRicreare() {
        erp.letturaIncerta();
        String id = confermato();
        assertEquals(1, invio.elabora(10).inviate());
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.INVIATA, x.stato());
        assertEquals(1, x.tentativi());
        assertTrue(x.ultimoEsito().contains("netto non confrontato"));
        assertEquals(0, invio.elabora(10).elaborate(), "si aspetta prima di rileggere");
        orologio.avanti(Duration.ofMinutes(1));
        invio.elabora(10);
        assertEquals(StatoInvio.ALLINEATA, richiesta(id).stato());
        assertEquals(1, erp.chiamateCrea(), "rileggere non ricrea");
        assertEquals(0, erp.chiamateCerca());
    }

    @Test
    void letturaSenzaRispostaTroppeVolteDaVerificare() {
        erp.letturaIncerta().letturaIncerta().letturaIncerta();
        String id = confermato();
        for (int i = 0; i < 3; i++) {
            invio.elabora(10);
            orologio.avanti(Duration.ofHours(1));
        }
        RichiestaInvio x = richiesta(id);
        assertEquals(StatoInvio.DA_VERIFICARE, x.stato());
        assertTrue(x.ultimoEsito().contains("da verificare"), x.ultimoEsito());
        assertEquals(x.numeroErp(), carrelli.carrello(id).ordineErp());
        assertEquals(1, erp.chiamateCrea());
    }

    @Test
    void jobSegnalaIlPrezzoDiverso() {
        InvioErpJob job = new InvioErpJob(invio);
        JobContext ctx = new JobContext(InvioErpJob.CODE, 1, "test", Map.of("lotto", "5"), () -> false);
        erp.cambiaNetto(erp.prossimoNumero(), 10, new BigDecimal("1.00"));
        confermato();
        JobResult r = job.run(ctx);
        assertEquals(JobResult.Status.ERROR, r.status());
        assertEquals(Long.valueOf(1), r.counts().get("prezzoDiverso"));
    }
}
