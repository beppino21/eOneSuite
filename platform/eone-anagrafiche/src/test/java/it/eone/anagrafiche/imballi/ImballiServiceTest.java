package it.eone.anagrafiche.imballi;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImballiServiceTest {

    static final String SOC = "LAMP";

    static ImballiService conDati(ImballiRepository archivio) {
        return conDatiPer(archivio, SOC);
    }

    static ImballiService conDatiPer(ImballiRepository archivio, String SOC) {
        ImballiService s = new ImballiService(archivio);
        s.salva(SOC, new Collo("sacco25", "Sacco 25 kg", new BigDecimal("0.150"), true));
        s.salva(SOC, new Collo("BIGBAG", "Big bag", new BigDecimal("2.500"), true));
        s.salva(SOC, new Collo("SCATOLA", "Scatola", null, true));                // tara non nota
        s.salva(SOC, new Supporto("EPAL", "Bancale EPAL", new BigDecimal("25"), 120, 80, 180, true));
        s.salva(SOC, new Supporto("PERDERE", "A perdere", new BigDecimal("12"), false));
        s.salva(SOC, new RegolaImballo(null, null, null, "PLAST", "SACCO25", new BigDecimal("25"), "EPAL", 40, null, true));
        s.salva(SOC, new RegolaImballo(null, "1000076", null, "PLAST", "BIGBAG", new BigDecimal("1000"), "EPAL", 1, null, true));
        s.salva(SOC, new RegolaImballo(null, null, "A62915", null, "SACCO25", new BigDecimal("25"), "EPAL", 48, null, true));
        s.salva(SOC, new RegolaImballo(null, "0001000099", "A62915", null, "SACCO25", new BigDecimal("25"), null, null,
                "corriere, sfusi", true));
        return s;
    }

    private final ImballiService s = conDati(ImballiRepository.inMemoria());

    @Test
    void siCercaDalPiuSpecificoAlPiuGenerale() {
        var r = (Risoluzione.Trovata) s.risolvi(SOC, "1000099", "A62915", "PLAST");
        assertEquals(Livello.CLIENTE_MATERIALE, r.livello());
        assertNull(r.supporto(), "colli sfusi");

        assertEquals(Livello.MATERIALE, ((Risoluzione.Trovata) s.risolvi(SOC, "1000076", "A62915", "PLAST")).livello());
        var g = (Risoluzione.Trovata) s.risolvi(SOC, "1000076", "A99999", "PLAST");
        assertEquals(Livello.CLIENTE_GRUPPO, g.livello());
        assertEquals("BIGBAG", g.collo().codice());
        assertEquals(Livello.GRUPPO, ((Risoluzione.Trovata) s.risolvi(SOC, "1000000", "A99999", "plast ".trim())).livello());
    }

    @Test
    void senzaRegolaOSenzaGruppoMerciEMancante() {
        var m = assertInstanceOf(Risoluzione.Mancante.class, s.risolvi(SOC, "1000000", "A99999", null));
        assertTrue(m.motivo().contains("gruppo merci non noto"), m.motivo());
        assertInstanceOf(Risoluzione.Mancante.class, s.risolvi(SOC, "1000000", "A99999", "ALTRO"));
        assertInstanceOf(Risoluzione.Mancante.class, s.risolvi("ALTRA", "1000000", "A62915", "PLAST"), "per societa'");
    }

    @Test
    void unaRegolaDisattivataLasciaDecidereQuellaDopo() {
        var specifica = s.regole(SOC).stream().filter(r -> r.livello() == Livello.CLIENTE_MATERIALE).findFirst().orElseThrow();
        s.salva(SOC, new RegolaImballo(specifica.id(), specifica.cliente(), specifica.materiale(), null, specifica.collo(),
                specifica.quantitaPerCollo(), null, null, null, false));
        var r = (Risoluzione.Trovata) s.risolvi(SOC, "1000099", "A62915", "PLAST");
        assertEquals(Livello.MATERIALE, r.livello());
        assertEquals(1, r.scartate().size());
    }

    @Test
    void taraMancanteOSupportoDisattivatoNonDannoUnPesoSbagliato() {
        s.salva(SOC, new RegolaImballo(null, null, "SCAT1", null, "SCATOLA", new BigDecimal("10"), "EPAL", 60, null, true));
        var m = assertInstanceOf(Risoluzione.Mancante.class, s.risolvi(SOC, null, "SCAT1", null));
        assertTrue(m.motivo().contains("Tara mancante per il collo SCATOLA"), m.motivo());

        s.salva(SOC, new RegolaImballo(null, null, "PERD1", null, "SACCO25", new BigDecimal("25"), "PERDERE", 40, null, true));
        assertTrue(((Risoluzione.Mancante) s.risolvi(SOC, null, "PERD1", null)).motivo().contains("disattivato"));
        assertEquals(2, s.problemi(SOC).size());
    }

    @Test
    void validazioniDelleRegole() {
        assertThrows(ImballiException.class, () -> new RegolaImballo(null, null, "A", "G", "SACCO25", BigDecimal.ONE, null, null, null, true),
                "materiale e gruppo insieme");
        assertThrows(ImballiException.class, () -> new RegolaImballo(null, null, null, null, "SACCO25", BigDecimal.ONE, null, null, null, true));
        assertThrows(ImballiException.class, () -> new RegolaImballo(null, null, "A", null, "SACCO25", BigDecimal.ONE, "EPAL", null, null, true),
                "supporto senza colli per supporto");
        assertThrows(ImballiException.class, () -> new RegolaImballo(null, null, "A", null, "SACCO25", BigDecimal.ZERO, null, null, null, true));
        var e = assertThrows(ImballiException.class,
                () -> s.salva(SOC, new RegolaImballo(null, null, "A62915", null, "BIGBAG", BigDecimal.TEN, null, null, null, true)));
        assertTrue(e.getMessage().contains("Esiste gia'"), e.getMessage());
        assertThrows(ImballiException.class,
                () -> s.salva(SOC, new RegolaImballo(null, null, "NUOVO", null, "INESISTENTE", BigDecimal.TEN, null, null, null, true)));
        assertThrows(ImballiException.class, () -> s.eliminaCollo(SOC, "SACCO25"), "usato da una regola");
    }

    @Test
    void codiciSenzaZeriEInMaiuscolo() {
        var r = s.regole(SOC).stream().filter(x -> "1000099".equals(x.cliente())).findFirst().orElseThrow();
        assertEquals("SACCO25", r.collo());
        assertEquals(Livello.CLIENTE_MATERIALE, ((Risoluzione.Trovata) s.risolvi(SOC, "0001000099", "A62915", null)).livello());
    }

    @Test
    void componiPerLImballoDiEccezione() {
        var t = (Risoluzione.Trovata) s.componi(SOC, "sacco25", "EPAL", new BigDecimal("25"), 30);
        assertEquals(Integer.valueOf(30), t.regola().colliPerSupporto());
        assertInstanceOf(Risoluzione.Trovata.class, s.componi(SOC, "SACCO25", "", new BigDecimal("25"), null), "sfusi");
        assertInstanceOf(Risoluzione.Mancante.class, s.componi(SOC, "SCATOLA", "EPAL", BigDecimal.TEN, 10));
        assertInstanceOf(Risoluzione.Mancante.class, s.componi(SOC, "SACCO25", "EPAL", BigDecimal.TEN, null));
        assertEquals(List.of("BIGBAG", "SACCO25"), s.colliUtilizzabili(SOC).stream().map(Collo::codice).toList());
        assertEquals(List.of("EPAL"), s.supportiUtilizzabili(SOC).stream().map(Supporto::codice).toList());
    }
}
