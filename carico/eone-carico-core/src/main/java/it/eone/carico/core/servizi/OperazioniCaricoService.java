package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.MacchinaStati;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.QuantitaPartita;
import it.eone.carico.core.porte.ConnettoreSap.RigaConsegna;
import it.eone.carico.core.porte.Trasporti;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Casi d'uso del carico (stati 4-7), chiamati dal magazzino tramite gli endpoint REST
 * e dall'ufficio spedizioni per la spedizione finale.
 */
public class OperazioniCaricoService {

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;
    private final Trasporti trasporti;

    public OperazioniCaricoService(ViaggioRepository viaggi, ConnettoreSap sap, Trasporti trasporti) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
        this.trasporti = Objects.requireNonNull(trasporti);
    }

    /** Viaggi pronti (4) e gia' in carico (5): il terminale puo' riprendere un carico interrotto. */
    public List<Viaggio> viaggiCaricabili(String societa) {
        List<Viaggio> out = new ArrayList<>(viaggi.perStato(societa, StatoCarico.DISPONIBILE));
        out.addAll(viaggi.perStato(societa, StatoCarico.IN_CARICO));
        return out;
    }

    public Viaggio dettaglio(String societa, long idViaggio) {
        return carica(societa, idViaggio);
    }

    public Viaggio iniziaCarico(String societa, long idViaggio) {
        Viaggio v = carica(societa, idViaggio);
        MacchinaStati.iniziaCarico(v);
        viaggi.salva(v);
        return v;
    }

    /** Registra un collo caricato (idempotente sull'id collo). */
    public Viaggio registraCollo(String societa, long idViaggio, Collo collo) {
        Viaggio v = carica(societa, idViaggio);
        if (v.stato() != StatoCarico.IN_CARICO) {
            throw new TransizioneNonAmmessa("Colli accettati solo con carico in corso, stato " + v.stato());
        }
        boolean bpmDelViaggio = v.bpm().stream().anyMatch(b -> b.id().orElse(-1L) == collo.idBpm());
        if (!bpmDelViaggio) {
            throw new TransizioneNonAmmessa("Il collo " + collo.idCollo() + " riferisce il BPM " + collo.idBpm()
                    + " che non appartiene al Viaggio " + idViaggio);
        }
        v.colli().removeIf(k -> k.idCollo().equals(collo.idCollo()));
        v.colli().add(collo);
        viaggi.salva(v);
        return v;
    }

    public Viaggio registraDatiCamion(String societa, long idViaggio, DatiCamion dati) {
        Viaggio v = carica(societa, idViaggio);
        if (v.stato() != StatoCarico.IN_CARICO && v.stato() != StatoCarico.DISPONIBILE) {
            throw new TransizioneNonAmmessa("Dati camion modificabili solo prima della chiusura, stato " + v.stato());
        }
        v.impostaDatiCamion(dati);
        viaggi.salva(v);
        return v;
    }

    /** Stato 6: chiusura camion; i pesi effettivi passano all'integrazione trasporti. */
    public Viaggio chiudiCamion(String societa, long idViaggio) {
        Viaggio v = carica(societa, idViaggio);
        MacchinaStati.chiudiCamion(v);
        trasporti.aggiornaPesiEffettivi(v);
        viaggi.salva(v);
        return v;
    }

    /**
     * Stato 7: crea una consegna per BPM con partite e pesi effettivi dei colli, poi registra l'uscita merci.
     * Restituisce i numeri delle consegne create.
     */
    public List<String> spedisci(String societa, long idViaggio) {
        Viaggio v = carica(societa, idViaggio);
        if (v.stato() != StatoCarico.CHIUSO) {
            throw new TransizioneNonAmmessa("Spedizione ammessa solo a camion chiuso, stato " + v.stato());
        }
        List<String> consegne = new ArrayList<>();
        for (Bpm b : v.bpm()) {
            List<RigaConsegna> righe = new ArrayList<>();
            for (RigaBpm r : b.righe()) {
                List<Collo> colliRiga = v.colli().stream()
                        .filter(k -> k.idBpm() == b.id().orElseThrow() && k.riga() == r.riga())
                        .toList();
                Map<String, List<Collo>> perPartita = colliRiga.stream()
                        .collect(Collectors.groupingBy(k -> k.partita() == null ? "" : k.partita()));
                List<QuantitaPartita> partite = perPartita.entrySet().stream()
                        .map(e -> new QuantitaPartita(e.getKey(),
                                e.getValue().stream().map(Collo::quantita).reduce(BigDecimal.ZERO, BigDecimal::add),
                                e.getValue().stream().map(Collo::pesoLordoKg).reduce(BigDecimal.ZERO, BigDecimal::add)))
                        .toList();
                if (!partite.isEmpty()) {
                    righe.add(new RigaConsegna(r.schedulazione(), partite));
                }
            }
            if (!righe.isEmpty()) {
                String consegna = sap.creaConsegna(righe);
                sap.registraUscitaMerci(consegna);
                consegne.add(consegna);
            }
        }
        MacchinaStati.segnaSpedito(v);
        viaggi.salva(v);
        return consegne;
    }

    private Viaggio carica(String societa, long idViaggio) {
        return viaggi.trova(societa, idViaggio)
                .orElseThrow(() -> new TransizioneNonAmmessa("Viaggio " + idViaggio + " inesistente"));
    }
}
