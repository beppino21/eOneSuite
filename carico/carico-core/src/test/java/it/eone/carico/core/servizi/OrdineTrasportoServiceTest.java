package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.OrdineTrasporto.Esito;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.RepositoryInMemoria;
import it.eone.carico.core.servizi.PreparazioneCaricoServiceTest.SapFinto;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ordine di trasporto del Viaggio (15/12): FO solo con le tappe che hanno la FU, ripresa, sequenza, vettore Carrier. */
class OrdineTrasportoServiceTest {

    /** SAP TM finto: FU per consegna, FO creati, fermate nell'ordine di assegnazione (o rovesciate). */
    static class TmFinto extends SapFinto {
        final Map<String, List<UnitaTrasporto>> fu = new HashMap<>();
        final Set<String> carrier = new LinkedHashSet<>(Set.of("1000029"));
        final List<String> creati = new ArrayList<>();
        final List<String> assegnate = new ArrayList<>();
        final List<String> annullati = new ArrayList<>();
        final Map<String, String> destinatarioDellaFu = new HashMap<>();
        String completato;
        String veicolo;
        boolean falliscaVeicolo;

        @Override
        public void impostaVeicolo(String uuid, String gruppo, String tipo, String targa, String paese) {
            if (falliscaVeicolo) throw new IllegalStateException("tipo Z9 sconosciuto");
            veicolo = gruppo + "|" + tipo + "|" + targa + "|" + paese;
        }
        boolean rovescia;
        boolean falliscaAssegnazione;

        @Override public boolean conOrdiniTrasporto() { return true; }
        @Override public Optional<Set<String>> fornitoriCarrier(Collection<String> f) { return Optional.of(carrier); }
        @Override public List<UnitaTrasporto> unitaDiTrasporto(String consegna) { return fu.getOrDefault(consegna, List.of()); }

        @Override
        public OrdineTrasportoSap creaOrdineTrasporto(String tipo) {
            String n = "66000003" + (50 + creati.size());
            creati.add(tipo);
            return new OrdineTrasportoSap(n, "uuid-" + n);
        }

        @Override
        public void completaOrdineTrasporto(String uuid, String vettore, String org, String gruppo, String rif,
                                            String responsabile) {
            completato = vettore + "|" + org + "|" + gruppo + "|" + rif + "|" + responsabile;
        }

        @Override public Set<String> unitaAssegnate(String uuid) { return new LinkedHashSet<>(assegnate); }

        @Override
        public void assegnaUnita(String uuid, List<String> unita) {
            if (falliscaAssegnazione) throw new IllegalStateException("documento bloccato");
            assegnate.addAll(unita);
        }

        @Override
        public List<Fermata> fermate(String uuid) {
            List<Fermata> out = new ArrayList<>();
            out.add(new Fermata("s0", 1, "SP_SP01", false));
            List<String> dest = new ArrayList<>(assegnate.stream().map(destinatarioDellaFu::get).distinct().toList());
            if (rovescia) java.util.Collections.reverse(dest);
            int n = 1;
            for (String d : dest) out.add(new Fermata("s" + n, ++n, "000" + d, true));
            return out;
        }

        @Override public void annullaOrdineTrasporto(String uuid) { annullati.add(uuid); }

        void unita(String consegna, String numero, String destinatario) {
            fu.computeIfAbsent(consegna, k -> new ArrayList<>()).add(new UnitaTrasporto(numero, "fu-" + numero));
            destinatarioDellaFu.put("fu-" + numero, destinatario);
        }
    }

    private final RepositoryInMemoria repo = new RepositoryInMemoria();
    private final TmFinto sap = new TmFinto();
    private final OrdineTrasportoService servizio = new OrdineTrasportoService(repo, sap);

    {
        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", "OA01", "001", "9980000012"));
    }

    /** Viaggio spedito con una tappa per destinatario, ognuna con la sua consegna. */
    private Viaggio spedito(String... destinatari) {
        Viaggio v = new Viaggio("LAMP", LocalDate.of(2026, 12, 15));
        int n = 0;
        for (String d : destinatari) {
            Bpm b = new Bpm("LAMP", "1000076", d);
            b.registraConsegna("8000035" + (n++));
            v.bpm().add(b);
        }
        v.impostaVettori("1000029", null);
        v.ripristinaStato(StatoCarico.SPEDITO);
        repo.salva(v);
        return v;
    }

    @Test
    void conTutteLeFuIlFoECompletoEConIDatiDelCliente() {
        Viaggio v = spedito("1000076", "1000077");
        sap.unita("80000350", "4200011003", "1000076");
        sap.unita("80000351", "4200011004", "1000077");
        assertTrue(v.ordineTrasportoDaCreare());

        servizio.crea("LAMP", v.id().orElseThrow());

        var ot = v.ordineTrasporto().orElseThrow();
        assertEquals(Esito.COMPLETO, ot.esito());
        assertEquals("6600000350", ot.numero());
        assertNull(ot.nota());
        assertEquals(List.of("SFO2"), sap.creati);
        assertEquals("1000029|OA01|001|" + v.id().get() + "|9980000012", sap.completato,
                "riferimento: solo il numero del Viaggio; responsabile dal file");
        assertEquals(List.of("fu-4200011003", "fu-4200011004"), sap.assegnate, "nell'ordine delle tappe");
        assertFalse(v.ordineTrasportoDaCreare());
        assertTrue(servizio.impedimento(v).orElse("").contains("gia' creato"));
    }

    @Test
    void unaTappaSenzaFuRestaFuoriEIlFoEParziale() {
        Viaggio v = spedito("1000076", "1000077");
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        var ot = v.ordineTrasporto().orElseThrow();
        assertEquals(Esito.PARZIALE, ot.esito());
        assertTrue(ot.nota().contains("tappa 2 senza unita' di trasporto"), ot.nota());
        assertEquals("6600000350 (parziale)", ot.descrizione());
    }

    @Test
    void senzaNessunaFuIlFoNonEPrevistoENonSiCreaNienteInSap() {
        Viaggio v = spedito("1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        assertEquals(Esito.NON_PREVISTO, v.ordineTrasporto().orElseThrow().esito());
        assertTrue(sap.creati.isEmpty());
        assertFalse(v.ordineTrasportoDaCreare(), "non resta nella lista dei FO da creare");
    }

    @Test
    void unVettoreSenzaRuoloCarrierBlocca() {
        Viaggio v = spedito("1000076");
        sap.unita("80000350", "4200011003", "1000076");
        sap.carrier.clear();

        var e = assertThrows(TransizioneNonAmmessa.class, () -> servizio.crea("LAMP", v.id().orElseThrow()));
        assertTrue(e.getMessage().contains("CRM010"), e.getMessage());
        assertTrue(sap.creati.isEmpty());
    }

    @Test
    void seLAssegnazioneFallisceIlFoRestaSulViaggioESiRiprendeSenzaCrearneUnAltro() {
        Viaggio v = spedito("1000076");
        sap.unita("80000350", "4200011003", "1000076");
        sap.falliscaAssegnazione = true;

        assertThrows(IllegalStateException.class, () -> servizio.crea("LAMP", v.id().orElseThrow()));
        Viaggio salvato = repo.trova("LAMP", v.id().get()).orElseThrow();
        assertEquals(Esito.IN_CORSO, salvato.ordineTrasporto().orElseThrow().esito());
        assertTrue(salvato.ordineTrasportoDaCreare(), "incompleto: resta nella lista di controllo");

        sap.falliscaAssegnazione = false;
        servizio.crea("LAMP", v.id().get());

        assertEquals(1, sap.creati.size(), "nessun secondo FO");
        assertEquals(Esito.COMPLETO, salvato.ordineTrasporto().orElseThrow().esito());
        assertEquals(List.of("fu-4200011003"), sap.assegnate);
    }

    @Test
    void unaSequenzaDiversaDaQuellaDelViaggioSiSegnala() {
        Viaggio v = spedito("1000076", "1000077");
        sap.unita("80000350", "4200011003", "1000076");
        sap.unita("80000351", "4200011004", "1000077");
        sap.rovescia = true;

        servizio.crea("LAMP", v.id().orElseThrow());

        var ot = v.ordineTrasporto().orElseThrow();
        assertEquals(Esito.COMPLETO, ot.esito());
        assertTrue(ot.nota().contains("sequenza delle fermate"), ot.nota());
    }

    @Test
    void annullareTogliIlFoDalViaggioELoAnnullaInSap() {
        Viaggio v = spedito("1000076");
        sap.unita("80000350", "4200011003", "1000076");
        servizio.crea("LAMP", v.id().orElseThrow());

        servizio.annulla("LAMP", v.id().get());

        assertEquals(List.of("uuid-6600000350"), sap.annullati);
        assertTrue(v.ordineTrasporto().isEmpty());
        assertTrue(v.ordineTrasportoDaCreare());
    }

    @Test
    void senzaParametriOConsegneIlPulsanteSpiegaPerche() {
        Viaggio v = spedito("1000076");
        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", null, "001"));
        assertTrue(servizio.impedimento(v).orElse("").contains("carico.tm"));

        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", "OA01", "001"));
        v.bpm().get(0).dimenticaConsegna();
        assertTrue(servizio.impedimento(v).orElse("").contains("consegne"));
    }

    @Test
    void laListaDiControlloTrovaIViaggiSpeditiSenzaFo() {
        Viaggio senza = spedito("1000076");
        Viaggio con = spedito("1000077");
        sap.unita("80000350", "4200011005", "1000077");
        servizio.crea("LAMP", con.id().orElseThrow());

        assertEquals(List.of(senza.id().get()), servizio.daCreare("LAMP").stream().map(x -> x.id().get()).toList());
    }

    /** Fermate del FO 6600000359 (15/12): partenza, arrivo e ripartenza dal primo cliente, arrivo al secondo. */
    @Test
    void sequenzaDelFoRealeADueTappe() {
        List<ConnettoreSap.Fermata> f = List.of(new ConnettoreSap.Fermata("a", 1, "SP_SP01", false),
                new ConnettoreSap.Fermata("b", 2, "0001000076", true), new ConnettoreSap.Fermata("c", 3, "0001000076", false),
                new ConnettoreSap.Fermata("d", 4, "0001000000", true));
        assertTrue(OrdineTrasportoService.sequenzaRispettata(f, List.of("1000076", "1000000")));
        assertFalse(OrdineTrasportoService.sequenzaRispettata(f, List.of("1000000", "1000076")));
    }

    @Test
    void senzaResponsabileIlFoSiCreaMaLaNotaAvvisaDelleSpese() {
        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", "OA01", "001", " "));
        Viaggio v = spedito("1000076");
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        var ot = v.ordineTrasporto().orElseThrow();
        assertEquals(Esito.COMPLETO, ot.esito());
        assertTrue(ot.nota().contains("carico.tm.responsabile"), ot.nota());
        assertTrue(sap.completato.endsWith("|null"), "il campo non si scrive");
    }

    @Test
    void ilVeicoloVaSulFoConTipoDaAnagraficaTargaEPaese() {
        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", "OA01", "001", "9980000012", "STR", null));
        servizio.usaMezzi((soc, cod) -> "CCR".equals(cod) ? java.util.Optional.of("Z2") : java.util.Optional.empty());
        Viaggio v = spedito("1000076");
        v.impostaMezzo(new it.eone.carico.core.modello.Mezzo("CCR", new java.math.BigDecimal("24000"), 24));
        v.impostaDatiCamion(new it.eone.carico.core.modello.DatiCamion("AB123CD", null, null, List.of(), null));
        repo.salva(v);
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        assertEquals("STR|Z2|AB123CD|IT", sap.veicolo, "paese predefinito IT");
        assertNull(v.ordineTrasporto().orElseThrow().nota());
    }

    @Test
    void unVeicoloNonScrittoFinisceNellaNotaENonBlocca() {
        servizio.usaMezzi((soc, cod) -> java.util.Optional.of("Z9"));
        sap.falliscaVeicolo = true;
        Viaggio v = spedito("1000076");
        v.impostaMezzo(new it.eone.carico.core.modello.Mezzo("CCR", new java.math.BigDecimal("24000"), 24));
        repo.salva(v);
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        var ot = v.ordineTrasporto().orElseThrow();
        assertEquals(Esito.COMPLETO, ot.esito());
        assertTrue(ot.nota().contains("veicolo non scritto") && ot.nota().contains("Z9"), ot.nota());
        assertEquals(List.of("fu-4200011003"), sap.assegnate, "le unita' si assegnano lo stesso");
    }

    @Test
    void unMezzoSenzaMezzoTmLoSegnala() {
        Viaggio v = spedito("1000076");
        v.impostaMezzo(new it.eone.carico.core.modello.Mezzo("MOT", new java.math.BigDecimal("24000"), 14));
        repo.salva(v);
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        assertTrue(v.ordineTrasporto().orElseThrow().nota().contains("senza \"Mezzo TM\""));
        assertNull(sap.veicolo);   // niente tipo e niente targa: nessuna scrittura
    }

    @Test
    void ilPaeseDellaTargaVieneDalViaggio() {
        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", "OA01", "001", "9980000012", "STR", "IT"));
        servizio.usaMezzi((soc, cod) -> java.util.Optional.of("Z1"));
        Viaggio v = spedito("1000076");
        v.impostaMezzo(new it.eone.carico.core.modello.Mezzo("MOT", new java.math.BigDecimal("24000"), 14));
        v.impostaDatiCamion(new it.eone.carico.core.modello.DatiCamion("B123XYZ", null, null, List.of(), null, "ro"));
        repo.salva(v);
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        assertEquals("STR|Z1|B123XYZ|RO", sap.veicolo, "paese del Viaggio");
    }

    @Test
    void senzaGruppoNelFileIlTipoNonSiMandaELaNotaLoDice() {
        servizio.usaParametri(new OrdineTrasportoService.Parametri("SFO2", "OA01", "001", "9980000012", null, "IT"));
        servizio.usaMezzi((soc, cod) -> java.util.Optional.of("Z1"));
        Viaggio v = spedito("1000076");
        v.impostaMezzo(new it.eone.carico.core.modello.Mezzo("MOT", new java.math.BigDecimal("24000"), 14));
        v.impostaDatiCamion(new it.eone.carico.core.modello.DatiCamion("B123XYZ", null, null, List.of(), null, "ro"));
        repo.salva(v);
        sap.unita("80000350", "4200011003", "1000076");

        servizio.crea("LAMP", v.id().orElseThrow());

        assertEquals("null|null|B123XYZ|RO", sap.veicolo, "SAP vuole tipo e gruppo insieme: solo targa e paese");
        assertTrue(repo.trova("LAMP", v.id().orElseThrow()).orElseThrow().ordineTrasporto().orElseThrow().nota()
                .contains("manca il gruppo (carico.tm.gruppoVeicoli)"));
    }
}
