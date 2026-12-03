package it.eone.carico.wms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.DatiCamion;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Il JSON che FCS invia deve diventare il record del core senza adattamenti. */
class ContrattoJsonTest {

    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void colloDaFcs() throws Exception {
        String da = """
                {"idCollo":"E28011700000020F12345678","idBpm":42,"riga":10,"partita":"S7A50224",
                 "quantita":1000,"pesoLordoKg":1043.5,"caricatoIl":"2026-12-02T09:15:00Z"}""";
        Collo c = json.readValue(da, Collo.class);
        assertEquals(42L, c.idBpm());
        assertEquals(new BigDecimal("1043.5"), c.pesoLordoKg());
        assertEquals(Instant.parse("2026-12-02T09:15:00Z"), c.caricatoIl());
    }

    @Test
    void datiCamionDaFcs() throws Exception {
        String da = """
                {"targa":"FX123AB","targaRimorchio":"XA456CD","container":null,
                 "sigilli":["S1","S2"],"pesoVgmKg":null}""";
        DatiCamion d = json.readValue(da, DatiCamion.class);
        assertEquals(2, d.sigilli().size());
    }
}
