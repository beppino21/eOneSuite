package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.AnagraficaMezzo;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Anagrafica dei mezzi (12/12, schema 0.3). */
public interface MezziRepository {

    /** Tutti i mezzi della societa' in ordine di codice. */
    List<AnagraficaMezzo> elenco(String societa);

    Optional<AnagraficaMezzo> trova(String societa, String codice);

    /** Inserisce o aggiorna. */
    void salva(String societa, AnagraficaMezzo mezzo);

    /** Vero se c'era. I Viaggi che lo usano restano com'erano (ne hanno copiato i dati). */
    boolean elimina(String societa, String codice);

    /** In memoria (test, prove). */
    static MezziRepository inMemoria() {
        return new MezziRepository() {
            private final Map<String, Map<String, AnagraficaMezzo>> dati = new ConcurrentHashMap<>();
            private Map<String, AnagraficaMezzo> di(String s) { return dati.computeIfAbsent(s, k -> new TreeMap<>()); }
            @Override public synchronized List<AnagraficaMezzo> elenco(String s) { return List.copyOf(di(s).values()); }
            @Override public synchronized Optional<AnagraficaMezzo> trova(String s, String c) { return Optional.ofNullable(di(s).get(c)); }
            @Override public synchronized void salva(String s, AnagraficaMezzo m) { di(s).put(m.codice(), m); }
            @Override public synchronized boolean elimina(String s, String c) { return di(s).remove(c) != null; }
        };
    }
}
