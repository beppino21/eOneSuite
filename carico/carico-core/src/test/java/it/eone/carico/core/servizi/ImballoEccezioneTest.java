package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.EccezioniImballo;
import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.porte.RisolutoreImballi;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Imballo di eccezione per schedulazione (12/12): cambio e divisione su piu' imballi dal cruscotto. */
class ImballoEccezioneTest {

    private static final String SOC = "LAMP";
    private static final FiltroSchedulazioni TUTTO = new FiltroSchedulazioni(SOC, null, null, null, null, null, null, null, null);
    private static final RiferimentoSchedulazione R645 = new RiferimentoSchedulazione("645", "10", "1");

    /** Anagrafica: sacco da 25 kg, 40 per bancale EPL. Colli SACCO25/BIGBAG, bancali EPL/IND con le tare. */
    static final RisolutoreImballi IMBALLI = new RisolutoreImballi() {
        private final Map<String, BigDecimal> colli = Map.of("SACCO25", new BigDecimal("0.15"), "BIGBAG", new BigDecimal("3"));
        private final Map<String, BigDecimal> bancali = Map.of("EPL", new BigDecimal("25"), "IND", new BigDecimal("30"));

        @Override
        public EsitoImballo risolvi(String societa, String cliente, String materiale) {
            return PreparazioneCaricoServiceTest.IMBALLI.risolvi(societa, cliente, materiale);
        }

        @Override public List<String> colli() { return List.of("BIGBAG", "SACCO25"); }
        @Override public List<String> bancali() { return List.of("EPL", "IND"); }

        @Override
        public EsitoImballo componi(String collo, String bancale, BigDecimal qpc, int cpb) {
            BigDecimal t1 = colli.get(collo);
            BigDecimal t2 = bancali.get(bancale);
            if (t1 == null) return new EsitoImballo.Mancante("Tara mancante per il collo '" + collo + "'");
            if (t2 == null) return new EsitoImballo.Mancante("Tara mancante per il bancale '" + bancale + "'");
            return new EsitoImballo.Risolto(new Imballo(collo + bancale, qpc, cpb, bancale, t1, t2, collo), EsitoImballo.Origine.SPECIFICO);
        }
    };

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapFinto sap = new SapFinto();
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap, IMBALLI,
            PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final CruscottoService cruscotto = new CruscottoService(repo, sap, preparazione, PreparazioneCaricoServiceTest.UN_DESTINATARIO);

    {
        preparazione.usaEccezioni(EccezioniImballo.inMemoria());
    }

    private static SchedulazioneAperta sched(RiferimentoSchedulazione r, String qta) {
        return new SchedulazioneAperta(r, "1000076", "1000076", "A62915", "1120 FT 662", new BigDecimal(qta),
                new BigDecimal(qta), "KG", LocalDate.parse("2026-12-15"), "ZOC", "PL01", "SP01", "ZE3", "Z1", "06", "PO", null, null);
    }

    private static EccezioniImballo.Parte parte(String collo, String bancale, String qpc, int cpb, String qta) {
        return new EccezioniImballo.Parte(collo, bancale, new BigDecimal(qpc), cpb, new BigDecimal(qta));
    }

    @Test
    void unImballoCambiatoValeNelCruscottoAlPostoDellAnagrafica() {
        sap.aperte.add(sched(R645, "2000"));
        preparazione.impostaEccezione(SOC, R645, new BigDecimal("2000"), List.of(parte("BIGBAG", "IND", "1000", 1, "2000")), "BEPPE");

        RigaCruscotto r = cruscotto.righe(TUTTO).get(0);

        EsitoImballo.Eccezione e = (EsitoImballo.Eccezione) r.imballo();
        assertEquals("BIGBAGIND", e.codice());
        // 2 big bag da 1000 kg, uno per bancale: 2 pallet; lordo 2000 + 2*3 + 2*30
        assertEquals(Integer.valueOf(2), r.pallet().orElseThrow());
        assertEquals(0, new BigDecimal("2066").compareTo(r.pesoLordoStimatoKg().orElseThrow()));
    }

    @Test
    void divisaSuDueImballiLaStimaSommaLeParti() {
        sap.aperte.add(sched(R645, "2000"));
        preparazione.impostaEccezione(SOC, R645, new BigDecimal("2000"), List.of(
                parte("SACCO25", "EPL", "25", 40, "1000"), parte("BIGBAG", "IND", "1000", 1, "1000")), "BEPPE");

        RigaCruscotto r = cruscotto.righe(TUTTO).get(0);

        assertEquals("Misto", ((EsitoImballo.Eccezione) r.imballo()).codice());
        // 40 sacchi su 1 pallet + 1 big bag su 1 pallet: 2 pallet (pallet misti non si combinano)
        assertEquals(Integer.valueOf(2), r.pallet().orElseThrow());
        // lordo: 1000 + 40*0.15 + 25  +  1000 + 3 + 30
        assertEquals(0, new BigDecimal("2064").compareTo(r.pesoLordoStimatoKg().orElseThrow()));
    }

    @Test
    void laSommaDellePartiDeveDareLaQuantita() {
        TransizioneNonAmmessa e = assertThrows(TransizioneNonAmmessa.class, () -> preparazione.impostaEccezione(SOC, R645,
                new BigDecimal("2000"), List.of(parte("SACCO25", "EPL", "25", 40, "1500")), "BEPPE"));
        assertTrue(e.getMessage().contains("1500"), e.getMessage());
        assertTrue(preparazione.eccezioni().tutte(SOC).isEmpty());
    }

    @Test
    void unaTaraMancanteRifiutaLEccezione() {
        TransizioneNonAmmessa e = assertThrows(TransizioneNonAmmessa.class, () -> preparazione.impostaEccezione(SOC, R645,
                new BigDecimal("2000"), List.of(parte("FUSTO", "EPL", "200", 4, "2000")), "BEPPE"));
        assertTrue(e.getMessage().contains("FUSTO"), e.getMessage());
    }

    @Test
    void seInSapCambiaLaQuantitaLEccezioneVaRivista() {
        preparazione.impostaEccezione(SOC, R645, new BigDecimal("2000"), List.of(parte("BIGBAG", "IND", "1000", 1, "2000")), "BEPPE");
        sap.aperte.add(sched(R645, "1800"));

        RigaCruscotto r = cruscotto.righe(TUTTO).get(0);

        assertTrue(r.imballo() instanceof EsitoImballo.Mancante m && m.motivo().contains("da 2000 a 1800"), String.valueOf(r.imballo()));
        assertTrue(r.stima().isEmpty(), "nessun peso calcolato su un'eccezione che non quadra");
    }

    @Test
    void laRigaGiaInUnViaggioInComposizioneSiRicalcola() {
        sap.aperte.add(sched(R645, "2000"));
        Viaggio v = cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-15"), cruscotto.righe(TUTTO));
        assertEquals("SACCO25", ((EsitoImballo.Risolto) riga(v).imballo().orElseThrow()).imballo().codice());

        preparazione.impostaEccezione(SOC, R645, new BigDecimal("2000"), List.of(parte("BIGBAG", "IND", "1000", 1, "2000")), "BEPPE");

        RigaBpm r = riga(repo.trova(SOC, v.id().orElseThrow()).orElseThrow());
        assertTrue(r.imballo().orElseThrow() instanceof EsitoImballo.Eccezione);
        assertEquals(2, r.stima().orElseThrow().pallet());

        preparazione.eliminaEccezione(SOC, R645);
        assertTrue(riga(repo.trova(SOC, v.id().orElseThrow()).orElseThrow()).imballo().orElseThrow() instanceof EsitoImballo.Risolto);
    }

    @Test
    void unViaggioGiaAvviatoNonSiTocca() {
        sap.aperte.add(sched(R645, "2000"));
        Viaggio v = cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-15"), cruscotto.righe(TUTTO));
        v.ripristinaStato(StatoCarico.DISPONIBILE);
        repo.salva(v);

        // dal 15/12: oltre la composizione la riga e' gia' dal magazzino, l'imballo non si cambia (prima si salvava
        // l'eccezione senza toccare il Viaggio, e i due restavano disallineati)
        org.junit.jupiter.api.Assertions.assertThrows(it.eone.carico.core.modello.TransizioneNonAmmessa.class,
                () -> preparazione.impostaEccezione(SOC, R645, new BigDecimal("2000"),
                        List.of(parte("BIGBAG", "IND", "1000", 1, "2000")), "BEPPE"));

        assertTrue(preparazione.eccezioni().trova(SOC, R645).isEmpty());
        assertTrue(riga(repo.trova(SOC, v.id().orElseThrow()).orElseThrow()).imballo().orElseThrow() instanceof EsitoImballo.Risolto);
    }

    @Test
    void unaRigaCompostaDopoLEccezioneLaPrendeSubito() {
        sap.aperte.add(sched(R645, "2000"));
        preparazione.impostaEccezione(SOC, R645, new BigDecimal("2000"), List.of(
                parte("SACCO25", "EPL", "25", 40, "1000"), parte("BIGBAG", "IND", "1000", 1, "1000")), "BEPPE");

        Viaggio v = cruscotto.componiViaggio(SOC, LocalDate.parse("2026-12-15"), cruscotto.righe(TUTTO));

        assertEquals(2, ((EsitoImballo.Eccezione) riga(v).imballo().orElseThrow()).parti().size());
    }

    private static RigaBpm riga(Viaggio v) {
        return v.bpm().get(0).righe().get(0);
    }
}
