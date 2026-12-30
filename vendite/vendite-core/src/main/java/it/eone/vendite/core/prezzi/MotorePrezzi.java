package it.eone.vendite.core.prezzi;

import it.eone.vendite.core.VenditeException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Motore prezzi a passi: il prezzo si calcola in un solo posto, la suite (D2). Esegue i passi in ordine e restituisce
 * il prezzo con la sua derivazione.
 *
 * <p>Arrotondamenti: ogni componente a {@value #SCALA_UNITARIO} decimali per unita' di base, l'importo della riga a
 * {@value PrezzoRiga#SCALA_IMPORTO}. Con la strategia "componenti" l'ERP puo' arrotondare diversamente: dopo la
 * creazione dell'ordine si confronta il netto (S18).</p>
 */
public final class MotorePrezzi {

    public static final int SCALA_UNITARIO = 4;

    private final List<PassoPrezzo> passi;

    public MotorePrezzi(List<PassoPrezzo> passi) {
        this.passi = List.copyOf(Objects.requireNonNull(passi, "passi"));
    }

    public PrezzoRiga calcola(ContestoPrezzo contesto) {
        for (PassoPrezzo p : passi) p.applica(contesto);
        if (!contesto.haPrezzo()) {
            throw new VenditeException("Nessun prezzo di listino per il materiale " + contesto.materiale().codice()
                    + " (cliente " + contesto.cliente() + ", " + contesto.data() + ")");
        }
        BigDecimal netto = contesto.corrente().setScale(SCALA_UNITARIO, RoundingMode.HALF_UP);
        if (netto.signum() <= 0) {
            // l'ERP non accetta prezzo zero in creazione (Connettore Vendite, cap. 4): omaggi e campioni avranno un percorso loro
            throw new VenditeException("Prezzo netto non positivo (" + netto.toPlainString() + ") per il materiale "
                    + contesto.materiale().codice());
        }
        return new PrezzoRiga(contesto.componenti(), netto, contesto.valuta());
    }
}
