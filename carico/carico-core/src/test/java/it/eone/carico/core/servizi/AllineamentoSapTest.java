package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap.ConsegnaDiPosizione;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.AllineamentoSap.Anomalia;
import it.eone.carico.core.servizi.AllineamentoSap.ViaggioNonAllineato;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Controllo di allineamento del Viaggio con SAP (11/12): consegne fatte da VL01N, posizioni rifiutate o ridotte. */
class AllineamentoSapTest {

    private static final String SOC = "LAMP";
    private static final LocalDate OGGI = LocalDate.now();

    /** SAP finto con le due letture del controllo. */
    static class SapConAllineamento extends SapFinto {
        final Map<RiferimentoSchedulazione, BigDecimal> aperte = new HashMap<>();
        final List<ConsegnaDiPosizione> consegne = new ArrayList<>();
        boolean nonSupportato;

        @Override
        public Map<RiferimentoSchedulazione, BigDecimal> quantitaAncoraAperte(Collection<RiferimentoSchedulazione> s) {
            return nonSupportato ? null : aperte;
        }

        @Override
        public List<ConsegnaDiPosizione> consegneDellePosizioni(Collection<RiferimentoSchedulazione> posizioni) {
            return consegne;
        }
    }

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final SapConAllineamento sap = new SapConAllineamento();
    private final PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap,
            PreparazioneCaricoServiceTest.IMBALLI, PreparazioneCaricoServiceTest.UN_DESTINATARIO, new CalcoloStima());
    private final AllineamentoSap allineamento = new AllineamentoSap(repo, sap);

    private static final RiferimentoSchedulazione R637 = new RiferimentoSchedulazione("637", "10", "1");
    private static final RiferimentoSchedulazione R639 = new RiferimentoSchedulazione("639", "10", "1");

    private static SchedulazioneAperta sched(RiferimentoSchedulazione r, String qta) {
        return new SchedulazioneAperta(r, "1000076", "1000076", "A62915", "1120 FT 662", new BigDecimal(qta),
                new BigDecimal(qta), "KG", OGGI, "OR", "PL01", "SP01", "ZE3", "Z1", "06", "PO-" + r.ordine(), null, null);
    }

    private Viaggio viaggio() {
        Viaggio v = preparazione.nuovoViaggio(SOC, OGGI, "1000076", "1000076");
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched(R637, "200"));
        preparazione.aggiungiSchedulazione(v, v.bpm().get(0), sched(R639, "200"));
        v.ripristinaCreatoIl(OGGI.minusDays(1));
        repo.salva(v);
        sap.aperte.put(R637, new BigDecimal("200"));
        sap.aperte.put(R639, new BigDecimal("200"));
        return v;
    }

    @Test
    void unViaggioAllineatoNonHaAnomalie() {
        assertTrue(allineamento.verifica(viaggio()).isEmpty());
    }

    @Test
    void unaConsegnaFattaDaVl01nSegnalaLaRigaEBloccaIPassaggiInAvanti() {
        Viaggio v = viaggio();
        sap.aperte.put(R637, BigDecimal.ZERO);
        sap.consegne.add(new ConsegnaDiPosizione("80000412", "637", "10", OGGI));

        List<Anomalia> a = allineamento.verifica(v);

        assertEquals(1, a.size());
        assertEquals(R637, a.get(0).schedulazione());
        assertTrue(a.get(0).testo().contains("non piu' aperta"), a.get(0).testo());
        assertTrue(a.get(0).testo().contains("80000412 (aperta) creata in SAP fuori dal flusso"), a.get(0).testo());

        ViaggioNonAllineato e = assertThrows(ViaggioNonAllineato.class, () -> preparazione.rendiDisponibile(v));
        assertTrue(e.getMessage().contains("637/10/1"), e.getMessage());
        assertEquals(1, e.anomalie().size());
        assertEquals(StatoCarico.IN_COMPOSIZIONE, v.stato());
    }

    @Test
    void laQuantitaRidottaInSapSiSegnala() {
        Viaggio v = viaggio();
        sap.aperte.put(R639, new BigDecimal("150"));

        List<Anomalia> a = allineamento.verifica(v);

        assertEquals(1, a.size());
        assertTrue(a.get(0).testo().contains("150 invece di 200"), a.get(0).testo());
    }

    @Test
    void unOrdineNonTrovatoSiSegnala() {
        Viaggio v = viaggio();
        sap.aperte.remove(R639);

        assertTrue(allineamento.verifica(v).get(0).testo().contains("non trovato"));
    }

    @Test
    void leConsegneDelFlussoEQuellePiuVecchieDelViaggioNonSonoAnomalie() {
        Viaggio v = viaggio();
        // consegna nostra di un altro Viaggio sulla stessa posizione (altra schedulazione)
        Viaggio altro = preparazione.nuovoViaggio(SOC, OGGI, "1000076", "1000076");
        altro.bpm().get(0).registraConsegna("80000300");
        repo.salva(altro);
        sap.consegne.add(new ConsegnaDiPosizione("80000300", "637", "10", OGGI));
        // consegna fatta da VL01N prima che il Viaggio esistesse e gia' uscita: storia, non un'anomalia di questo Viaggio
        sap.consegne.add(new ConsegnaDiPosizione("80000100", "639", "000010", OGGI.minusDays(30), true));

        assertTrue(allineamento.verifica(v).isEmpty());
    }

    @Test
    void iBpmGiaConsegnatiDalFlussoNonSiControllano() {
        Viaggio v = viaggio();
        v.bpm().get(0).registraConsegna("80000500");
        repo.salva(v);
        sap.aperte.put(R637, BigDecimal.ZERO);

        assertTrue(allineamento.verifica(v).isEmpty());
    }

    @Test
    void senzaIlControlloNelConnettoreNonSiBloccaNiente() {
        Viaggio v = viaggio();
        sap.nonSupportato = true;
        sap.consegne.add(new ConsegnaDiPosizione("80000412", "637", "10", OGGI));

        assertTrue(allineamento.verifica(v).isEmpty());
    }

    @Test
    void ancheFcsNonIniziaUnCaricoNonAllineato() {
        Viaggio v = viaggio();
        v.ripristinaStato(StatoCarico.DISPONIBILE);
        repo.salva(v);
        sap.aperte.put(R637, BigDecimal.ZERO);
        OperazioniCaricoService operazioni = new OperazioniCaricoService(repo, sap);

        assertThrows(ViaggioNonAllineato.class, () -> operazioni.iniziaCarico(SOC, v.id().orElseThrow()));
        assertThrows(ViaggioNonAllineato.class, () -> operazioni.avviaCaricoManuale(SOC, v.id().orElseThrow(), "BEPPE"));
        assertEquals(StatoCarico.DISPONIBILE, v.stato());
    }

    @Test
    void unaConsegnaVecchiaMaAncoraApertaEUnAnomalia() {
        Viaggio v = viaggio();
        // prova del 4/12 rimasta senza uscita merci: impegna la partita anche se e' piu' vecchia del Viaggio
        sap.consegne.add(new ConsegnaDiPosizione("80000290", "637", "10", OGGI.minusDays(8), false));

        List<Anomalia> a = allineamento.verifica(v);

        assertEquals(1, a.size());
        assertTrue(a.get(0).testo().contains("80000290 (aperta)"), a.get(0).testo());
    }
}
