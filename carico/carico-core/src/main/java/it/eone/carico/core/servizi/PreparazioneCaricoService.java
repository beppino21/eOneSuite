package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.MacchinaStati;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.porte.ConnettoreSap.StockPartita;
import it.eone.carico.core.porte.RegoleCompatibilita;
import it.eone.carico.core.porte.RisolutoreImballi;
import it.eone.carico.core.regole.CalcoloStima;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Casi d'uso dell'ufficio spedizioni: comporre Viaggi e BPM, risolvere imballi, preparare il prelievo.
 * Usato dai cruscotti (UI). Non conosce SAP, FCS o il cliente: solo le interfacce degli adattatori.
 */
public class PreparazioneCaricoService {

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;
    private final RisolutoreImballi imballi;
    private final RegoleCompatibilita regole;
    private final CalcoloStima calcoloStima;

    public PreparazioneCaricoService(ViaggioRepository viaggi, ConnettoreSap sap, RisolutoreImballi imballi,
                                     RegoleCompatibilita regole, CalcoloStima calcoloStima) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
        this.imballi = Objects.requireNonNull(imballi);
        this.regole = Objects.requireNonNull(regole);
        this.calcoloStima = Objects.requireNonNull(calcoloStima);
    }

    /** Crea un Viaggio con un primo BPM vuoto (caso piu' comune: un camion, un destinatario). */
    public Viaggio nuovoViaggio(String societa, LocalDate dataCarico, String committente, String destinatario) {
        Viaggio v = new Viaggio(societa, dataCarico);
        v.bpm().add(new Bpm(societa, committente, destinatario));
        viaggi.salva(v);
        return v;
    }

    /** Aggiunge un BPM per un altro destinatario allo stesso Viaggio (groupage). */
    public Bpm aggiungiBpm(Viaggio v, String committente, String destinatario) {
        verificaInComposizione(v);
        Bpm b = new Bpm(v.societa(), committente, destinatario);
        List<String> motivi = regole.verificaBpmNelViaggio(v, b);
        if (!motivi.isEmpty()) {
            throw new TransizioneNonAmmessa(String.join("; ", motivi));
        }
        v.bpm().add(b);
        viaggi.salva(v);
        return b;
    }

    /**
     * Aggiunge una schedulazione al BPM e risolve subito l'imballo.
     * Se l'imballo manca la riga viene aggiunta comunque ma resta in errore e blocca il Viaggio.
     */
    public RigaBpm aggiungiSchedulazione(Viaggio v, Bpm bpm, SchedulazioneAperta s) {
        verificaInComposizione(v);
        List<String> motivi = regole.verificaRigaNelBpm(bpm, s);
        if (!motivi.isEmpty()) {
            throw new TransizioneNonAmmessa(String.join("; ", motivi));
        }
        RigaBpm r = new RigaBpm(bpm.prossimaRiga(), s.riferimento(), s.materiale(), s.descrizione(),
                s.quantitaDaCaricare(), s.unitaMisura());
        risolviImballo(bpm, r);
        bpm.righe().add(r);
        viaggi.salva(v);
        return r;
    }

    /** Ricalcola imballi e stime di tutte le righe (es. dopo una correzione della tabella imballi). */
    public void ricalcolaImballi(Viaggio v) {
        for (Bpm b : v.bpm()) {
            for (RigaBpm r : b.righe()) {
                risolviImballo(b, r);
            }
        }
        viaggi.salva(v);
    }

    /**
     * Stima di imballi, pallet e pesi per una quantita' di materiale destinata a un cliente, senza BPM:
     * serve al cruscotto per mostrarla prima di comporre il Viaggio. Vuota se l'imballo non e' definito.
     */
    public Optional<StimaCarico> stima(String societa, String destinatario, String materiale, BigDecimal quantitaKg) {
        if (materiale == null || quantitaKg == null) {
            return Optional.empty();
        }
        EsitoImballo esito = imballi.risolvi(societa, destinatario, materiale);
        return esito instanceof EsitoImballo.Risolto ris
                ? Optional.of(calcoloStima.stima(ris.imballo(), quantitaKg))
                : Optional.empty();
    }

    private void risolviImballo(Bpm bpm, RigaBpm r) {
        EsitoImballo esito = imballi.risolvi(bpm.societa(), bpm.destinatario(), r.materiale());
        StimaCarico stima = esito instanceof EsitoImballo.Risolto ris
                ? calcoloStima.stima(ris.imballo(), r.quantita())
                : null;
        r.impostaImballo(esito, stima);
    }

    /** Legge lo stock E per partita e aggiorna partite e stato 0/1 di ogni BPM del Viaggio. */
    public void aggiornaDaStock(Viaggio v) {
        for (Bpm b : v.bpm()) {
            for (RigaBpm r : b.righe()) {
                List<StockPartita> stock = sap.stockSuOrdine(r.schedulazione().ordine(), r.schedulazione().posizione());
                r.partite().clear();
                for (StockPartita sp : stock) {
                    r.partite().add(new PartitaBpm(sp.partita(), sp.quantita(), true));
                }
            }
            if (v.stato() == StatoCarico.IN_COMPOSIZIONE) {
                MacchinaStati.aggiornaDaStock(b);
            }
        }
        viaggi.salva(v);
    }

    public void segnaPrelievoPreparato(Viaggio v, Bpm bpm) {
        verificaInComposizione(v);
        MacchinaStati.segnaPrelievoPreparato(bpm);
        viaggi.salva(v);
    }

    /** Stato 4: il Viaggio e' pronto per il carico. */
    public void rendiDisponibile(Viaggio v) {
        MacchinaStati.rendiDisponibile(v);
        viaggi.salva(v);
    }

    public void riapri(Viaggio v) {
        MacchinaStati.riapri(v);
        viaggi.salva(v);
    }

    private static void verificaInComposizione(Viaggio v) {
        if (v.stato() != StatoCarico.IN_COMPOSIZIONE) {
            throw new TransizioneNonAmmessa("Viaggio " + v.id().orElse(null)
                    + " non modificabile nello stato " + v.stato() + ": riaprirlo prima");
        }
    }
}
