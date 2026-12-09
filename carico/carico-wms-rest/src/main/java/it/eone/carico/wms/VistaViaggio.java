package it.eone.carico.wms;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.Viaggio;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Contratto JSON verso FCS. Volutamente separato dal modello: il modello puo' cambiare, il contratto no.
 */
public record VistaViaggio(long idViaggio, String stato, String conduzione, LocalDate dataCarico, String vettore,
                           DatiCamion camion, List<VistaBpm> bpm, List<Collo> colli,
                           Integer palletStimati, BigDecimal pesoStimatoKg, BigDecimal pesoEffettivoKg) {

    public record VistaBpm(long idBpm, String destinatario, String statoPreparazione, String consegna,
                           List<VistaRiga> righe) {
    }

    public record VistaRiga(int riga, String ordine, String posizione, String materiale, String descrizione,
                            BigDecimal quantita, String unitaMisura, Integer palletStimati,
                            List<PartitaBpm> partite) {
    }

    static VistaViaggio da(Viaggio v) {
        StimaCarico tot = v.stimaTotale();
        return new VistaViaggio(v.id().orElse(0L), v.stato().name(), v.conduzione().name(), v.dataCarico().orElse(null),
                v.vettore().orElse(null), v.datiCamion(), v.bpm().stream().map(VistaViaggio::da).toList(),
                v.colli(), tot.pallet(), tot.pesoLordoKg().orElse(tot.pesoNettoKg()), v.pesoEffettivoKg());
    }

    private static VistaBpm da(Bpm b) {
        return new VistaBpm(b.id().orElse(0L), b.destinatario(), b.statoPreparazione().name(), b.consegna().orElse(null),
                b.righe().stream().map(VistaViaggio::da).toList());
    }

    private static VistaRiga da(RigaBpm r) {
        return new VistaRiga(r.riga(), r.schedulazione().ordine(), r.schedulazione().posizione(), r.materiale(),
                r.descrizione(), r.quantita(), r.unitaMisura(), r.stima().map(StimaCarico::pallet).orElse(null),
                r.partite());
    }
}
