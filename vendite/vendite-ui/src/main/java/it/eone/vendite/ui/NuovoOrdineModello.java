package it.eone.vendite.ui;

import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.prezzi.ComponentePrezzo;
import it.eone.vendite.core.prezzi.TipoComponente;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Modello della pagina "Nuovo ordine" da backoffice (primo traguardo): cliente, righe con materiale e quantita',
 * prezzo calcolato dal motore con la sua derivazione, conferma. Il carrello nasce alla prima riga; da li' il
 * cliente non si cambia (cambierebbe prezzi e confezioni). In Java puro: si prova senza server.
 */
public class NuovoOrdineModello implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Una riga come la vede l'utente. */
    public record RigaVista(int numero, String materiale, String descrizione, String inserita, String richiesta,
                            String confezionata, String nettoUnitario, String importo, String peso) {
    }

    /** Un componente del prezzo come lo vede l'utente. */
    public record PassoVista(String descrizione, String valore, String effettoUnitario) {
    }

    private final transient VenditeUi.Installazione installazione;
    private String carrelloId;
    private String cliente = "";
    private String materiale = "";
    private String quantita = "";
    private UnitaInserimento unita = UnitaInserimento.BASE;
    private VincoloConfezione vincolo;
    private Integer rigaScelta;

    public NuovoOrdineModello(VenditeUi.Installazione installazione) {
        this.installazione = Objects.requireNonNull(installazione);
        this.vincolo = installazione.vincoloPredefinito();
    }

    // ------------------------------------------------------------------ azioni

    /** Aggiunge la riga scritta nei campi; alla prima riga crea il carrello per il cliente. */
    public RigaCarrello aggiungi() {
        if (cliente.isBlank()) throw new VenditeException("Indicare il cliente");
        if (materiale.isBlank()) throw new VenditeException("Indicare il materiale");
        BigDecimal q;
        try {
            q = Formati.leggi(quantita);
        } catch (NumberFormatException e) {
            throw new VenditeException("Quantita' non valida: " + quantita);
        }
        if (carrelloId == null) {
            Carrello c = installazione.carrelli().nuovo(installazione.societa(), cliente.trim().toUpperCase(Locale.ROOT),
                    installazione.valuta(), installazione.utente());
            carrelloId = c.id();
        }
        RigaCarrello r = installazione.carrelli().aggiungiRiga(carrelloId, materiale.trim().toUpperCase(Locale.ROOT),
                unita, q, vincolo);
        materiale = "";
        quantita = "";
        rigaScelta = r.numero();
        return r;
    }

    public void rimuovi(int numero) {
        if (carrelloId == null) return;
        installazione.carrelli().rimuoviRiga(carrelloId, numero);
        if (rigaScelta != null && rigaScelta == numero) rigaScelta = null;
    }

    /** Conferma il carrello: l'invio all'ERP lo fa il job (S17). La pagina riparte da un ordine vuoto. */
    public RichiestaInvio conferma() {
        if (carrelloId == null || carrello().righe().isEmpty()) {
            throw new VenditeException("Nessuna riga da confermare");
        }
        RichiestaInvio r = installazione.carrelli().conferma(carrelloId, installazione.utente());
        installazione.inviaOra().run();
        nuovo();
        return r;
    }

    /** Ordine vuoto: il carrello in bozza, se c'era, resta nell'archivio (si vede in "Ordini"). */
    public void nuovo() {
        carrelloId = null;
        cliente = "";
        materiale = "";
        quantita = "";
        unita = UnitaInserimento.BASE;
        vincolo = installazione.vincoloPredefinito();
        rigaScelta = null;
    }

    // ------------------------------------------------------------------ lettura

    private Carrello carrello() {
        return installazione.carrelli().carrello(carrelloId);
    }

    public boolean isConCarrello() {
        return carrelloId != null;
    }

    public String getCarrelloId() {
        return carrelloId;
    }

    public boolean isClienteModificabile() {
        return carrelloId == null;
    }

    public List<RigaVista> righe() {
        if (carrelloId == null) return List.of();
        return carrello().righe().stream().map(NuovoOrdineModello::vista).toList();
    }

    public String getTotale() {
        if (carrelloId == null) return "";
        return Formati.importo(carrello().totale()) + " " + installazione.valuta();
    }

    public int getNumeroRighe() {
        return carrelloId == null ? 0 : carrello().righe().size();
    }

    /** Derivazione del prezzo della riga scelta (ultima aggiunta o cliccata). */
    public List<PassoVista> derivazione() {
        if (carrelloId == null || rigaScelta == null) return List.of();
        return carrello().righe().stream().filter(r -> r.numero() == rigaScelta).findFirst()
                .map(r -> r.prezzo().componenti().stream().map(NuovoOrdineModello::passo).toList())
                .orElse(List.of());
    }

    public String getTitoloDerivazione() {
        return rigaScelta == null ? "Prezzo: scegliere una riga" : "Prezzo della riga " + rigaScelta;
    }

    public void scegliRiga(int numero) {
        rigaScelta = numero;
    }

    static RigaVista vista(RigaCarrello r) {
        String conf = Formati.numero(r.confezionata().quantita()) + " " + r.unitaBase();
        if (r.confezionata().colli() != null) conf += " = " + Formati.numero(r.confezionata().colli()) + " colli";
        if (r.confezionata().supporti() != null) conf += ", " + Formati.numero(r.confezionata().supporti()) + " supporti";
        String inserita = Formati.numero(r.quantitaInserita()) + " " + switch (r.unitaInserita()) {
            case BASE -> r.unitaBase();
            case COLLO -> "colli";
            case SUPPORTO -> "supporti";
        };
        return new RigaVista(r.numero(), r.materiale(), r.descrizione() == null ? "" : r.descrizione(), inserita,
                Formati.numero(r.quantitaRichiesta()) + " " + r.unitaBase(), conf,
                Formati.numero(r.prezzo().nettoUnitario()), Formati.importo(r.importo()),
                r.pesoNettoKg() == null ? "" : Formati.numero(r.pesoNettoKg()) + " kg");
    }

    static PassoVista passo(ComponentePrezzo c) {
        String valore = c.tipo() == TipoComponente.PERCENTUALE ? Formati.numero(c.valore()) + "%" : Formati.numero(c.valore());
        String descr = c.descrizione() == null || c.descrizione().isBlank() ? c.codice() : c.descrizione();
        return new PassoVista(descr, valore, Formati.numero(c.effettoUnitario()));
    }

    // ------------------------------------------------------------------ campi

    public String getCliente() { return cliente; }
    public void setCliente(String v) { if (carrelloId == null) cliente = v == null ? "" : v; }
    public String getMateriale() { return materiale; }
    public void setMateriale(String v) { materiale = v == null ? "" : v; }
    public String getQuantita() { return quantita; }
    public void setQuantita(String v) { quantita = v == null ? "" : v; }
    public String getUnita() { return unita.name(); }
    public void setUnita(String v) { unita = v == null || v.isBlank() ? UnitaInserimento.BASE : UnitaInserimento.valueOf(v); }
    public String getVincolo() { return vincolo.name(); }
    public void setVincolo(String v) { vincolo = v == null || v.isBlank() ? installazione.vincoloPredefinito() : VincoloConfezione.valueOf(v); }
}
