package it.eone.carico.ui;

import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloCopertura.Copertura;
import it.eone.carico.core.regole.CalcoloCopertura.Schedulazione;
import it.eone.carico.core.regole.EsitoCopertura;
import it.eone.carico.core.servizi.RigaCruscotto;
import it.eone.carico.ui.CruscottoModello.Raggruppamento;
import it.eone.carico.ui.CruscottoModello.Voce;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CruscottoModelloTest {

    /** Fonte in memoria: restituisce le righe e registra le composizioni; puo' rifiutare. */
    static class FonteFinta implements FonteCruscotto {
        final List<RigaCruscotto> righe = new ArrayList<>();
        final List<List<RigaCruscotto>> composte = new ArrayList<>();
        FiltroSchedulazioni ultimoFiltro;
        boolean rifiuta;

        @Override
        public java.util.Map<String, String> nomiDestinatari(java.util.Collection<String> codici) {
            return java.util.Map.of("1000099", "CERAMICA DEL SECCHIA SPA");
        }

        @Override
        public List<RigaCruscotto> righe(FiltroSchedulazioni filtro) {
            ultimoFiltro = filtro;
            return List.copyOf(righe);
        }

        @Override
        public Viaggio componiViaggio(String societa, LocalDate dataCarico, List<RigaCruscotto> scelte) {
            if (rifiuta) {
                throw new TransizioneNonAmmessa("ordine 710: destinatario diverso");
            }
            composte.add(scelte);
            righe.removeAll(scelte);
            return new Viaggio(societa, dataCarico);
        }
    }

    private static RigaCruscotto riga(String ordine, String dest, String zona, String data, String kg,
                                      EsitoCopertura esito, Integer pallet, String lordo) {
        SchedulazioneAperta s = new SchedulazioneAperta(new RiferimentoSchedulazione(ordine, "10", "1"), "1000076", dest,
                "A62915", "1120 FT 662", new BigDecimal(kg), new BigDecimal(kg), "KG", LocalDate.parse(data), "OR",
                "PL01", "SP01", null, zona, "06", "PO-" + ordine, null, null);
        Copertura c = new Copertura(new Schedulazione(s.riferimento(), s.dataConsegna(), s.quantitaDaCaricare()), esito,
                esito == EsitoCopertura.COPERTA ? Optional.of(new PartitaBpm("P-" + ordine, new BigDecimal(kg), true)) : Optional.empty(),
                List.of(), BigDecimal.ZERO);
        Optional<StimaCarico> stima = pallet == null ? Optional.empty()
                : Optional.of(new StimaCarico(1, pallet, new BigDecimal(kg), Optional.of(new BigDecimal(lordo))));
        return new RigaCruscotto(s, c, BigDecimal.ZERO, stima);
    }

    private final FonteFinta fonte = new FonteFinta();
    private final CruscottoModello m = new CruscottoModello(fonte, "LAMP", "PL01");

    {
        fonte.righe.add(riga("700", "1000099", "ZI004", "2026-12-04", "300", EsitoCopertura.COPERTA, 1, "325"));
        fonte.righe.add(riga("701", "1000099", "ZI004", "2026-12-10", "500", EsitoCopertura.ATTENZIONE_PIU_PARTITE, 1, "530"));
        fonte.righe.add(riga("710", "1000076", "ZE001", "2026-12-11", "500", EsitoCopertura.SCOPERTA, null, null));
    }

    @Test
    void iFiltriVuotiNonFiltranoELoStabilimentoPredefinitoSi() {
        m.setCommittente("  ");
        m.setZona(" ZI004 ");
        m.carica();

        assertEquals("PL01", fonte.ultimoFiltro.stabilimento());
        assertNull(fonte.ultimoFiltro.committente());
        assertEquals("ZI004", fonte.ultimoFiltro.zona());
        assertEquals("LAMP", fonte.ultimoFiltro.societa());
    }

    @Test
    void senzaRaggruppamentoLeVociSonoLeRighe() {
        m.carica();
        List<Voce> v = m.voci();
        assertEquals(3, v.size());
        assertTrue(v.stream().noneMatch(Voce::isGruppo));
    }

    @Test
    void perZonaOgniGruppoPrecedeLeSueRighe() {
        m.carica();
        m.setRaggruppamento(Raggruppamento.ZONA);
        List<Voce> v = m.voci();

        assertEquals(5, v.size());
        assertTrue(v.get(0).isGruppo());
        assertEquals("Zona ZI004", v.get(0).gruppo().chiave());
        assertEquals("700", v.get(1).riga().schedulazione().riferimento().ordine());
        assertTrue(v.get(3).isGruppo());
    }

    private static RigaCruscotto inCoda(RigaCruscotto r, long viaggio) {
        return new RigaCruscotto(r.schedulazione(), r.copertura(), r.stockLibero(), r.stima(), r.imballo(),
                new RigaCruscotto.InCoda(viaggio, List.of("P1")));
    }

    @Test
    void leRigheInCodaSiVedonoMaNonSiSelezionanoENonEntranoNeiTotali() {
        fonte.righe.add(inCoda(riga("720", "1000099", "ZI004", "2026-12-05", "1200", EsitoCopertura.COPERTA, 2, "1300"), 15));
        m.carica();
        m.setRaggruppamento(Raggruppamento.ZONA);
        var gruppo = m.voci().get(0).gruppo();

        assertEquals(3, gruppo.righe().size(), "la riga in coda e' nel gruppo");
        assertEquals(new BigDecimal("800"), gruppo.quantitaTotale(), "ma non nei kg del gruppo");
        assertEquals(new BigDecimal("1200"), gruppo.quantitaInCoda());
        assertEquals(1, m.righeInCoda());

        m.cambiaSelezioneGruppo(gruppo);
        assertEquals(2, m.selezionate().size(), "il gruppo seleziona solo le righe da caricare");
        assertTrue(m.isGruppoSelezionato(gruppo));

        RigaCruscotto coda = fonte.righe.get(3);
        m.seleziona(coda, true);
        assertTrue(!m.isSelezionata(coda), "una riga in coda non si seleziona");
    }

    @Test
    void unGruppoDiSoleRigheInCodaNonSiSeleziona() {
        fonte.righe.clear();
        fonte.righe.add(inCoda(riga("720", "1000099", "ZI004", "2026-12-05", "1200", EsitoCopertura.COPERTA, 2, "1300"), 15));
        m.carica();
        m.setRaggruppamento(Raggruppamento.ZONA);
        var gruppo = m.voci().get(0).gruppo();

        assertTrue(!m.isGruppoSelezionabile(gruppo));
        m.cambiaSelezioneGruppo(gruppo);
        assertTrue(m.selezionate().isEmpty());
        assertTrue(!m.isGruppoSelezionato(gruppo));
    }

    @Test
    void ilBottoneDelGruppoSelezionaETogliTutteLeSueRighe() {
        m.carica();
        m.setRaggruppamento(Raggruppamento.ZONA);
        var gruppo = m.voci().get(0).gruppo();

        m.cambiaSelezioneGruppo(gruppo);
        assertEquals(2, m.selezionate().size());
        assertTrue(m.isGruppoSelezionato(gruppo));

        m.cambiaSelezioneGruppo(gruppo);
        assertTrue(m.selezionate().isEmpty());
    }

    @Test
    void ilRiepilogoSommaQuantitaPalletELordoSeLeStimeCiSonoTutte() {
        m.carica();
        m.righe().subList(0, 2).forEach(r -> m.seleziona(r, true));

        var r = m.riepilogo();
        assertEquals(2, r.righe());
        assertEquals(0, new BigDecimal("800").compareTo(r.kg()));
        assertEquals(2, r.pallet());
        assertEquals(0, new BigDecimal("855").compareTo(r.lordoStimatoKg().orElseThrow()));
        assertEquals(1, r.nonCoperte());

        m.seleziona(m.righe().get(2), true);
        assertTrue(m.riepilogo().lordoStimatoKg().isEmpty(), "una riga senza stima: il lordo totale non si mostra");
    }

    @Test
    void unBpmPrevistoPerCommittenteEDestinatario() {
        m.carica();
        m.righe().forEach(r -> m.seleziona(r, true));

        var bpm = m.bpmPrevisti();
        assertEquals(2, bpm.size());
        assertEquals("1000099", bpm.get(0).destinatario());
        assertEquals(2, bpm.get(0).righe());
        assertEquals(0, new BigDecimal("800").compareTo(bpm.get(0).kg()));
    }

    @Test
    void componiPassaLeRigheSelezionateESvuotaLaSelezione() {
        m.carica();
        m.seleziona(m.righe().get(0), true);
        m.seleziona(m.righe().get(1), true);

        m.componi(LocalDate.parse("2026-12-12"));

        assertEquals(1, fonte.composte.size());
        assertEquals(2, fonte.composte.get(0).size());
        assertTrue(m.selezionate().isEmpty());
        assertEquals(1, m.righe().size(), "dopo la composizione il cruscotto si rilegge");
    }

    @Test
    void seIlNucleoRifiutaLaSelezioneResta() {
        m.carica();
        m.righe().forEach(r -> m.seleziona(r, true));
        fonte.rifiuta = true;

        assertThrows(TransizioneNonAmmessa.class, () -> m.componi(LocalDate.parse("2026-12-12")));
        assertEquals(3, m.selezionate().size());
    }

    @Test
    void ricaricandoLaSelezioneRestaSoloSulleRigheAncoraPresenti() {
        m.carica();
        m.righe().forEach(r -> m.seleziona(r, true));
        fonte.righe.remove(0);

        m.carica();

        assertEquals(2, m.selezionate().size());
        assertFalse(m.selezionate().stream().anyMatch(r -> r.schedulazione().riferimento().ordine().equals("700")));
    }

    @Test
    void formati() {
        assertEquals("1.300", Formati.kg(new BigDecimal("1300.4")));
        assertEquals("04/12/2026", Formati.data(LocalDate.parse("2026-12-04")));
        assertEquals("Piu' partite", Formati.copertura(EsitoCopertura.ATTENZIONE_PIU_PARTITE));
        assertEquals("", Formati.kg((BigDecimal) null));
    }

    // ------------------------------------------------------------------ ordinamento e filtro (15/12)

    private List<String> ordini() {
        return m.voci().stream().filter(v -> !v.isGruppo()).map(v -> v.riga().schedulazione().riferimento().ordine()).toList();
    }

    @Test
    void senzaRaggruppamentoSiPartePerDestinatarioPoiData() {
        fonte.righe.add(riga("705", "1000076", "ZE001", "2026-12-02", "100", EsitoCopertura.COPERTA, 1, "110"));
        m.carica();
        assertEquals(List.of("705", "710", "700", "701"), ordini());
    }

    @Test
    void ilClicSullaColonnaOrdinaEConIlRaggruppamentoOrdinaDentroIGruppi() {
        m.carica();
        m.ordina(CruscottoModello.Colonna.KG, false);
        assertEquals("700", ordini().get(2), "kg decrescenti: 500, 500, 300");

        m.setRaggruppamento(Raggruppamento.ZONA);
        m.ordina(CruscottoModello.Colonna.ORDINE, false);
        List<Voce> v = m.voci();
        assertEquals("Zona ZI004", v.get(0).gruppo().chiave(), "i gruppi restano nel loro ordine");
        assertEquals(List.of("701", "700", "710"), ordini(), "dentro il gruppo, ordine decrescente");
    }

    @Test
    void ilFiltroRestringeSenzaRileggereETieneLaSelezioneNascosta() {
        m.carica();
        m.seleziona(m.righe().get(2), true);            // 710, destinatario 1000076
        m.setFiltroTesto("  zi004 PO-701 ");
        assertEquals(List.of("701"), ordini(), "tutte le parole, maiuscole indifferenti");
        assertEquals(1, m.selezionateNascoste());
        assertEquals(1, m.selezionate().size(), "la riga nascosta resta selezionata ed entra nel Viaggio");

        m.setFiltroTesto(" ");
        assertEquals(3, ordini().size());
        assertEquals(0, m.selezionateNascoste());
    }

    @Test
    void ilNomeDelDestinatarioSiVedeSulGruppoESiCercaColFiltro() {
        m.carica();
        assertEquals("CERAMICA DEL SECCHIA SPA", m.nomeDestinatario("1000099"));
        assertEquals("", m.nomeDestinatario("1000076"), "nome non noto: solo il codice");

        m.setRaggruppamento(CruscottoModello.Raggruppamento.DESTINATARIO);
        var gruppo = m.voci().stream().filter(CruscottoModello.Voce::isGruppo)
                .filter(v -> v.gruppo().chiave().contains("1000099")).findFirst().orElseThrow().gruppo();
        assertEquals("CERAMICA DEL SECCHIA SPA", m.nomeDestinatario(gruppo));

        m.setFiltroTesto("secchia");
        assertEquals(2, m.visibili().size());
    }

    @Test
    void iResiduiDelleConsegneParzialiSiRiconosconoESiFiltrano() {
        SchedulazioneAperta s = new SchedulazioneAperta(new RiferimentoSchedulazione("720", "10", "1"), "1000076", "1000076",
                "A62915", "1120 FT 662", new BigDecimal("1000"), new BigDecimal("400"), "KG", LocalDate.parse("2026-12-15"),
                "OR", "PL01", "SP01", null, "ZI004", "06", null, null, null);
        assertEquals(0, new BigDecimal("600").compareTo(s.giaConsegnata()));
        assertEquals(0, BigDecimal.ZERO.compareTo(fonte.righe.get(0).schedulazione().giaConsegnata()), "schedulazione intera");
        fonte.righe.add(new RigaCruscotto(s, new Copertura(new Schedulazione(s.riferimento(), s.dataConsegna(),
                s.quantitaDaCaricare()), EsitoCopertura.SCOPERTA, Optional.empty(), List.of(), BigDecimal.ZERO),
                BigDecimal.ZERO, Optional.empty()));
        m.carica();
        m.setFiltroTesto("parziale");
        assertEquals(1, m.visibili().size());
        assertEquals("720", m.visibili().get(0).schedulazione().riferimento().ordine());
    }
}
