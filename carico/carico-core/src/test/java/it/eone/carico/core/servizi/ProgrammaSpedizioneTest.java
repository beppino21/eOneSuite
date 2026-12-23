package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoCarico;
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
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Programma spedizione (17/12): Viaggi da spedire nel periodo, per giorno e ora di carico. */
class ProgrammaSpedizioneTest {

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapFinto sap = new SapFinto() {
        @Override public Map<String, it.eone.carico.core.porte.ConnettoreSap.DatiClientePosizione> datiClienteDellePosizioni(
                Collection<RiferimentoSchedulazione> posizioni) {
            return Map.of("701/10", new it.eone.carico.core.porte.ConnettoreSap.DatiClientePosizione("PO-9", "", "", "002", "S1120"));
        }
        @Override public Map<String, IndirizzoSpedizione> indirizzi(Collection<String> codici) {
            return Map.of("1000076", new IndirizzoSpedizione("1000076", "Rossi Spa", "Via Roma 1", "42015", "Correggio", "RE", "IT"),
                    "22", new IndirizzoSpedizione("22", "Trasporti Bianchi Srl", "Via Emilia 5", "42100", "Reggio Emilia", "RE", "IT"));
        }
    };
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final GestioneViaggiService viaggi = new GestioneViaggiService(repo, preparazione);

    private Viaggio viaggio(LocalDate data, String ordine, LocalTime ora) {
        Viaggio v = preparazione.nuovoViaggio("LAMP", data, "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), new SchedulazioneAperta(
                new RiferimentoSchedulazione(ordine, "10", "1"), "1000076", "1000076", "A62915", "1120 FT 662",
                new BigDecimal("900"), new BigDecimal("900"), "KG", data, "OR", "PL01", "SP01", null, "ZI004", "06",
                null, null, null));
        v.impostaVettori("22", null);
        v.impostaMezzo(new Mezzo("BIL", new BigDecimal("24000"), 33));
        v.impostaFinestraCarico(ora, null);
        repo.salva(v);
        return v;
    }

    @Test
    void soloIViaggiDaSpedireNelPeriodoPerGiornoEOraDiCarico() {
        LocalDate domani = LocalDate.of(2026, 12, 18);
        Viaggio pomeriggio = viaggio(domani, "701", LocalTime.of(14, 0));
        Viaggio mattina = viaggio(domani, "702", LocalTime.of(8, 0));
        Viaggio dopo = viaggio(domani.plusDays(2), "703", null);
        viaggio(domani.plusDays(10), "704", null);                 // fuori periodo
        Viaggio spedito = viaggio(domani, "705", null);
        spedito.ripristinaStato(StatoCarico.SPEDITO);
        repo.salva(spedito);
        viaggi.usaFinestraCarico(LocalTime.of(10, 0), 2);

        var p = viaggi.programmaSpedizione("LAMP", domani, domani.plusDays(6));

        assertEquals(List.of(mattina.id().get(), pomeriggio.id().get(), dopo.id().get()),
                p.viaggi().stream().map(v -> v.dati().idViaggio()).toList(), "giorno, poi ora (vuota = quella del file)");
        var primo = p.viaggi().get(0);
        assertEquals("8:00-10:00", primo.finestra());
        assertEquals("10:00-12:00", p.viaggi().get(2).finestra(), "ora predefinita del file");
        assertEquals("Rossi Spa", primo.dati().tappe().get(0).nomeDestinatario());
        assertEquals(new BigDecimal("24000"), primo.portataKg());
        assertTrue(primo.stato().startsWith("0 "), "stato del Viaggio: " + primo.stato());
        assertThrows(TransizioneNonAmmessa.class, () -> viaggi.programmaSpedizione("LAMP", domani, domani.minusDays(1)));
    }

    @Test
    void ilPeriodoPropostoPartaDaDomaniPerIGiorniDelFile() {
        var g = new GestioneViaggiService(new RepositoryInMemoria(), new PreparazioneCaricoService(new RepositoryInMemoria(),
                new SapFinto(), PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO,
                new it.eone.carico.core.regole.CalcoloStima()));
        java.time.LocalDate oggi = java.time.LocalDate.of(2026, 12, 18);
        var p = g.periodoProgrammaProposto(oggi);
        org.junit.jupiter.api.Assertions.assertEquals(java.time.LocalDate.of(2026, 12, 19), p[0]);
        org.junit.jupiter.api.Assertions.assertEquals(java.time.LocalDate.of(2026, 12, 25), p[1], "di base 7 giorni");
        g.usaGiorniProgramma(1);
        p = g.periodoProgrammaProposto(oggi);
        org.junit.jupiter.api.Assertions.assertEquals(p[0], p[1], "da domani a domani");
        g.usaGiorniProgramma(null);
        org.junit.jupiter.api.Assertions.assertEquals(java.time.LocalDate.of(2026, 12, 25), g.periodoProgrammaProposto(oggi)[1]);
    }

    @Test
    void ilProgrammaCompattoHaUnaRigaPerPosizioneConLePartiteSotto() {
        LocalDate domani = LocalDate.of(2026, 12, 18);
        Viaggio v = viaggio(domani, "701", LocalTime.of(14, 0));
        var riga = v.bpm().get(0).righe().get(0);
        riga.partite().add(new it.eone.carico.core.modello.PartitaBpm("M7H61211", new BigDecimal("600"), true));
        riga.partite().add(new it.eone.carico.core.modello.PartitaBpm("M7H60914", new BigDecimal("300"), true));
        repo.salva(v);
        viaggio(domani.plusDays(1), "702", null);
        viaggi.usaFinestraCarico(LocalTime.of(10, 0), 2);

        var p = viaggi.programmaCompatto("LAMP", domani, domani.plusDays(6));

        assertEquals(2, p.viaggi().size());
        var primo = p.viaggi().get(0);
        assertEquals(LocalTime.of(14, 0), primo.oraCarico());
        assertEquals(LocalTime.of(10, 0), p.viaggi().get(1).oraCarico(), "ora predefinita del file");
        assertEquals("22", primo.vettore(), "senza anagrafica vettori resta il codice; con l'anagrafica il nome");
        var r = primo.righe().get(0);
        assertEquals("701", r.ordine());
        assertEquals("Rossi Spa", r.nomeCommittente());
        assertEquals("Correggio", r.localita());
        assertEquals("RE", r.provincia());
        assertEquals("PO-9", r.ordineCliente());
        assertEquals("002", r.ufficioVendite());
        assertEquals("S", r.famiglia(), "primo carattere del gruppo merci");
        assertEquals(2, r.partite().size());
        assertEquals("H", r.partite().get(0).linea(), "terzo carattere del lotto");
        assertEquals("", p.viaggi().get(1).righe().get(0).famiglia(), "ordine senza dati: vuoto");
        assertEquals("", it.eone.carico.core.stampe.DocumentiCarico.linea("M7"));
    }
}
