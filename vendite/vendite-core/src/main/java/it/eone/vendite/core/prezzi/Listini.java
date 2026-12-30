package it.eone.vendite.core.prezzi;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Dati del listino di riferimento dello standard (S19: i listini stanno nella suite): prezzo base per unita' di base e
 * sconti in cascata, con validita'. Le dimensioni di settore (ceramica: scelta, formato, zone...) stanno nel
 * verticale con passi propri. Per ora solo in memoria: archivio e pagine di manutenzione vengono con la gestione dei
 * listini (Vendite - Impostazione, cap. 9, fase 3).
 */
public interface Listini {

    Optional<BigDecimal> prezzoBase(String societa, String materiale, String valuta, LocalDate data);

    /** Sconti da applicare in cascata, nell'ordine. Percentuali positive: 10 = sconto del 10%. */
    List<Sconto> sconti(String societa, String cliente, String materiale, LocalDate data);

    record Sconto(String codice, BigDecimal percentuale, String descrizione) {}
}
