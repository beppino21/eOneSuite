package it.eone.carico.ui;

import it.eone.carico.core.modello.AnagraficaMezzo;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.servizi.MezziService;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Modello della pagina "Mezzi" (12/12): elenco e scheda in modifica, con i valori come li scrive l'utente. */
public class MezziModello implements Serializable {

    private static final long serialVersionUID = 1L;

    private final transient MezziService servizio;
    private final String societa;
    private List<AnagraficaMezzo> elenco = List.of();
    private boolean nuovo = true;
    private String codice = "", descrizione = "", portataKg = "", postiPallet = "", volumeM3 = "", mezzoTm = "";
    private boolean attivo = true;

    public MezziModello(MezziService servizio, String societa) {
        this.servizio = Objects.requireNonNull(servizio);
        this.societa = Objects.requireNonNull(societa);
    }

    public void carica() {
        elenco = servizio.elenco(societa);
    }

    public List<AnagraficaMezzo> elenco() {
        return elenco;
    }

    /** Scheda vuota per un mezzo nuovo. */
    public void nuovo() {
        nuovo = true;
        codice = descrizione = portataKg = postiPallet = volumeM3 = mezzoTm = "";
        attivo = true;
    }

    /** Scheda del mezzo scelto nell'elenco. */
    public void modifica(AnagraficaMezzo m) {
        nuovo = false;
        codice = m.codice();
        descrizione = m.descrizione() == null ? "" : m.descrizione();
        portataKg = testo(m.portataKg());
        postiPallet = String.valueOf(m.postiPallet());
        volumeM3 = testo(m.volumeM3());
        mezzoTm = m.mezzoTm() == null ? "" : m.mezzoTm();
        attivo = m.attivo();
    }

    /** Salva la scheda; un codice nuovo gia' esistente e' rifiutato (si modifica quello). */
    public AnagraficaMezzo salva() {
        if (nuovo && servizio.trova(societa, codice).isPresent()) {
            throw new TransizioneNonAmmessa("Il mezzo " + codice.trim().toUpperCase(java.util.Locale.ROOT)
                    + " esiste gia': sceglierlo nell'elenco per modificarlo");
        }
        BigDecimal portata = numero(portataKg, "Portata kg", true);
        BigDecimal posti = numero(postiPallet, "Posti pallet", false);
        if (posti != null && posti.stripTrailingZeros().scale() > 0) {
            throw new TransizioneNonAmmessa("Posti pallet: numero intero");
        }
        AnagraficaMezzo m = servizio.salva(societa, new AnagraficaMezzo(codice, descrizione, portata,
                posti == null ? 0 : posti.intValue(), numero(volumeM3, "Volume m3", false), mezzoTm, attivo));
        carica();
        modifica(m);
        return m;
    }

    public boolean elimina() {
        boolean fatto = !nuovo && servizio.elimina(societa, codice);
        carica();
        nuovo();
        return fatto;
    }

    private static BigDecimal numero(String t, String campo, boolean obbligatorio) {
        if (t == null || t.isBlank()) {
            if (obbligatorio) throw new TransizioneNonAmmessa(campo + " mancante");
            return null;
        }
        try {
            return ImballoEccezioneModello.leggi(t);
        } catch (NumberFormatException e) {
            throw new TransizioneNonAmmessa(campo + " non e' un numero: " + t);
        }
    }

    private static String testo(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    public boolean isNuovo() { return nuovo; }
    public String getCodice() { return codice; }
    public void setCodice(String v) { codice = v == null ? "" : v; }
    public String getDescrizione() { return descrizione; }
    public void setDescrizione(String v) { descrizione = v == null ? "" : v; }
    public String getPortataKg() { return portataKg; }
    public void setPortataKg(String v) { portataKg = v == null ? "" : v; }
    public String getPostiPallet() { return postiPallet; }
    public void setPostiPallet(String v) { postiPallet = v == null ? "" : v; }
    public String getVolumeM3() { return volumeM3; }
    public void setVolumeM3(String v) { volumeM3 = v == null ? "" : v; }
    public String getMezzoTm() { return mezzoTm; }
    public void setMezzoTm(String v) { mezzoTm = v == null ? "" : v; }
    public boolean isAttivo() { return attivo; }
    public void setAttivo(boolean v) { attivo = v; }
}
