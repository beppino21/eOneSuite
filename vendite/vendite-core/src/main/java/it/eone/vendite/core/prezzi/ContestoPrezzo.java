package it.eone.vendite.core.prezzi;

import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.Materiale;
import it.eone.vendite.core.modello.Quantita;
import it.eone.vendite.core.modello.VincoloConfezione;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Cio' che un passo del motore sa della riga, e dove aggiunge i suoi componenti. I componenti si applicano in
 * ordine: una percentuale agisce sul valore raggiunto fin li' (sconti in cascata).
 */
public final class ContestoPrezzo {

    private final String societa;
    private final String cliente;
    private final Materiale materiale;
    private final Quantita quantita;
    private final VincoloConfezione vincolo;
    private final LocalDate data;
    private final String valuta;
    private final List<ComponentePrezzo> componenti = new ArrayList<>();
    private BigDecimal corrente = BigDecimal.ZERO;

    public ContestoPrezzo(String societa, String cliente, Materiale materiale, Quantita quantita,
                          VincoloConfezione vincolo, LocalDate data, String valuta) {
        this.societa = Objects.requireNonNull(societa, "societa");
        this.cliente = Objects.requireNonNull(cliente, "cliente");
        this.materiale = Objects.requireNonNull(materiale, "materiale");
        this.quantita = Objects.requireNonNull(quantita, "quantita");
        this.vincolo = Objects.requireNonNull(vincolo, "vincolo");
        this.data = Objects.requireNonNull(data, "data");
        this.valuta = Objects.requireNonNull(valuta, "valuta");
    }

    public String societa() { return societa; }
    public String cliente() { return cliente; }
    public Materiale materiale() { return materiale; }
    public Quantita quantita() { return quantita; }
    public VincoloConfezione vincolo() { return vincolo; }
    public LocalDate data() { return data; }
    public String valuta() { return valuta; }

    public boolean haPrezzo() {
        return componenti.stream().anyMatch(c -> c.tipo() == TipoComponente.PREZZO);
    }

    /** Valore unitario raggiunto fin qui. */
    public BigDecimal corrente() {
        return corrente;
    }

    public List<ComponentePrezzo> componenti() {
        return List.copyOf(componenti);
    }

    public ContestoPrezzo prezzo(String codice, BigDecimal prezzoUnitario, String descrizione) {
        if (haPrezzo()) throw new VenditeException("Prezzo base gia' presente: un solo prezzo per riga");
        if (!componenti.isEmpty()) throw new VenditeException("Il prezzo base deve essere il primo componente");
        if (prezzoUnitario.signum() < 0) throw new VenditeException("Prezzo base negativo per " + materiale.codice());
        return aggiungi(new ComponentePrezzo(codice, TipoComponente.PREZZO, prezzoUnitario,
                prezzoUnitario.setScale(MotorePrezzi.SCALA_UNITARIO, RoundingMode.HALF_UP), descrizione));
    }

    /** Percentuale sul valore corrente: -10 = sconto del 10%, +3 = maggiorazione del 3%. */
    public ContestoPrezzo percentuale(String codice, BigDecimal percentuale, String descrizione) {
        richiediPrezzo(codice);
        BigDecimal effetto = corrente.multiply(percentuale).movePointLeft(2)
                .setScale(MotorePrezzi.SCALA_UNITARIO, RoundingMode.HALF_UP);
        return aggiungi(new ComponentePrezzo(codice, TipoComponente.PERCENTUALE, percentuale, effetto, descrizione));
    }

    /** Importo per unita' di base: negativo = sconto, positivo = addebito. */
    public ContestoPrezzo importo(String codice, BigDecimal importoUnitario, String descrizione) {
        richiediPrezzo(codice);
        return aggiungi(new ComponentePrezzo(codice, TipoComponente.IMPORTO, importoUnitario,
                importoUnitario.setScale(MotorePrezzi.SCALA_UNITARIO, RoundingMode.HALF_UP), descrizione));
    }

    private void richiediPrezzo(String codice) {
        if (!haPrezzo()) throw new VenditeException("Componente " + codice + " senza prezzo base");
    }

    private ContestoPrezzo aggiungi(ComponentePrezzo c) {
        componenti.add(c);
        corrente = corrente.add(c.effettoUnitario());
        return this;
    }
}
