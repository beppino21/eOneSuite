package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.EccezioniImballo;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** L'imballo si cambia finche' la riga non e' trasmessa al magazzino (15/12). */
class ImballoBloccatoTest {

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, new SapFinto(),
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());

    private static SchedulazioneAperta sched(String ordine) {
        return new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", "1"), "1000076", "1000076",
                "A62915", "1120 FT 662", new BigDecimal("900"), new BigDecimal("900"), "KG", LocalDate.of(2026, 12, 15),
                "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null);
    }

    @Test
    void liberaFinoAllaTrasmissioneAlMagazzinoPoiBloccata() {
        Viaggio v = preparazione.nuovoViaggio("LAMP", LocalDate.of(2026, 12, 15), "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched("700"));
        repo.salva(v);
        var rif = new RiferimentoSchedulazione("700", "10", "1");
        assertTrue(preparazione.motivoImballoBloccato("LAMP", rif).isEmpty(), "in composizione e BPM 0: libera");

        v.bpm().get(0).ripristinaStatoPreparazione(StatoPreparazione.DA_PREPARARE);   // trasmesso a FCS
        repo.salva(v);
        assertTrue(preparazione.motivoImballoBloccato("LAMP", rif).orElse("").contains("trasmessa al magazzino"));
        var e = assertThrows(TransizioneNonAmmessa.class, () -> preparazione.impostaEccezione("LAMP", rif,
                new BigDecimal("900"), List.of(new EccezioniImballo.Parte("X5", "EPL", new BigDecimal("500"), 2,
                        new BigDecimal("900"))), "beppe"));
        assertTrue(e.getMessage().contains("non modificabile"), e.getMessage());
        assertThrows(TransizioneNonAmmessa.class, () -> preparazione.eliminaEccezione("LAMP", rif));
    }
}
