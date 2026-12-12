package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.RiferimentoSchedulazione;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Imballi di eccezione per schedulazione (12/12): l'imballo cambiato dal cruscotto, prima che la schedulazione
 * entri in un Viaggio. Vale al posto di quello dell'anagrafica per pesi e pallet, e passa alla riga BPM.
 */
public interface EccezioniImballo {

    /** Una parte dell'eccezione: collo e bancale (con le loro regole) per una quantita'. */
    record Parte(String collo, String bancale, BigDecimal quantitaPerCollo, int colliPerBancale, BigDecimal quantita) {
        public Parte {
            Objects.requireNonNull(collo, "collo");
            Objects.requireNonNull(bancale, "bancale");
            Objects.requireNonNull(quantitaPerCollo, "quantitaPerCollo");
            Objects.requireNonNull(quantita, "quantita");
        }
    }

    /**
     * L'eccezione di una schedulazione. {@code quantitaSchedulazione}: quanto valeva la schedulazione in SAP quando
     * l'eccezione e' stata decisa; se in SAP cambia, l'eccezione va rivista.
     */
    record Eccezione(RiferimentoSchedulazione schedulazione, BigDecimal quantitaSchedulazione, List<Parte> parti,
                     String utente) {
        public Eccezione {
            Objects.requireNonNull(schedulazione, "schedulazione");
            Objects.requireNonNull(quantitaSchedulazione, "quantitaSchedulazione");
            parti = List.copyOf(parti);
        }
    }

    /** Tutte le eccezioni della societa', per schedulazione (il cruscotto le legge una volta per estrazione). */
    Map<RiferimentoSchedulazione, Eccezione> tutte(String societa);

    Optional<Eccezione> trova(String societa, RiferimentoSchedulazione schedulazione);

    /** Sostituisce l'eccezione della schedulazione. */
    void salva(String societa, Eccezione eccezione);

    void elimina(String societa, RiferimentoSchedulazione schedulazione);

    /** Nessuna eccezione e nessuna possibilita' di salvarne (installazioni senza la tabella). */
    EccezioniImballo NESSUNA = new EccezioniImballo() {
        @Override public Map<RiferimentoSchedulazione, Eccezione> tutte(String societa) { return Map.of(); }
        @Override public Optional<Eccezione> trova(String societa, RiferimentoSchedulazione s) { return Optional.empty(); }
        @Override public void salva(String societa, Eccezione e) {
            throw new UnsupportedOperationException("Imballi di eccezione non attivi in questa installazione");
        }
        @Override public void elimina(String societa, RiferimentoSchedulazione s) { }
    };

    /** In memoria (test, prove). */
    static EccezioniImballo inMemoria() {
        return new EccezioniImballo() {
            private final Map<String, Map<RiferimentoSchedulazione, Eccezione>> dati = new java.util.concurrent.ConcurrentHashMap<>();
            @Override public Map<RiferimentoSchedulazione, Eccezione> tutte(String societa) {
                return Map.copyOf(dati.getOrDefault(societa, Map.of()));
            }
            @Override public Optional<Eccezione> trova(String societa, RiferimentoSchedulazione s) {
                return Optional.ofNullable(dati.getOrDefault(societa, Map.of()).get(s));
            }
            @Override public void salva(String societa, Eccezione e) {
                dati.computeIfAbsent(societa, k -> new java.util.concurrent.ConcurrentHashMap<>()).put(e.schedulazione(), e);
            }
            @Override public void elimina(String societa, RiferimentoSchedulazione s) {
                dati.getOrDefault(societa, new java.util.HashMap<>()).remove(s);
            }
        };
    }
}
