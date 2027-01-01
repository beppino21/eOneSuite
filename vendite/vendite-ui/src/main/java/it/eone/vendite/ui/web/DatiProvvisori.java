package it.eone.vendite.ui.web;

import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.porte.Materiali;
import it.eone.vendite.core.standard.ListiniInMemoria;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;

/**
 * <b>Provvisorio</b>, per il primo traguardo (S24): materiali e listini letti dal file di configurazione, finche'
 * non ci sono l'archivio dei listini (S19) e la lettura dei materiali dall'ERP. Formato:
 * <pre>
 * materiale.A62915=Granulo PE;KG;PLASTICA;1
 *     descrizione;unita' di base;gruppo merci;peso netto kg per unita' di base (vuoto = non noto)
 * listino.prezzo.A62915=12.50
 *     prezzo base per unita' di base, nella valuta della configurazione, sempre valido
 * listino.sconto.1=SCONTO1;1000056;*;10;Sconto cliente
 *     codice;cliente o *;materiale o *;percentuale (10 = sconto del 10%);descrizione
 * </pre>
 */
public final class DatiProvvisori {

    private DatiProvvisori() {
    }

    /** Materiali dal file; vuoto se il file non ne ha. */
    public static Optional<Materiali> materiali(Properties p) {
        Map<String, Materiale> m = new TreeMap<>();
        for (String k : p.stringPropertyNames()) {
            if (!k.startsWith("materiale.")) continue;
            String codice = k.substring("materiale.".length()).trim().toUpperCase(Locale.ROOT);
            String[] x = (p.getProperty(k) + ";;;;").split(";", -1);
            if (x[1].isBlank()) throw new IllegalStateException(k + ": manca l'unita' di base");
            m.put(codice, new Materiale(codice, x[0].trim(), x[1].trim().toUpperCase(Locale.ROOT),
                    x[2].isBlank() ? null : x[2].trim(), x[3].isBlank() ? null : new BigDecimal(x[3].trim())));
        }
        if (m.isEmpty()) return Optional.empty();
        return Optional.of((societa, codice) -> Optional.ofNullable(codice == null ? null
                : m.get(codice.trim().toUpperCase(Locale.ROOT))));
    }

    /** Numero di listini nel file (prezzi piu' sconti). */
    public static int righeListino(Properties p) {
        return (int) p.stringPropertyNames().stream().filter(k -> k.startsWith("listino.")).count();
    }

    /** Aggiunge al listino in memoria i prezzi e gli sconti del file. */
    public static ListiniInMemoria listini(Properties p, String societa, String valuta, ListiniInMemoria l) {
        for (String k : new TreeMap<>(Map.copyOf(p)).keySet().stream().map(Object::toString).toList()) {
            String v = p.getProperty(k).trim();
            if (k.startsWith("listino.prezzo.")) {
                String mat = k.substring("listino.prezzo.".length()).trim().toUpperCase(Locale.ROOT);
                l.prezzo(societa, mat, valuta, new BigDecimal(v), null, null);
            } else if (k.startsWith("listino.sconto.")) {
                String[] x = (v + ";;;;").split(";", -1);
                if (x[0].isBlank() || x[3].isBlank()) throw new IllegalStateException(k + ": servono codice e percentuale");
                l.sconto(societa, tutti(x[1]), tutti(x[2]) == null ? null : tutti(x[2]).toUpperCase(Locale.ROOT),
                        x[0].trim(), new BigDecimal(x[3].trim()), x[4].isBlank() ? x[0].trim() : x[4].trim(), null, null);
            }
        }
        return l;
    }

    private static String tutti(String v) {
        return v == null || v.isBlank() || v.trim().equals("*") ? null : v.trim().toUpperCase(Locale.ROOT);
    }
}
