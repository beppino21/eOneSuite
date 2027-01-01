package it.eone.vendite.ui;

import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.StatoCarrello;
import it.eone.vendite.core.modello.StatoInvio;

import java.io.Serializable;
import java.util.List;
import java.util.Objects;

/**
 * Modello della pagina "Ordini": gli ordini recenti della societa' con lo stato dell'invio all'ERP (S17, S18).
 * "Da guardare" sono quelli che aspettano una persona: respinti, prezzo diverso, da verificare.
 */
public class OrdiniModello implements Serializable {

    private static final long serialVersionUID = 1L;
    public static final int LIMITE = 200;

    /** Un ordine come lo vede l'utente. */
    public record Voce(String carrelloId, String idBreve, String cliente, String creato, String creatoDa, int righe,
                       String totale, String stato, String numeroErp, String esito, String colore,
                       boolean daGuardare) {
    }

    private final transient VenditeUi.Installazione installazione;
    private List<Voce> voci = List.of();
    private boolean soloDaGuardare;

    public OrdiniModello(VenditeUi.Installazione installazione) {
        this.installazione = Objects.requireNonNull(installazione);
    }

    public void carica() {
        voci = installazione.archivio().recenti(installazione.societa(), LIMITE).stream().map(this::voce)
                .filter(v -> !soloDaGuardare || v.daGuardare()).toList();
    }

    public List<Voce> voci() {
        return voci;
    }

    public String getRiepilogo() {
        long guardare = voci.stream().filter(Voce::daGuardare).count();
        return voci.size() + " ordini" + (guardare > 0 ? ", " + guardare + " da guardare" : "");
    }

    /** Chiede l'invio subito, senza aspettare il giro dello scheduler. */
    public void inviaOra() {
        installazione.inviaOra().run();
    }

    private Voce voce(Carrello c) {
        List<RichiestaInvio> rr = installazione.archivio().richieste(c.id());
        RichiestaInvio r = rr.isEmpty() ? null : rr.get(rr.size() - 1);
        StatoInvio s = r == null ? null : r.stato();
        boolean guardare = s == StatoInvio.RESPINTA || s == StatoInvio.PREZZO_DIVERSO || s == StatoInvio.DA_VERIFICARE;
        String numero = c.ordineErp() != null ? c.ordineErp() : r == null || r.numeroErp() == null ? "" : r.numeroErp();
        return new Voce(c.id(), c.id().substring(0, Math.min(8, c.id().length())), c.cliente(),
                Formati.dataOra(c.creatoIl()), c.creatoDa(), c.righe().size(),
                Formati.importo(c.totale()) + " " + c.valuta(), stato(c, s), numero,
                r == null || r.ultimoEsito() == null ? "" : r.ultimoEsito(), colore(c, s), guardare);
    }

    static String stato(Carrello c, StatoInvio s) {
        if (c.stato() == StatoCarrello.BOZZA) return "Bozza";
        if (s == null) return "Confermato";
        return switch (s) {
            case DA_INVIARE -> "Da inviare";
            case INCERTA -> "Invio in corso";
            case INVIATA -> "Creato, netto da confrontare";
            case ALLINEATA -> "Creato nell'ERP";
            case PREZZO_DIVERSO -> "Prezzo diverso nell'ERP";
            case RESPINTA -> "Respinto dall'ERP";
            case DA_VERIFICARE -> "Da verificare";
        };
    }

    static String colore(Carrello c, StatoInvio s) {
        if (c.stato() == StatoCarrello.BOZZA) return "#F5F5F5";
        if (s == null) return "#FFFFFF";
        return switch (s) {
            case DA_INVIARE, INCERTA, INVIATA -> "#FFF8E1";
            case ALLINEATA -> "#E8F5E9";
            case PREZZO_DIVERSO, RESPINTA, DA_VERIFICARE -> "#FFEBEE";
        };
    }

    public boolean isSoloDaGuardare() { return soloDaGuardare; }
    public void setSoloDaGuardare(boolean v) { soloDaGuardare = v; }
}
