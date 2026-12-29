package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.regole.CalcoloCopertura.Copertura;
import it.eone.carico.core.regole.EsitoCopertura;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/**
 * Riga del cruscotto di approntamento: una schedulazione aperta, la sua copertura con lo stock E
 * lo stock libero del materiale nello stabilimento e la stima di imballi, pallet e peso lordo
 * (vuota se l'imballo del materiale per quel cliente non e' definito).
 *
 * <p>Anche le righe scoperte si possono aggregare in un BPM: capita che la produzione, sollecitata,
 * le completi prima del carico.</p>
 */
public record RigaCruscotto(SchedulazioneAperta schedulazione, Copertura copertura, BigDecimal stockLibero,
                            Optional<StimaCarico> stima, EsitoImballo imballo, InCoda inCoda,
                            java.util.List<String> fuoriFlusso) {

    /** Con l'eventuale coda, senza consegne fuori flusso. */
    public RigaCruscotto(SchedulazioneAperta schedulazione, Copertura copertura, BigDecimal stockLibero,
                         Optional<StimaCarico> stima, EsitoImballo imballo, InCoda inCoda) {
        this(schedulazione, copertura, stockLibero, stima, imballo, inCoda, java.util.List.of());
    }

    /**
     * Sulla posizione c'e' una consegna aperta (senza uscita merci) che nessun BPM del modulo ha creato (24/12): si
     * evidenzia e non si mette in un Viaggio, che si fermerebbe comunque all'allineamento con SAP. Prima va chiusa
     * o cancellata in SAP.
     */
    public boolean isFuoriFlusso() {
        return !fuoriFlusso.isEmpty();
    }

    /**
     * Si puo' scegliere per un Viaggio: non e' gia' in un Viaggio, non ha consegne fuori flusso e l'ordine non e'
     * bloccato in SAP (credito non approvato, blocco di consegna; 29/12).
     */
    public boolean isSelezionabile() {
        return !isInCoda() && !isFuoriFlusso() && !isBloccata();
    }

    /** L'ordine e' bloccato in SAP: SAP non creerebbe la consegna (29/12). */
    public boolean isBloccata() {
        return schedulazione.bloccata();
    }

    /**
     * La schedulazione e' gia' in un Viaggio ancora nello stato iniziale: si mostra "in coda", non si seleziona
     * e non entra nei totali. Partite: quelle impegnate nel BPM (possono mancare).
     */
    public record InCoda(long idViaggio, java.util.List<String> partite) {
        public InCoda {
            partite = partite == null ? java.util.List.of() : java.util.List.copyOf(partite);
        }
    }

    /** Riga da caricare (non in coda). */
    public RigaCruscotto(SchedulazioneAperta schedulazione, Copertura copertura, BigDecimal stockLibero,
                         Optional<StimaCarico> stima, EsitoImballo imballo) {
        this(schedulazione, copertura, stockLibero, stima, imballo, null);
    }

    /** Senza l'esito dell'imballo (test e dati gia' calcolati). */
    public RigaCruscotto(SchedulazioneAperta schedulazione, Copertura copertura, BigDecimal stockLibero,
                         Optional<StimaCarico> stima) {
        this(schedulazione, copertura, stockLibero, stima, null, null);
    }

    /** Gia' in un Viaggio in composizione. */
    public boolean isInCoda() {
        return inCoda != null;
    }

    /** Imballo risolto (codice e origine), se c'e'. */
    public Optional<EsitoImballo.Risolto> imballoRisolto() {
        return imballo instanceof EsitoImballo.Risolto r ? Optional.of(r) : Optional.empty();
    }

    public RigaCruscotto {
        Objects.requireNonNull(schedulazione, "schedulazione");
        Objects.requireNonNull(copertura, "copertura");
        stockLibero = stockLibero == null ? BigDecimal.ZERO : stockLibero;
        stima = stima == null ? Optional.empty() : stima;
        fuoriFlusso = fuoriFlusso == null ? java.util.List.of() : java.util.List.copyOf(fuoriFlusso);
    }

    public EsitoCopertura esito() {
        return copertura.esito();
    }

    public Optional<Integer> pallet() {
        return stima.map(StimaCarico::pallet);
    }

    public Optional<BigDecimal> pesoLordoStimatoKg() {
        return stima.flatMap(StimaCarico::pesoLordoKg);
    }

    public BigDecimal quantita() {
        return schedulazione.quantitaDaCaricare();
    }
}
