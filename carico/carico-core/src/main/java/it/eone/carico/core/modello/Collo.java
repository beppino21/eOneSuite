package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Collo (bancale) caricato, comunicato dal magazzino con il suo peso effettivo.
 *
 * @param idCollo        identificativo del collo (per FCS: tag RFID)
 * @param idBpm          BPM a cui appartiene
 * @param riga           riga del BPM
 * @param partita        partita contenuta
 * @param quantita       quantita' di prodotto nel collo
 * @param pesoLordoKg    peso lordo effettivo in kg
 * @param caricatoIl     istante del carico
 * @param pesoDichiarato vero se il peso non e' stato pesato da FCS ma dichiarato a mano (carico manuale)
 */
public record Collo(String idCollo, long idBpm, int riga, String partita, BigDecimal quantita,
                    BigDecimal pesoLordoKg, Instant caricatoIl, boolean pesoDichiarato) {

    /** Collo pesato (da FCS). */
    public Collo(String idCollo, long idBpm, int riga, String partita, BigDecimal quantita,
                 BigDecimal pesoLordoKg, Instant caricatoIl) {
        this(idCollo, idBpm, riga, partita, quantita, pesoLordoKg, caricatoIl, false);
    }

    public Collo {
        Objects.requireNonNull(idCollo, "idCollo");
        Objects.requireNonNull(quantita, "quantita");
        Objects.requireNonNull(pesoLordoKg, "pesoLordoKg");
    }
}
