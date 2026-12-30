package it.eone.vendite.core.standard;

import it.eone.vendite.core.prezzi.Listini;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Listino di riferimento in memoria: per i test, le demo e il mockup. Righe con validita' (da/a inclusi, a null =
 * senza scadenza); sconto con cliente null = per tutti, materiale null = per tutti i materiali.
 */
public final class ListiniInMemoria implements Listini {

    private record Prezzo(String societa, String materiale, String valuta, BigDecimal prezzo, LocalDate da, LocalDate a) {}

    private record RigaSconto(String societa, String cliente, String materiale, Sconto sconto, LocalDate da, LocalDate a) {}

    private final List<Prezzo> prezzi = new CopyOnWriteArrayList<>();
    private final List<RigaSconto> sconti = new CopyOnWriteArrayList<>();

    public ListiniInMemoria prezzo(String societa, String materiale, String valuta, BigDecimal prezzo, LocalDate da,
                                   LocalDate a) {
        prezzi.add(new Prezzo(societa, materiale, valuta, Objects.requireNonNull(prezzo), da, a));
        return this;
    }

    public ListiniInMemoria sconto(String societa, String cliente, String materiale, String codice,
                                   BigDecimal percentuale, String descrizione, LocalDate da, LocalDate a) {
        sconti.add(new RigaSconto(societa, cliente, materiale, new Sconto(codice, percentuale, descrizione), da, a));
        return this;
    }

    private static boolean valido(LocalDate da, LocalDate a, LocalDate data) {
        return (da == null || !data.isBefore(da)) && (a == null || !data.isAfter(a));
    }

    @Override
    public Optional<BigDecimal> prezzoBase(String societa, String materiale, String valuta, LocalDate data) {
        return prezzi.stream()
                .filter(p -> p.societa.equals(societa) && p.materiale.equals(materiale) && p.valuta.equals(valuta)
                        && valido(p.da, p.a, data))
                .map(Prezzo::prezzo).findFirst();
    }

    @Override
    public List<Sconto> sconti(String societa, String cliente, String materiale, LocalDate data) {
        List<Sconto> out = new ArrayList<>();
        for (RigaSconto s : sconti) {
            if (s.societa.equals(societa) && (s.cliente == null || s.cliente.equals(cliente))
                    && (s.materiale == null || s.materiale.equals(materiale)) && valido(s.da, s.a, data)) {
                out.add(s.sconto);
            }
        }
        return out;
    }
}
