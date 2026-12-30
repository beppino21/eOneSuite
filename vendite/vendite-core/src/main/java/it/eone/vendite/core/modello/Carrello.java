package it.eone.vendite.core.modello;

import it.eone.vendite.core.VenditeException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Carrello: l'ordine finche' la suite ne e' padrona (S16). Dopo la conferma resta come copia dell'ordine con il numero
 * dell'ordine nell'ERP; le modifiche passeranno dalle porte (S16, punto 3).
 *
 * <p>L'id e' anche la chiave di idempotenza dell'invio all'ERP: si scrive nell'ordine e lo si cerca prima di
 * ritentare una creazione dall'esito incerto (S17).</p>
 */
public final class Carrello {

    private final String id;
    private final String societa;
    private final String cliente;
    private final String valuta;
    private final String creatoDa;
    private final Instant creatoIl;
    private final List<RigaCarrello> righe = new ArrayList<>();
    private StatoCarrello stato;
    private String confermatoDa;
    private Instant confermatoIl;
    private String ordineErp;

    public Carrello(String id, String societa, String cliente, String valuta, String creatoDa, Instant creatoIl) {
        this(id, societa, cliente, valuta, creatoDa, creatoIl, StatoCarrello.BOZZA, null, null, null, List.of());
    }

    /** Ricostruzione dall'archivio. */
    public Carrello(String id, String societa, String cliente, String valuta, String creatoDa, Instant creatoIl,
                    StatoCarrello stato, String confermatoDa, Instant confermatoIl, String ordineErp,
                    List<RigaCarrello> righe) {
        this.id = Objects.requireNonNull(id, "id");
        this.societa = Objects.requireNonNull(societa, "societa");
        this.cliente = Objects.requireNonNull(cliente, "cliente");
        this.valuta = Objects.requireNonNull(valuta, "valuta");
        this.creatoDa = creatoDa;
        this.creatoIl = Objects.requireNonNull(creatoIl, "creatoIl");
        this.stato = Objects.requireNonNull(stato, "stato");
        this.confermatoDa = confermatoDa;
        this.confermatoIl = confermatoIl;
        this.ordineErp = ordineErp;
        this.righe.addAll(righe);
    }

    public String id() { return id; }
    public String societa() { return societa; }
    public String cliente() { return cliente; }
    public String valuta() { return valuta; }
    public String creatoDa() { return creatoDa; }
    public Instant creatoIl() { return creatoIl; }
    public StatoCarrello stato() { return stato; }
    public String confermatoDa() { return confermatoDa; }
    public Instant confermatoIl() { return confermatoIl; }
    public String ordineErp() { return ordineErp; }
    public List<RigaCarrello> righe() { return List.copyOf(righe); }

    public boolean modificabile() {
        return stato == StatoCarrello.BOZZA;
    }

    public int prossimoNumeroRiga() {
        return righe.stream().mapToInt(RigaCarrello::numero).max().orElse(0) + 10;
    }

    public void aggiungi(RigaCarrello r) {
        richiediBozza();
        if (righe.stream().anyMatch(x -> x.numero() == r.numero())) {
            throw new VenditeException("Riga " + r.numero() + " gia' presente");
        }
        righe.add(r);
    }

    public boolean rimuovi(int numero) {
        richiediBozza();
        return righe.removeIf(r -> r.numero() == numero);
    }

    public void conferma(String utente, Instant quando) {
        richiediBozza();
        if (righe.isEmpty()) throw new VenditeException("Carrello senza righe: niente da confermare");
        stato = StatoCarrello.CONFERMATO;
        confermatoDa = utente;
        confermatoIl = Objects.requireNonNull(quando, "quando");
    }

    public void ordineErp(String numero) {
        if (stato != StatoCarrello.CONFERMATO) throw new VenditeException("Numero d'ordine ERP su un carrello non confermato");
        this.ordineErp = Objects.requireNonNull(numero, "numero");
    }

    public BigDecimal totale() {
        return righe.stream().map(RigaCarrello::importo).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void richiediBozza() {
        if (!modificabile()) throw new VenditeException("Carrello " + id + " gia' confermato: non si modifica piu' qui");
    }
}
