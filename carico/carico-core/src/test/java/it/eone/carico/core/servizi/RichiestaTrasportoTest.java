package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap.IndirizzoSpedizione;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Richiesta di trasporto (15/12): dati per il vettore, date di consegna per tappa, revisioni. */
class RichiestaTrasportoTest {

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final Map<RiferimentoSchedulazione, LocalDate> date = new HashMap<>();
    private final SapFinto sap = new SapFinto() {
        @Override public Map<String, IndirizzoSpedizione> indirizzi(Collection<String> codici) {
            return Map.of("1000076", new IndirizzoSpedizione("1000076", "Rossi Spa", "Via Roma 1", "42015", "Correggio", "RE", "IT"),
                    "22", new IndirizzoSpedizione("22", "Trasporti Bianchi Srl", "Via Emilia 5", "42100", "Reggio Emilia", "RE", "IT"));
        }
        @Override public Map<RiferimentoSchedulazione, LocalDate> dateConsegna(Collection<RiferimentoSchedulazione> s) {
            return date;
        }
    };
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final GestioneViaggiService viaggi = new GestioneViaggiService(repo, preparazione);

    private static SchedulazioneAperta sched(String ordine, String s, String kg) {
        return new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", s), "1000076", "1000076",
                "A62915", "1120 FT 662", new BigDecimal(kg), new BigDecimal(kg), "KG", LocalDate.of(2026, 12, 18),
                "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null);
    }

    private Viaggio viaggio() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 17), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("637", "1", "900"));
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("638", "1", "500"));
        v.impostaVettori("22", null);
        v.impostaMezzo(new Mezzo("BIL", new BigDecimal("24000"), 33));
        repo.salva(v);
        return v;
    }

    @Test
    void datiPerIlVettoreSenzaStockEConDateDalAl() {
        Viaggio v = viaggio();
        date.put(new RiferimentoSchedulazione("637", "10", "1"), LocalDate.of(2026, 12, 18));
        date.put(new RiferimentoSchedulazione("638", "10", "1"), LocalDate.of(2026, 12, 19));
        viaggi.usaFinestraCarico(java.time.LocalTime.of(8, 0), null);

        var r = viaggi.emettiRichiestaTrasporto("LAMP", v.id().orElseThrow());

        assertEquals(1, r.revisione());
        assertEquals("Trasporti Bianchi Srl", r.nomeVettore());
        assertTrue(r.indirizzoVettore().contains("Reggio Emilia"));
        assertEquals("8:00-10:00", r.finestraCarico(), "ora dal file, ampiezza di base 2 ore");
        assertEquals(1, r.tappe().size());
        var t = r.tappe().get(0);
        assertEquals("Rossi Spa", t.nome());
        assertEquals(LocalDate.of(2026, 12, 18), t.consegnaDal());
        assertEquals(LocalDate.of(2026, 12, 19), t.consegnaAl());
        assertTrue(t.pallet() > 0);
        assertEquals("BIL", r.mezzo(), "senza anagrafica mezzi: il codice");
    }

    @Test
    void stessaRevisioneSeNienteCambiaLaSuccessivaSeIlViaggioCambia() {
        Viaggio v = viaggio();
        long id = v.id().orElseThrow();
        var r1 = viaggi.emettiRichiestaTrasporto("LAMP", id);
        assertTrue(viaggi.richiestaDaRimandare(v).isEmpty());

        var r1bis = viaggi.emettiRichiestaTrasporto("LAMP", id);
        assertEquals(1, r1bis.revisione(), "ristampa: stessa revisione");
        assertEquals(r1.emessaIl(), r1bis.emessaIl());

        v.impostaNoteTrasporto("Scarico con sponda idraulica");
        repo.salva(v);
        assertTrue(viaggi.richiestaDaRimandare(v).orElse("").startsWith("rev. 1 del"));

        var r2 = viaggi.emettiRichiestaTrasporto("LAMP", id);
        assertEquals(2, r2.revisione());
        assertEquals("Scarico con sponda idraulica", r2.note());
        assertTrue(viaggi.richiestaDaRimandare(v).isEmpty());
    }

    @Test
    void senzaVettoreNonSiEmetteESenzaDateDaConfermare() {
        Viaggio v = viaggio();
        var r = viaggi.emettiRichiestaTrasporto("LAMP", v.id().orElseThrow());
        assertNull(r.tappe().get(0).consegnaDal());   // SAP non le da': il PDF scrive "da confermare"

        v.impostaVettori(null, null);
        repo.salva(v);
        var e = assertThrows(TransizioneNonAmmessa.class, () -> viaggi.emettiRichiestaTrasporto("LAMP", v.id().get()));
        assertTrue(e.getMessage().contains("vettore"));
    }

    @Test
    void oraEAmpiezzaDelViaggioPrevalgonoSuQuelleDelFileECambianoLaRevisione() {
        Viaggio v = viaggio();
        viaggi.usaFinestraCarico(java.time.LocalTime.of(8, 0), 2);
        var prima = viaggi.emettiRichiestaTrasporto("LAMP", v.id().orElseThrow());
        assertEquals("8:00-10:00", prima.finestraCarico());

        v.impostaFinestraCarico(java.time.LocalTime.of(13, 30), 3);
        repo.salva(v);
        assertTrue(viaggi.richiestaDaRimandare(v).isPresent(), "la finestra e' cambiata: da rimandare");
        var dopo = viaggi.emettiRichiestaTrasporto("LAMP", v.id().orElseThrow());
        assertEquals("13:30-16:30", dopo.finestraCarico());
        assertEquals(2, dopo.revisione());

        v.impostaFinestraCarico(null, null);
        viaggi.usaFinestraCarico(null, null);
        assertEquals("", viaggi.finestraCarico(v), "senza ora: da concordare");
    }

    @Test
    void laFinestraDelVettoreSiProponeMaIlViaggioVince() {
        Viaggio v = viaggio();   // vettore "22"
        viaggi.usaFinestraCarico(java.time.LocalTime.of(8, 0), 2);
        var archivio = it.eone.carico.core.persistenza.VettoriRepository.inMemoria();
        viaggi.usaVettori(archivio);
        archivio.salva("LAMP", new it.eone.carico.core.modello.AnagraficaVettore("22", "Spidy Mondo", null, true,
                java.time.LocalTime.of(14, 0), null));

        assertEquals(java.time.LocalTime.of(14, 0), viaggi.oraCaricoProposta(v), "ora del vettore");
        assertEquals(2, viaggi.oreFinestraProposte(v), "ampiezza vuota nel vettore: quella del file");
        assertEquals("14:00-16:00", viaggi.finestraCarico(v));

        archivio.salva("LAMP", new it.eone.carico.core.modello.AnagraficaVettore("22", "Spidy Mondo", null, true, null, 4));
        assertEquals("8:00-12:00", viaggi.finestraCarico(v), "ora del file, ampiezza del vettore");

        v.impostaFinestraCarico(java.time.LocalTime.of(6, 30), null);
        assertEquals("6:30-10:30", viaggi.finestraCarico(v), "l'ora editata nel Viaggio vince, l'ampiezza resta del vettore");
        v.impostaFinestraCarico(java.time.LocalTime.of(6, 30), 1);
        assertEquals("6:30-7:30", viaggi.finestraCarico(v));

        v.impostaFinestraCarico(null, null);
        v.impostaVettori("1000123", null);   // vettore senza anagrafica: valgono quelle del file
        assertEquals("8:00-10:00", viaggi.finestraCarico(v));

        // la proposta per riempire la testata quando si sceglie il vettore
        assertEquals(new GestioneViaggiService.FinestraProposta(java.time.LocalTime.of(8, 0), 4),
                viaggi.finestraProposta("LAMP", "22"));
        assertEquals(new GestioneViaggiService.FinestraProposta(java.time.LocalTime.of(8, 0), 2),
                viaggi.finestraProposta("LAMP", ""));
    }
}
