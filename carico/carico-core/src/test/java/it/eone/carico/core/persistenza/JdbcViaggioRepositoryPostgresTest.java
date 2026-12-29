package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.Conduzione;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.Viaggio;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Prova vera di {@link JdbcViaggioRepository} su PostgreSQL, con l'utente applicativo {@code carico_app}.
 *
 * <p>Gira solo se sono impostate le variabili d'ambiente del database di <b>test</b> (mai quello di lavoro):
 * <pre>
 *   EONE_CARICO_TEST_DB_URL     es. jdbc:postgresql://localhost:5432/eone_test
 *   EONE_CARICO_TEST_DB_USER    carico_app
 *   EONE_CARICO_TEST_DB_PASSWD
 * </pre>
 * Senza, viene saltata: la build normale non ha bisogno di un server (R24).
 * Il database va preparato prima con carico_roles.sql, carico_schema_vX.Y.sql e carico_grants_app.sql.</p>
 *
 * <p>Ogni prova usa una societa' propria e casuale; i dati restano nel database di test
 * ({@code carico_app} non puo' cancellare i viaggi, per scelta).</p>
 */
class JdbcViaggioRepositoryPostgresTest {

    private static final String URL = System.getenv("EONE_CARICO_TEST_DB_URL");

    private final String societa = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 9);

    private JdbcViaggioRepository repository() {
        assumeTrue(URL != null && !URL.isBlank(), "EONE_CARICO_TEST_DB_URL non impostata: prova saltata");
        return new JdbcViaggioRepository(new DataSourceSemplice(URL,
                System.getenv("EONE_CARICO_TEST_DB_USER"), System.getenv("EONE_CARICO_TEST_DB_PASSWD")));
    }

    // ---------------------------------------------------------------- dati di prova

    private static final Imballo SACCO_25 = new Imballo("SAC25BAN", new BigDecimal("25"), 40, "EPAL",
            new BigDecimal("0.150"), new BigDecimal("22.000"));

    private Viaggio viaggioCompleto() {
        Viaggio v = new Viaggio(societa, LocalDate.of(2026, 12, 4));
        v.impostaVettori("200045", null);
        v.impostaMezzo(new Mezzo("BILICO", new BigDecimal("28000.000"), 33));
        v.impostaDatiCamion(new DatiCamion("AB123CD", "XY987ZW", null, List.of("S-001", "S-002"), null));

        Bpm b1 = new Bpm(societa, "1000123", "1000456");
        b1.impostaNote("Scarico con muletto", null);
        RigaBpm r1 = new RigaBpm(1, new RiferimentoSchedulazione("625", "000010", "0001"), "A62915",
                "Granulo PP nero", new BigDecimal("2000"), "KG");
        r1.impostaImballo(new EsitoImballo.Risolto(SACCO_25, EsitoImballo.Origine.SPECIFICO),
                new StimaCarico(80, 2, new BigDecimal("2000.000"), Optional.of(new BigDecimal("2056.000"))));
        r1.partite().add(new PartitaBpm("L2611A", new BigDecimal("1500"), true));
        r1.partite().add(new PartitaBpm("L2611B", new BigDecimal("500"), false));
        RigaBpm r2 = new RigaBpm(2, new RiferimentoSchedulazione("625", "000020", "0001"), "B10001",
                null, new BigDecimal("300"), "KG");
        r2.impostaImballo(new EsitoImballo.Mancante("Nessun imballo per cliente 1000123 e materiale B10001"), null);
        b1.righe().add(r1);
        b1.righe().add(r2);

        Bpm b2 = new Bpm(societa, "1000123", "1000789");
        RigaBpm r3 = new RigaBpm(1, new RiferimentoSchedulazione("630", "000010", "0002"), "A62915",
                "Granulo PP nero", new BigDecimal("100"), "KG");
        // tara del pallet non nota: il lordo stimato non c'e'
        Imballo senzaTaraPallet = new Imballo("SAC25", new BigDecimal("25"), 40, "EPAL", new BigDecimal("0.150"), null);
        r3.impostaImballo(new EsitoImballo.Risolto(senzaTaraPallet, EsitoImballo.Origine.GENERALE),
                new StimaCarico(4, 1, new BigDecimal("100.000"), Optional.empty()));
        b2.righe().add(r3);
        // colli sfusi da una regola per gruppo merci dell'anagrafica comune (0.10)
        RigaBpm r4 = new RigaBpm(2, new RiferimentoSchedulazione("631", "000010", "0"), "A99999",
                "Granulo PE", new BigDecimal("50"), "KG");
        r4.impostaImballo(new EsitoImballo.Risolto(new Imballo("SAC25", new BigDecimal("25"), 0, null,
                        new BigDecimal("0.150"), BigDecimal.ZERO, "SAC25"), EsitoImballo.Origine.GRUPPO),
                new StimaCarico(2, 0, new BigDecimal("50.000"), Optional.of(new BigDecimal("50.300"))));
        b2.righe().add(r4);

        v.bpm().add(b1);
        v.bpm().add(b2);
        return v;
    }

    // ---------------------------------------------------------------- prove

    @Test
    void salvaELeggeUnViaggioCompleto() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();

        repo.salva(v);

        assertTrue(v.id().isPresent(), "dopo il commit il Viaggio ha l'id");
        long id = v.id().get();
        assertTrue(v.bpm().stream().allMatch(b -> b.id().isPresent() && b.idViaggio().equals(Optional.of(id))),
                "dopo il commit i BPM hanno id e viaggio");

        Viaggio l = repo.trova(societa, id).orElseThrow();
        assertEquals(societa, l.societa());
        assertEquals(Optional.of(LocalDate.of(2026, 12, 4)), l.dataCarico());
        assertEquals(Optional.of("200045"), l.vettore());
        assertEquals(Optional.empty(), l.vettore2());
        assertEquals(v.mezzo(), l.mezzo());
        assertEquals(List.of("S-001", "S-002"), l.datiCamion().sigilli());
        assertEquals("AB123CD", l.datiCamion().targa());
        assertNull(l.datiCamion().container());
        assertEquals(StatoCarico.IN_COMPOSIZIONE, l.stato());

        assertEquals(2, l.bpm().size());
        Bpm b1 = l.bpm().get(0);
        assertEquals("1000456", b1.destinatario());
        assertEquals(Optional.of("Scarico con muletto"), b1.nota1());
        assertEquals(2, b1.righe().size());

        RigaBpm r1 = b1.righe().get(0);
        assertEquals("625", r1.schedulazione().ordine());
        assertEquals("10", r1.schedulazione().posizione()); // il modello toglie gli zeri iniziali
        assertEquals(0, new BigDecimal("2000").compareTo(r1.quantita()));
        EsitoImballo.Risolto ris = assertInstanceOf(EsitoImballo.Risolto.class, r1.imballo().orElseThrow());
        assertEquals(EsitoImballo.Origine.SPECIFICO, ris.origine());
        assertEquals("SAC25BAN", ris.imballo().codice());
        assertEquals(40, ris.imballo().imballiPerPallet());
        assertEquals(0, new BigDecimal("22").compareTo(ris.imballo().taraPalletKg()));
        StimaCarico st = r1.stima().orElseThrow();
        assertEquals(80, st.imballi());
        assertEquals(2, st.pallet());
        assertEquals(0, new BigDecimal("2056").compareTo(st.pesoLordoKg().orElseThrow()));
        assertEquals(2, r1.partite().size());
        assertEquals("L2611A", r1.partite().get(0).partita());
        assertTrue(r1.partite().get(0).disponibileInStockE());

        RigaBpm r2 = b1.righe().get(1);
        EsitoImballo.Mancante man = assertInstanceOf(EsitoImballo.Mancante.class, r2.imballo().orElseThrow());
        assertTrue(man.motivo().contains("B10001"));
        assertTrue(r2.stima().isEmpty(), "imballo mancante: nessuna stima");

        RigaBpm r3 = l.bpm().get(1).righe().get(0);
        EsitoImballo.Risolto ris3 = assertInstanceOf(EsitoImballo.Risolto.class, r3.imballo().orElseThrow());
        assertEquals(EsitoImballo.Origine.GENERALE, ris3.origine());
        assertNull(ris3.imballo().taraPalletKg());
        assertTrue(r3.stima().orElseThrow().pesoLordoKg().isEmpty(), "tara pallet non nota: lordo assente");

        RigaBpm r4 = l.bpm().get(1).righe().get(1);
        EsitoImballo.Risolto ris4 = assertInstanceOf(EsitoImballo.Risolto.class, r4.imballo().orElseThrow());
        assertEquals(EsitoImballo.Origine.GRUPPO, ris4.origine());
        assertTrue(ris4.imballo().sfuso());
    }

    @Test
    void risalvataggioRiscriveBpmRigheEColli() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        repo.salva(v);
        long id = v.id().orElseThrow();
        long idBpm1 = v.bpm().get(0).id().orElseThrow();

        // tolgo il secondo BPM, cambio una riga e una partita, avanzo gli stati, carico due colli
        v.bpm().remove(1);
        Bpm b1 = v.bpm().get(0);
        b1.impostaStatoComposizione(StatoComposizione.B);
        b1.ripristinaStatoPreparazione(StatoPreparazione.PRELIEVO_PREPARATO);
        b1.righe().get(0).partite().remove(1);
        b1.righe().get(0).aggiornaQuantita(new BigDecimal("1500"));
        v.ripristinaStato(StatoCarico.IN_CARICO);
        v.impostaDatiCamion(new DatiCamion("AB123CD", "XY987ZW", "MSCU1234567", List.of(), new BigDecimal("24350.500")));
        Instant ora = Instant.now().truncatedTo(ChronoUnit.MICROS);
        v.colli().add(new Collo("E2801160600002", idBpm1, 1, "L2611A", new BigDecimal("1000"),
                new BigDecimal("1028.400"), ora));
        v.colli().add(new Collo("E2801160600003", idBpm1, 1, "L2611A", new BigDecimal("500"),
                new BigDecimal("514.300"), ora.plusSeconds(60)));

        repo.salva(v);

        assertEquals(id, v.id().orElseThrow().longValue());
        Viaggio l = repo.trova(societa, id).orElseThrow();
        assertEquals(StatoCarico.IN_CARICO, l.stato());
        assertEquals("MSCU1234567", l.datiCamion().container());
        assertEquals(List.of(), l.datiCamion().sigilli());
        assertEquals(0, new BigDecimal("24350.5").compareTo(l.datiCamion().pesoVgmKg()));
        assertEquals(1, l.bpm().size());
        assertEquals(idBpm1, l.bpm().get(0).id().orElseThrow().longValue());
        assertEquals(StatoComposizione.B, l.bpm().get(0).statoComposizione());
        assertEquals(StatoPreparazione.PRELIEVO_PREPARATO, l.bpm().get(0).statoPreparazione());
        RigaBpm r1 = l.bpm().get(0).righe().get(0);
        assertEquals(0, new BigDecimal("1500").compareTo(r1.quantita()));
        assertEquals(1, r1.partite().size());
        assertEquals(2, l.colli().size());
        assertEquals("E2801160600002", l.colli().get(0).idCollo());
        assertEquals(ora, l.colli().get(0).caricatoIl());
        assertEquals(0, new BigDecimal("1542.700").compareTo(l.pesoEffettivoKg()));

        assertEquals(1, contaBpmDelViaggio(id)); // il BPM tolto e' stato cancellato dal database
    }

    @Test
    void perStatoTrovaSoloLaSocietaELoStatoRichiesti() {
        JdbcViaggioRepository repo = repository();
        Viaggio a = viaggioCompleto();
        repo.salva(a);
        Viaggio b = viaggioCompleto();
        b.ripristinaStato(StatoCarico.DISPONIBILE);
        repo.salva(b);

        List<Viaggio> disponibili = repo.perStato(societa, StatoCarico.DISPONIBILE);
        assertEquals(1, disponibili.size());
        assertEquals(b.id(), disponibili.get(0).id());
        assertEquals(2, disponibili.get(0).bpm().size());
        assertTrue(repo.perStato("NESSUNA", StatoCarico.DISPONIBILE).isEmpty());
    }

    @Test
    void impegniApertiElencanoSchedulazioniEPartiteDeiViaggiNonSpediti() {
        JdbcViaggioRepository repo = repository();
        Viaggio aperto = viaggioCompleto();
        repo.salva(aperto);
        Viaggio spedito = viaggioCompleto();
        spedito.ripristinaStato(StatoCarico.SPEDITO);
        repo.salva(spedito);

        List<ViaggioRepository.Impegno> impegni = repo.impegniAperti(societa);

        // riga 625/10/1 con due partite, 625/20/1, 630/10/2 e 631/10 senza partite: 5 righe, solo dal Viaggio aperto
        assertEquals(5, impegni.size());
        assertTrue(impegni.stream().allMatch(i -> i.idViaggio() == aperto.id().get()));
        assertEquals(0, new BigDecimal("1500").compareTo(impegni.stream()
                .filter(i -> "L2611A".equals(i.partita())).findFirst().orElseThrow().quantita()));
        assertEquals(3, impegni.stream().filter(i -> i.partita() == null).count());
        assertTrue(repo.impegniAperti("NESSUNA").isEmpty());
        assertTrue(impegni.stream().allMatch(ViaggioRepository.Impegno::inComposizione), "Viaggio solo creato: righe in coda");

        aperto.ripristinaStato(StatoCarico.DISPONIBILE);
        repo.salva(aperto);
        assertTrue(repo.impegniAperti(societa).stream().noneMatch(ViaggioRepository.Impegno::inComposizione));
    }

    private DataSource dataSource() {
        assumeTrue(URL != null && !URL.isBlank(), "EONE_CARICO_TEST_DB_URL non impostata: prova saltata");
        return new DataSourceSemplice(URL, System.getenv("EONE_CARICO_TEST_DB_USER"), System.getenv("EONE_CARICO_TEST_DB_PASSWD"));
    }

    /** Schema 0.3: riga con imballo di eccezione su due imballi e ordine delle tappe. */
    @Test
    void imballoDiEccezioneEOrdineDelleTappe() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        RigaBpm r3 = v.bpm().get(1).righe().get(0);
        Imballo sacco = new Imballo("SACCO25EPL", new BigDecimal("25"), 40, "EPL", new BigDecimal("0.150"), new BigDecimal("25"), "SACCO25");
        Imballo bigbag = new Imballo("BIGBAGIND", new BigDecimal("50"), 1, "IND", new BigDecimal("3"), new BigDecimal("30"), "BIGBAG");
        r3.impostaImballo(new EsitoImballo.Eccezione(List.of(new EsitoImballo.Parte(sacco, new BigDecimal("50")),
                new EsitoImballo.Parte(bigbag, new BigDecimal("50")))),
                new StimaCarico(3, 2, new BigDecimal("100.000"), Optional.of(new BigDecimal("158.300"))));
        java.util.Collections.reverse(v.bpm());   // il secondo destinatario diventa la prima tappa
        repo.salva(v);

        Viaggio letto = repo.trova(societa, v.id().orElseThrow()).orElseThrow();

        assertEquals("1000789", letto.bpm().get(0).destinatario(), "l'ordine dei BPM e' la sequenza delle tappe");
        EsitoImballo.Eccezione e = (EsitoImballo.Eccezione) letto.bpm().get(0).righe().get(0).imballo().orElseThrow();
        assertEquals(2, e.parti().size());
        assertEquals("Misto", e.codice());
        assertEquals("BIGBAG", e.parti().get(1).imballo().collo());
        assertEquals("IND", e.parti().get(1).imballo().tipoPallet());
        assertEquals(0, new BigDecimal("30").compareTo(e.parti().get(1).imballo().taraPalletKg()));
        assertEquals(0, new BigDecimal("50").compareTo(e.parti().get(0).quantita()));
        assertEquals(2, letto.bpm().get(0).righe().get(0).stima().orElseThrow().pallet());

        // risalvato senza cambiare niente: stesso ordine, stesse parti
        repo.salva(letto);
        Viaggio riletto = repo.trova(societa, v.id().orElseThrow()).orElseThrow();
        assertEquals("1000789", riletto.bpm().get(0).destinatario());
        assertEquals(2, ((EsitoImballo.Eccezione) riletto.bpm().get(0).righe().get(0).imballo().orElseThrow()).parti().size());
    }

    /** Vettori (0.4). */
    @Test
    void vettoriAbilitati() {
        JdbcVettori archivio = new JdbcVettori(dataSource());
        archivio.salva(societa, new it.eone.carico.core.modello.AnagraficaVettore("1000123", "Trasporti Rossi", null, true));
        archivio.salva(societa, new it.eone.carico.core.modello.AnagraficaVettore("1000123", "Trasporti Rossi Srl", "nota", false));
        var v = archivio.trova(societa, "1000123").orElseThrow();
        assertEquals("Trasporti Rossi Srl", v.nome());
        assertEquals("nota", v.nota());
        assertTrue(!v.attivo());
        assertEquals(1, archivio.elenco(societa).size());
        assertNull(v.oraCarico());
        archivio.salva(societa, new it.eone.carico.core.modello.AnagraficaVettore("1000123", "Trasporti Rossi Srl", "nota",
                true, java.time.LocalTime.of(14, 30), 3));   // finestra proposta (0.9)
        v = archivio.trova(societa, "1000123").orElseThrow();
        assertEquals(java.time.LocalTime.of(14, 30), v.oraCarico());
        assertEquals(Integer.valueOf(3), v.oreFinestra());
        assertTrue(archivio.elimina(societa, "1000123"));
        assertTrue(archivio.elenco(societa).isEmpty());
    }

    /** Anagrafica mezzi (0.3). */
    @Test
    void anagraficaMezzi() {
        JdbcMezzi archivio = new JdbcMezzi(dataSource());
        archivio.salva(societa, new it.eone.carico.core.modello.AnagraficaMezzo("BILICO", "Bilico centinato",
                new BigDecimal("28000"), 33, new BigDecimal("90"), "ZTRUCK", true));
        archivio.salva(societa, new it.eone.carico.core.modello.AnagraficaMezzo("MOTRICE", null,
                new BigDecimal("12000"), 16, null, null, true));
        archivio.salva(societa, new it.eone.carico.core.modello.AnagraficaMezzo("BILICO", "Bilico",
                new BigDecimal("27500"), 33, null, null, false));   // aggiornamento

        assertEquals(2, archivio.elenco(societa).size());
        var b = archivio.trova(societa, "BILICO").orElseThrow();
        assertEquals(0, new BigDecimal("27500").compareTo(b.portataKg()));
        assertEquals("Bilico", b.descrizione());
        assertEquals(null, b.volumeM3());
        assertTrue(!b.attivo());
        assertTrue(archivio.elimina(societa, "BILICO"));
        assertTrue(archivio.elimina(societa, "MOTRICE"));
        assertTrue(archivio.elenco(societa).isEmpty());
    }

    /** Imballi di eccezione per schedulazione (0.3). */
    @Test
    void eccezioniImballoPerSchedulazione() {
        JdbcEccezioniImballo archivio = new JdbcEccezioniImballo(dataSource());
        RiferimentoSchedulazione s = new RiferimentoSchedulazione("645", "10", "1");
        archivio.salva(societa, new EccezioniImballo.Eccezione(s, new BigDecimal("2000"), List.of(
                new EccezioniImballo.Parte("SACCO25", "EPL", new BigDecimal("25"), 40, new BigDecimal("1200")),
                new EccezioniImballo.Parte("BIGBAG", "IND", new BigDecimal("800"), 1, new BigDecimal("800"))), "BEPPE"));

        EccezioniImballo.Eccezione e = archivio.trova(societa, s).orElseThrow();
        assertEquals(2, e.parti().size());
        assertEquals("BIGBAG", e.parti().get(1).collo());
        assertEquals(0, new BigDecimal("2000").compareTo(e.quantitaSchedulazione()));
        assertEquals(1, archivio.tutte(societa).size());

        // si sostituisce per intero
        archivio.salva(societa, new EccezioniImballo.Eccezione(s, new BigDecimal("2000"), List.of(
                new EccezioniImballo.Parte("BIGBAG", "IND", new BigDecimal("1000"), 1, new BigDecimal("2000"))), "BEPPE"));
        assertEquals(1, archivio.trova(societa, s).orElseThrow().parti().size());

        archivio.elimina(societa, s);
        assertTrue(archivio.trova(societa, s).isEmpty());
        assertTrue(archivio.tutte(societa).isEmpty());
    }

    /** Controllo di allineamento (11/12): consegne note al flusso e giorno di creazione del Viaggio. */
    @Test
    void consegneDelFlussoEGiornoDiCreazione() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        v.bpm().get(0).registraConsegna("80000777");
        repo.salva(v);

        assertEquals(java.util.Set.of("80000777"), repo.consegneDelFlusso(societa, List.of("80000777", "80000412")));
        assertTrue(repo.consegneDelFlusso(societa, List.of()).isEmpty());
        assertEquals(java.time.LocalDate.now(), repo.trova(societa, v.id().orElseThrow()).orElseThrow().creatoIl().orElseThrow());
    }

    /** Schema 0.5: ordine di trasporto sul Viaggio e lista dei Viaggi con FO da creare. */
    @Test
    void ilRiepilogoContaIViaggiPerStatoELeListeDelBackoffice() {
        JdbcViaggioRepository repo = repository();
        repo.salva(viaggioCompleto());                       // in composizione
        Viaggio d = viaggioCompleto();
        d.ripristinaStato(StatoCarico.DISPONIBILE);
        repo.salva(d);
        Viaggio s = viaggioCompleto();
        s.bpm().get(0).registraConsegna("80000350");         // consegna senza UM, FO da creare
        s.ripristinaStato(StatoCarico.SPEDITO);
        repo.salva(s);

        var r = repo.riepilogo(societa);
        assertEquals(3, r.totale());
        assertEquals(2, r.attivi());
        assertEquals(1, r.di(StatoCarico.IN_COMPOSIZIONE));
        assertEquals(1, r.di(StatoCarico.DISPONIBILE));
        assertEquals(0, r.di(StatoCarico.IN_CARICO));
        assertEquals(1, r.di(StatoCarico.SPEDITO));
        assertEquals(1, r.uscitaMerciDaRegistrare());
        assertEquals(1, r.ordiniTrasportoDaCreare());
        assertEquals(0, repo.riepilogo("NESSUNA").totale());
    }

    @Test
    void ordineTrasportoSiConservaELaListaDiControlloLoTrova() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        v.bpm().get(0).registraConsegna("80000350");
        v.ripristinaStato(StatoCarico.SPEDITO);
        repo.salva(v);
        long id = v.id().get();
        assertTrue(repo.conOrdineTrasportoDaCreare(societa).stream().anyMatch(x -> x.id().get() == id));

        v.impostaOrdineTrasporto(new it.eone.carico.core.modello.OrdineTrasporto("6600000350",
                "fa163e2a-1c2b-1fe0-b8f3-6c1a2b3c4d5e", it.eone.carico.core.modello.OrdineTrasporto.Esito.IN_CORSO, null));
        repo.salva(v);
        assertTrue(repo.conOrdineTrasportoDaCreare(societa).stream().anyMatch(x -> x.id().get() == id), "incompleto");

        v.impostaOrdineTrasporto(new it.eone.carico.core.modello.OrdineTrasporto("6600000350",
                "fa163e2a-1c2b-1fe0-b8f3-6c1a2b3c4d5e", it.eone.carico.core.modello.OrdineTrasporto.Esito.PARZIALE,
                "tappa 2 senza unita' di trasporto"));
        repo.salva(v);
        Viaggio l = repo.trova(societa, id).orElseThrow();
        assertEquals("6600000350 (parziale)", l.ordineTrasporto().orElseThrow().descrizione());
        assertEquals("tappa 2 senza unita' di trasporto", l.ordineTrasporto().get().nota());
        assertTrue(repo.conOrdineTrasportoDaCreare(societa).stream().noneMatch(x -> x.id().get() == id));

        l.impostaOrdineTrasporto(null);
        repo.salva(l);
        assertTrue(repo.trova(societa, id).orElseThrow().ordineTrasporto().isEmpty());

        // schema 0.6: dati e revisione della richiesta di trasporto
        l.impostaFinestraCarico(java.time.LocalTime.of(8, 0), 2);
        l.impostaNoteTrasporto("Scarico con sponda");
        l.impostaRichiestaTrasporto(new Viaggio.RichiestaTrasportoEmessa(2,
                java.time.LocalDateTime.of(2026, 12, 15, 15, 40), "0123456789abcdef0123456789abcdef"));
        repo.salva(l);
        Viaggio r = repo.trova(societa, id).orElseThrow();
        assertEquals(Optional.of(java.time.LocalTime.of(8, 0)), r.oraCarico());   // schema 0.8
        assertEquals(Optional.of(2), r.oreFinestra());
        assertEquals(Optional.of("Scarico con sponda"), r.noteTrasporto());
        assertEquals(2, r.richiestaTrasporto().orElseThrow().revisione());
        assertEquals(java.time.LocalDateTime.of(2026, 12, 15, 15, 40), r.richiestaTrasporto().get().emessaIl());

        // schema 0.7: paese della targa nei dati camion
        r.impostaDatiCamion(new it.eone.carico.core.modello.DatiCamion("B123XYZ", null, null, List.of(), null, "RO"));
        repo.salva(r);
        assertEquals("RO", repo.trova(societa, id).orElseThrow().datiCamion().paeseTarga());
    }

    /** Schema 0.2: conduzione, consegna e uscita merci sul BPM, peso dichiarato sul collo; e il registro. */
    @Test
    void conduzioneConsegnaEPesoDichiaratoSiConservano() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        repo.salva(v);
        long id = v.id().get();
        long idBpm1 = v.bpm().get(0).id().get();
        v.impostaConduzione(Conduzione.MANUALE);
        v.colli().add(new Collo("MAN-" + idBpm1 + "-1-L2611A", idBpm1, 1, "L2611A", new BigDecimal("1000"),
                new BigDecimal("1043.5"), Instant.parse("2026-12-09T10:00:00Z"), true));
        v.bpm().get(0).registraConsegna("80000305");
        v.bpm().get(0).registraUscitaMerci();
        repo.salva(v);

        Viaggio l = repo.trova(societa, id).orElseThrow();
        assertEquals(Conduzione.MANUALE, l.conduzione());
        assertEquals(Optional.of("80000305"), l.bpm().get(0).consegna());
        assertTrue(l.bpm().get(0).uscitaMerci());
        assertEquals(Optional.empty(), l.bpm().get(1).consegna());
        assertTrue(l.colli().get(0).pesoDichiarato());

        // lista di lavoro del backoffice: spedito, una consegna senza uscita merci
        l.ripristinaStato(StatoCarico.SPEDITO);
        l.bpm().get(1).registraConsegna("80000306");
        repo.salva(l);
        assertTrue(repo.conUscitaMerciDaRegistrare(societa).stream().anyMatch(x -> x.id().get() == id));
        l.bpm().get(1).registraUscitaMerci();
        repo.salva(l);
        assertTrue(repo.conUscitaMerciDaRegistrare(societa).stream().noneMatch(x -> x.id().get() == id));

        new JdbcRegistro(new DataSourceSemplice(URL, System.getenv("EONE_CARICO_TEST_DB_USER"),
                System.getenv("EONE_CARICO_TEST_DB_PASSWD")))
                .annota(societa, id, idBpm1, "CONSEGNA_CREATA", "80000305", "beppe", Registro.Origine.UI);
    }

    @Test
    void eliminaCancellaIlViaggioConTuttoIlContenuto() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        repo.salva(v);
        long id = v.id().get();

        assertTrue(repo.elimina(societa, id));

        assertTrue(repo.trova(societa, id).isEmpty());
        assertTrue(repo.impegniAperti(societa).isEmpty(), "le righe tornano libere per il cruscotto");
        assertFalse(repo.elimina(societa, id), "una seconda volta non c'e' piu' niente");
    }

    @Test
    void salvataggioFallitoNonLasciaIdESiPuoRipetere() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = viaggioCompleto();
        // materiale troppo lungo per la colonna (40): l'insert della riga fallisce a meta' salvataggio
        Bpm b2 = v.bpm().get(1);
        RigaBpm cattiva = new RigaBpm(2, new RiferimentoSchedulazione("630", "000020", "0001"),
                "X".repeat(41), null, BigDecimal.ONE, "KG");
        b2.righe().add(cattiva);

        assertThrows(PersistenzaException.class, () -> repo.salva(v));
        assertTrue(v.id().isEmpty(), "rollback: il Viaggio resta senza id");
        assertTrue(v.bpm().stream().allMatch(b -> b.id().isEmpty()), "rollback: i BPM restano senza id");
        assertTrue(repo.perStato(societa, StatoCarico.IN_COMPOSIZIONE).isEmpty(), "rollback: niente nel database");

        b2.righe().remove(cattiva);
        repo.salva(v);
        assertTrue(v.id().isPresent());
        assertEquals(1, repo.perStato(societa, StatoCarico.IN_COMPOSIZIONE).size());
    }

    @Test
    void aggiornareUnViaggioInesistenteEUnErrore() {
        JdbcViaggioRepository repo = repository();
        Viaggio v = new Viaggio(societa, null);
        v.assegnaId(Long.MAX_VALUE);
        PersistenzaException e = assertThrows(PersistenzaException.class, () -> repo.salva(v));
        assertTrue(e.getMessage().contains("non trovato"), e.getMessage());
        assertFalse(repo.trova(societa, Long.MAX_VALUE).isPresent());
    }

    // ---------------------------------------------------------------- supporto

    private int contaBpmDelViaggio(long idViaggio) {
        try (Connection c = DriverManager.getConnection(URL, System.getenv("EONE_CARICO_TEST_DB_USER"),
                System.getenv("EONE_CARICO_TEST_DB_PASSWD"));
             PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM carico_core.bpm WHERE id_viaggio = ?")) {
            ps.setLong(1, idViaggio);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** DataSource minimo per i test, senza pool (in Tomcat il pool lo da' il container). */
    private record DataSourceSemplice(String url, String utente, String password) implements DataSource {
        @Override public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(url, utente, password);
        }
        @Override public Connection getConnection(String u, String p) throws SQLException {
            return DriverManager.getConnection(url, u, p);
        }
        @Override public PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(PrintWriter out) { }
        @Override public void setLoginTimeout(int seconds) { }
        @Override public int getLoginTimeout() { return 0; }
        @Override public Logger getParentLogger() { return Logger.getGlobal(); }
        @Override public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("non supportato"); }
        @Override public boolean isWrapperFor(Class<?> iface) { return false; }
    }
}
