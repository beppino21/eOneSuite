package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.DatiClientePosizione;
import it.eone.carico.core.porte.ConnettoreSap.IndirizzoSpedizione;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import it.eone.carico.core.stampe.DocumentiCarico;
import it.eone.carico.core.stampe.Pallet;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DocumentiCaricoTest {

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapFinto sap = new SapFinto() {
        @Override public Map<String, IndirizzoSpedizione> indirizzi(Collection<String> codici) {
            return Map.of("1000076", new IndirizzoSpedizione("1000076", "Rossi Spa", "Via Roma 1", "42015", "Correggio", "RE", "IT"));
        }
        @Override public Map<String, DatiClientePosizione> datiClienteDellePosizioni(Collection<RiferimentoSchedulazione> p) {
            return Map.of("637/10", new DatiClientePosizione("PO-55", "CLI-A62915", "F-4711"));
        }
    };
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());

    private static SchedulazioneAperta sched(String ordine, String sched, String kg) {
        return new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", sched), "1000076", "1000076",
                "A62915", "1120 FT 662", new BigDecimal(kg), new BigDecimal(kg), "KG", LocalDate.of(2026, 12, 10),
                "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null);
    }

    @Test
    void palletDivisiTraLePartiteInProporzioneAlmenoUnoCiascuna() {
        var p = Pallet.perPartita(List.of(new PartitaBpm("A", new BigDecimal("1200"), true),
                new PartitaBpm("B", new BigDecimal("800"), true)), 3);
        assertEquals(Map.of("A", 2, "B", 1), p);
        var piccola = Pallet.perPartita(List.of(new PartitaBpm("A", new BigDecimal("1990"), true),
                new PartitaBpm("B", new BigDecimal("10"), true)), 4);
        assertEquals(Map.of("A", 3, "B", 1), piccola, "anche la partita piccola ha il suo pallet");
        assertEquals(Map.of("", 2), Pallet.perPartita(List.of(), 2), "senza partite: un solo gruppo");
    }

    @Test
    void compostoDelMistoParteperParteConColliEPalletDellaStima() {
        var sacco = new it.eone.carico.core.modello.Imballo("Z5BB", new BigDecimal("500"), 2, "EPL", null, null);
        var octabin = new it.eone.carico.core.modello.Imballo("Z9OC", new BigDecimal("200"), 1, "EPL", null, null);
        var misto = new it.eone.carico.core.modello.EsitoImballo.Eccezione(List.of(
                new it.eone.carico.core.modello.EsitoImballo.Parte(sacco, new BigDecimal("1000")),
                new it.eone.carico.core.modello.EsitoImballo.Parte(octabin, new BigDecimal("200"))));
        var c = it.eone.carico.core.stampe.ComposizioneImballo.di(misto);
        assertEquals(2, c.size());
        assertEquals("Z5BB", c.get(0).imballo());
        assertEquals(2, c.get(0).colli());
        assertEquals(1, c.get(0).pallet());
        assertEquals(1, c.get(1).colli());
        assertEquals(1, c.get(1).pallet());
        assertEquals(List.of(), it.eone.carico.core.stampe.ComposizioneImballo.di(
                new it.eone.carico.core.modello.EsitoImballo.Eccezione(List.of(
                        new it.eone.carico.core.modello.EsitoImballo.Parte(sacco, new BigDecimal("1000"))))),
                "un'eccezione con un solo imballo non e' un misto: basta il codice");
    }

    @Test
    void buonoConTappeNomiEIndirizziEdEtichettePerPallet() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 15), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("637", "1", "900"));
        v.bpm().get(0).ripristinaStatoPreparazione(it.eone.carico.core.modello.StatoPreparazione.COMPLETO);  // merce in stock
        repo.salva(v);
        DocumentiCarico d = new DocumentiCarico(sap, null);

        var b = d.buono(v);
        assertEquals(1, b.tappe().size());
        assertEquals("Rossi Spa", b.tappe().get(0).nomeDestinatario());
        assertEquals("Via Roma 1, 42015 Correggio (RE) IT", b.tappe().get(0).indirizzo());
        assertEquals(0, new BigDecimal("900").compareTo(b.quantita()));

        var e = d.etichette(v, null, null);
        int pallet = Math.max(1, v.bpm().get(0).righe().get(0).stima().map(s -> s.pallet()).orElse(1));
        assertEquals(pallet, e.size(), "un'etichetta (foglio) per pallet");
        assertEquals("PO-55", e.get(0).ordineCliente());
        assertEquals("CLI-A62915", e.get(0).codiceMaterialeCliente());
        assertEquals("Rossi Spa", e.get(0).cliente());
        assertEquals("F-4711", e.get(0).codiceFornitore(), "Cod. forn.: come il cliente conosce Lamplast");
        assertEquals(String.valueOf(v.bpm().get(0).id().orElseThrow()), e.get(0).codiceABarre(), "barcode = id BPM");
        assertThrows(TransizioneNonAmmessa.class, () -> d.etichette(v, 999_999L, null));
    }

    @Test
    void buonoEdEtichetteSoloConLaMerceInStock() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 15), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("637", "1", "900"));
        repo.salva(v);
        DocumentiCarico d = new DocumentiCarico(sap, null);
        assertEquals(it.eone.carico.core.modello.StatoPreparazione.INCOMPLETO, v.bpm().get(0).statoPreparazione());
        var e = assertThrows(TransizioneNonAmmessa.class, () -> d.buono(v));
        assertTrue(e.getMessage().contains("in stock"), e.getMessage());
        assertThrows(TransizioneNonAmmessa.class, () -> d.etichette(v, null, null));
        assertFalse(DocumentiCarico.coperto(v.bpm()));
    }

    @Test
    void tappeSenzaFreightUnitPerCondizioneDiSpedizione() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 15), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("675", "1", "900"));
        repo.salva(v);
        SapFinto conCondizioni = new SapFinto() {
            @Override public Map<String, String> condizioniSpedizione(Collection<String> ordini) {
                return Map.of("675", "10");
            }
        };
        GestioneViaggiService g = new GestioneViaggiService(repo, new PreparazioneCaricoService(repo, conCondizioni,
                PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima()));
        assertTrue(g.tappeSenzaTrasporto(v).isEmpty(), "senza configurazione nessun avviso");
        g.usaCondizioniTrasporto(java.util.Set.of("05", "06"));
        var t = g.tappeSenzaTrasporto(v);
        assertEquals(1, t.size());
        assertTrue(t.get(0).contains("ordine 675 (condizione 10)"), t.get(0));
    }
}
