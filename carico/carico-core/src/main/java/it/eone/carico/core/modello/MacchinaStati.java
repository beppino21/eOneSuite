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
        if (bpm.statoPreparazione().codice() >= StatoPreparazione.DA_PREPARARE.codice()) {
            return; // prelievo avviato o fatto: lo stock non lo fa regredire automaticamente (si retrocede a mano)
        }
        boolean completo = !bpm.righe().isEmpty() && bpm.righe().stream().allMatch(r ->
                r.partite().stream().allMatch(PartitaBpm::disponibileInStockE)
                        && r.quantitaInPartite().compareTo(r.quantita()) >= 0);
        bpm.impostaStatoPreparazione(completo ? StatoPreparazione.COMPLETO : StatoPreparazione.INCOMPLETO);
    }

    /** Stato 3: l'utente conferma che il prelievo e' preparato. */
    public static void segnaPrelievoPreparato(Bpm bpm) {
        StatoPreparazione s = bpm.statoPreparazione();
        if (s != StatoPreparazione.COMPLETO && s != StatoPreparazione.DA_PREPARARE) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null)
                    + ": prelievo preparato ammesso solo da stato 1 o 2, stato attuale " + s.codice());
        }
        if (bpm.inErrore()) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null) + ": righe in errore (imballo mancante)");
        }
        bpm.impostaStatoPreparazione(StatoPreparazione.PRELIEVO_PREPARATO);
    }

    /**
     * Stato 2, "BPM da preparare": l'ufficio spedizioni avvia il prelievo (in R/3 "2.Preparare il prelievo").
     * Ammesso solo da 1: con quantita' o partite incomplete non si manda il mulettista.
     */
    public static void avviaPreparazione(Bpm bpm) {
        if (bpm.statoPreparazione() != StatoPreparazione.COMPLETO) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null)
                    + ": preparazione avviabile solo con quantita' e partite complete (stato 1), stato attuale "
                    + bpm.statoPreparazione().codice());
        }
        if (bpm.inErrore()) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null) + ": righe in errore (imballo mancante)");
        }
        bpm.impostaStatoPreparazione(StatoPreparazione.DA_PREPARARE);
    }

    /**
     * Retrocessione da 2 o 3, come "Mod. stato" di R/3: il BPM torna allo stato calcolato dallo stock (1 o 0)
     * e le sue righe tornano modificabili. Oltre il 3 non si retrocede: dal 4 lo stato e' del Viaggio.
     */
    public static void retrocedi(Bpm bpm) {
        StatoPreparazione s = bpm.statoPreparazione();
        if (s != StatoPreparazione.DA_PREPARARE && s != StatoPreparazione.PRELIEVO_PREPARATO) {
            throw new TransizioneNonAmmessa("BPM " + bpm.id().orElse(null)
                    + ": si retrocede solo dagli stati 2 e 3, stato attuale " + s.codice());
        }
        annullaPrelievoPreparato(bpm);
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

    /**
     * Riapre il camion chiuso (6 -> 5) per correggere il carico. Solo finche' nessuna consegna e' stata creata:
     * dopo, il carico e' gia' in SAP e si corregge li'.
     */
    public static void riapriCamion(Viaggio v) {
        richiedi(v, StatoCarico.CHIUSO, "riapertura camion");
        if (v.bpm().stream().anyMatch(b -> b.consegna().isPresent())) {
            throw new TransizioneNonAmmessa("Camion non riapribile: consegne gia' create in SAP ("
                    + String.join(", ", v.bpm().stream().flatMap(b -> b.consegna().stream()).toList()) + ")");
        }
        v.impostaStato(StatoCarico.IN_CARICO);
    }

    /** Le consegne sono state cancellate in SAP: il Viaggio torna a camion chiuso (7 -> 6). */
    public static void annullaSpedizione(Viaggio v) {
        richiedi(v, StatoCarico.SPEDITO, "annullamento spedizione");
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
