package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.Viaggio;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * Persistenza dei Viaggi con i loro BPM, righe, partite e colli.
 */
public interface ViaggioRepository {

    /** Inserisce o aggiorna il Viaggio e tutto il suo contenuto; assegna gli id mancanti. */
    void salva(Viaggio viaggio);

    Optional<Viaggio> trova(String societa, long idViaggio);

    List<Viaggio> perStato(String societa, StatoCarico stato);

    /** Cancella il Viaggio con BPM, righe, partite e colli. false se non c'era. */
    boolean elimina(String societa, long idViaggio);

    /**
     * Viaggi spediti con almeno una consegna senza uscita merci: la lista di lavoro del backoffice.
     * Implementazione di base sui Viaggi spediti; quella JDBC interroga direttamente i BPM.
     */
    /** Numeri dei Viaggi per il menu (17/12): per stato, piu' le due liste di lavoro del backoffice. */
    record Riepilogo(java.util.Map<StatoCarico, Integer> perStato, int uscitaMerciDaRegistrare,
                     int ordiniTrasportoDaCreare) {
        public Riepilogo {
            java.util.EnumMap<StatoCarico, Integer> m = new java.util.EnumMap<>(StatoCarico.class);
            for (StatoCarico s : StatoCarico.values()) m.put(s, 0);
            if (perStato != null) m.putAll(perStato);
            perStato = java.util.Collections.unmodifiableMap(m);
        }

        public int di(StatoCarico s) { return perStato.get(s); }
        public int totale() { return perStato.values().stream().mapToInt(Integer::intValue).sum(); }
        /** Non ancora spediti. */
        public int attivi() { return totale() - di(StatoCarico.SPEDITO); }
    }

    /** Implementazione di base sulle liste; quella JDBC conta direttamente. */
    default Riepilogo riepilogo(String societa) {
        java.util.Map<StatoCarico, Integer> m = new java.util.EnumMap<>(StatoCarico.class);
        for (StatoCarico s : StatoCarico.values()) m.put(s, perStato(societa, s).size());
        return new Riepilogo(m, conUscitaMerciDaRegistrare(societa).size(), conOrdineTrasportoDaCreare(societa).size());
    }

    default List<Viaggio> conUscitaMerciDaRegistrare(String societa) {
        return perStato(societa, StatoCarico.SPEDITO).stream()
                .filter(v -> v.bpm().stream().anyMatch(b -> b.consegna().isPresent() && !b.uscitaMerci()))
                .toList();
    }

    /**
     * Viaggi con consegne e ordine di trasporto da creare o rimasto a meta' (15/12), a qualunque stato e data:
     * nessun FO deve restare dimenticato. Implementazione di base sui Viaggi chiusi e spediti.
     */
    default List<Viaggio> conOrdineTrasportoDaCreare(String societa) {
        List<Viaggio> out = new java.util.ArrayList<>();
        for (StatoCarico s : List.of(StatoCarico.CHIUSO, StatoCarico.SPEDITO)) {
            perStato(societa, s).stream().filter(Viaggio::ordineTrasportoDaCreare).forEach(out::add);
        }
        return out;
    }

    /**
     * Schedulazione gia' in un BPM di un Viaggio non ancora spedito, con la partita proposta (se c'e').
     * Una riga per partita; {@code partita} e {@code quantita} null se la riga non ha partite.
     */
    record Impegno(long idViaggio, RiferimentoSchedulazione schedulazione, String partita, BigDecimal quantita,
                   it.eone.carico.core.modello.StatoCarico statoViaggio) {

        /** Senza lo stato del Viaggio (non serve a chi toglie solo lo stock impegnato). */
        public Impegno(long idViaggio, RiferimentoSchedulazione schedulazione, String partita, BigDecimal quantita) {
            this(idViaggio, schedulazione, partita, quantita, null);
        }

        /** Il Viaggio e' ancora nello stato iniziale (solo creato): la riga si mostra "in coda" nel cruscotto. */
        public boolean inComposizione() {
            return statoViaggio == it.eone.carico.core.modello.StatoCarico.IN_COMPOSIZIONE;
        }
    }

    /** Impegni dei Viaggi non ancora spediti (stato diverso da SPEDITO): il cruscotto li esclude e li toglie dallo stock E. */
    List<Impegno> impegniAperti(String societa);

    /**
     * Tra le consegne date, quelle create dal flusso (annotate su un BPM della societa'): le altre sono state fatte
     * in SAP fuori dal flusso. Di base nessuna: chi la usa per il controllo di allineamento deve implementarla.
     */
    default java.util.Set<String> consegneDelFlusso(String societa, java.util.Collection<String> consegne) {
        return java.util.Set.of();
    }
}
