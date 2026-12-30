package it.eone.vendite.core.porte;

import it.eone.vendite.core.modello.Materiale;

import java.util.Optional;

/** Lettura dei materiali dall'ERP (unita' di base, gruppo merci, peso). */
public interface Materiali {
    Optional<Materiale> materiale(String societa, String codice);
}
