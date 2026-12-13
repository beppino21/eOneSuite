package it.eone.carico.core.stampe;

import it.eone.carico.core.modello.PartitaBpm;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Divisione dei pallet di una riga tra le sue partite, per buono ed etichette. */
public final class Pallet {

    private Pallet() {
    }

    /**
     * I pallet della riga divisi tra le sue partite, in proporzione alla quantita' (almeno uno per partita): la stima
     * dice quanti pallet in tutto, non quale partita va su quale pallet. Senza partite: un'unica voce senza lotto.
     */
    public static Map<String, Integer> perPartita(List<PartitaBpm> partite, int pallet) {
        Map<String, Integer> out = new LinkedHashMap<>();
        List<PartitaBpm> valide = partite.stream().filter(p -> p.quantita() != null && p.quantita().signum() > 0).toList();
        if (valide.isEmpty()) {
            out.put("", pallet);
            return out;
        }
        if (valide.size() == 1) {
            out.put(valide.get(0).partita(), pallet);
            return out;
        }
        int totale = Math.max(pallet, valide.size());
        BigDecimal somma = valide.stream().map(PartitaBpm::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
        int assegnati = 0;
        Map<String, BigDecimal> resti = new LinkedHashMap<>();
        for (PartitaBpm p : valide) {
            BigDecimal quota = p.quantita().multiply(BigDecimal.valueOf(totale)).divide(somma, 6, RoundingMode.HALF_UP);
            int intero = Math.max(1, quota.setScale(0, RoundingMode.DOWN).intValue());
            out.merge(p.partita(), intero, Integer::sum);
            resti.merge(p.partita(), quota.subtract(BigDecimal.valueOf(intero)), BigDecimal::add);
            assegnati += intero;
        }
        // i pallet che mancano alle partite con il resto piu' grande (metodo dei resti)
        List<String> perResto = new ArrayList<>(resti.keySet());
        perResto.sort((a, b) -> resti.get(b).compareTo(resti.get(a)));
        for (int i = 0; assegnati < totale; i = (i + 1) % perResto.size()) {
            out.merge(perResto.get(i), 1, Integer::sum);
            assegnati++;
        }
        return out;
    }

}
