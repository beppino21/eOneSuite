package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.AnagraficaVettore;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Fornitori di SAP abilitati come vettori del carico (12/12, schema 0.4). */
public interface VettoriRepository {

    List<AnagraficaVettore> elenco(String societa);

    Optional<AnagraficaVettore> trova(String societa, String fornitore);

    /** Inserisce o aggiorna. */
    void salva(String societa, AnagraficaVettore vettore);

    /** Vero se c'era. I Viaggi che lo usano tengono il codice. */
    boolean elimina(String societa, String fornitore);

    /** In memoria (test, prove). */
    static VettoriRepository inMemoria() {
        return new VettoriRepository() {
            private final Map<String, Map<String, AnagraficaVettore>> dati = new ConcurrentHashMap<>();
            private Map<String, AnagraficaVettore> di(String s) { return dati.computeIfAbsent(s, k -> new TreeMap<>()); }
            @Override public synchronized List<AnagraficaVettore> elenco(String s) { return List.copyOf(di(s).values()); }
            @Override public synchronized Optional<AnagraficaVettore> trova(String s, String f) { return Optional.ofNullable(di(s).get(f)); }
            @Override public synchronized void salva(String s, AnagraficaVettore v) { di(s).put(v.fornitore(), v); }
            @Override public synchronized boolean elimina(String s, String f) { return di(s).remove(f) != null; }
        };
    }
}
