package it.eone.carico.core.modello;

import java.util.ArrayList;
import java.util.List;

/**
 * Unico punto in cui cambiano gli stati di BPM e Viaggio.
 *
 * <p>Regole (da R/3, Manuale_cruscotti_BPM_V3):</p>
 * <ul>
 *   <li>BPM 0/1: impostati dal sistema in base allo stock E.</li>
 *   <li>BPM 3 (prelievo preparato): impostato dall'utente, solo da stato 1 o 2.</li>
 *   <li>Viaggio 4: tutti i BPM allo stato 3 e nessuna riga in errore.</li>
 *   <li>Viaggio 5, 6: dal magazzino; 7: dopo uscita merci.</li>
 *   <li>Ritorno indietro: un Viaggio DISPONIBILE torna IN_COMPOSIZIONE; da IN_CARICO in poi non si torna indietro.
 *       Da confermare sul manuale R/3 ("si puo' tornare indietro fino allo stato 3, mai oltre").</li>
 * </ul>
 */
public final class MacchinaStati {

    private MacchinaStati() {
    }

    // ---------------------------------------------------------------- BPM

    /** Stato 0/1 calcolato dal sistema: completo se ogni riga e' coperta da partite disponibili in stock E. */
    public static void aggiornaDaStock(Bpm bpm) {
        if (bpm.statoPreparazione() == StatoPreparazione.PRELIEVO_PREPARATO) {
            return; // il prelievo e' gia' preparato: lo stock non lo fa regredire automaticamente
        }
        boolean completo = !bpm.righe().isEmpty() && bpm.righe().stream().allMatch(r ->
                r.partite().stream().allMatch(PartitaBpm::disponibileInStockE)
                        && r.quantitaInPartite().compareTo(r.quantita()) >= 0);
        bpm.impostaStatoPreparazione(completo ? StatoPreparazione.COMPLETO : StatoPreparazione.INCOMPLETO);
    }

    /** Stato 3: l'utente conferma che il prelievo e' preparato. */
    public static void segnaPrelievoPreparato(Bpm bpm) {
        StatoPreparazione s = bpm.statoPreparazione();
        if (s != StatoPreparazione.COMPLETO && s != StatoPreparazione.STATO_2_DA_CONFERMARE) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null)
                    + ": prelievo preparato ammesso solo da stato 1 o 2, stato attuale " + s.codice());
        }
        if (bpm.inErrore()) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null) + ": righe in errore (imballo mancante)");
        }
        bpm.impostaStatoPreparazione(StatoPreparazione.PRELIEVO_PREPARATO);
    }

    /** Annulla il prelievo preparato: il BPM torna allo stato calcolato da stock. */
    public static void annullaPrelievoPreparato(Bpm bpm) {
        bpm.impostaStatoPreparazione(StatoPreparazione.COMPLETO);
        aggiornaDaStock(bpm);
    }

    // ------------------------------------------------------------ Viaggio

    /** Motivi per cui il Viaggio non puo' diventare DISPONIBILE; lista vuota = ammesso. */
    public static List<String> impedimentiDisponibilita(Viaggio v) {
        List<String> motivi = new ArrayList<>();
        if (v.stato() != StatoCarico.IN_COMPOSIZIONE) {
            motivi.add("Viaggio non in composizione (stato " + v.stato() + ")");
        }
        if (v.bpm().isEmpty()) {
            motivi.add("Viaggio senza BPM");
        }
        for (Bpm b : v.bpm()) {
            if (b.statoPreparazione() != StatoPreparazione.PRELIEVO_PREPARATO) {
                motivi.add("BPM " + b.id().orElse(null) + " non allo stato 3");
            }
            if (b.inErrore()) {
                motivi.add("BPM " + b.id().orElse(null) + " con righe in errore");
            }
        }
        return motivi;
    }

    public static void rendiDisponibile(Viaggio v) {
        List<String> motivi = impedimentiDisponibilita(v);
        if (!motivi.isEmpty()) {
            throw new TransizioneNonAmmessa(String.join("; ", motivi));
        }
        v.impostaStato(StatoCarico.DISPONIBILE);
    }

    public static void riapri(Viaggio v) {
        richiedi(v, StatoCarico.DISPONIBILE, "riapertura");
        v.impostaStato(StatoCarico.IN_COMPOSIZIONE);
    }

    public static void iniziaCarico(Viaggio v) {
        richiedi(v, StatoCarico.DISPONIBILE, "inizio carico");
        v.impostaStato(StatoCarico.IN_CARICO);
    }

    public static void chiudiCamion(Viaggio v) {
        richiedi(v, StatoCarico.IN_CARICO, "chiusura camion");
        if (v.colli().isEmpty()) {
            throw new TransizioneNonAmmessa("Chiusura camion senza colli caricati");
        }
        v.impostaStato(StatoCarico.CHIUSO);
    }

    public static void segnaSpedito(Viaggio v) {
        richiedi(v, StatoCarico.CHIUSO, "spedizione");
        v.impostaStato(StatoCarico.SPEDITO);
    }

    private static void richiedi(Viaggio v, StatoCarico atteso, String operazione) {
        if (v.stato() != atteso) {
            throw new TransizioneNonAmmessa("Viaggio " + v.id().orElse(null) + ": " + operazione
                    + " ammessa solo da " + atteso + ", stato attuale " + v.stato());
        }
    }
}
