package it.eone.carico.ui;

import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.Conduzione;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.Registro;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.OperazioniCaricoService;
import it.eone.carico.core.servizi.OperazioniCaricoService.RigaManuale;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Logica della schermata di carico manuale, senza CaptainCasa: l'ufficio conduce il carico quando FCS non e'
 * disponibile. Ogni riga BPM propone partita, quantita' e peso lordo stimato; l'operatore li conferma o li
 * corregge (il peso confermato e' "dichiarato" e va sulla consegna). Poi chiusura camion e spedizione in SAP.
 *
 * <p>Il nucleo controlla stati e conduzione; qui si controllano solo i numeri scritti.</p>
 */
public class CaricoManualeModello implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Riga della schermata: la proposta (o la conferma) del nucleo e i testi modificabili. */
    public static final class Riga implements Serializable {
        private static final long serialVersionUID = 1L;
        private final RigaManuale dati;
        private String partita;
        private String quantita;
        private String pesoKg;

        Riga(RigaManuale dati) {
            this.dati = dati;
            this.partita = dati.partita() == null ? "" : dati.partita();
            this.quantita = dati.quantita() == null ? "" : dati.quantita().stripTrailingZeros().toPlainString();
            this.pesoKg = dati.pesoLordoKg() == null ? "" : dati.pesoLordoKg().stripTrailingZeros().toPlainString();
        }

        public RigaManuale dati() { return dati; }
        public String getPartita() { return partita; }
        public void setPartita(String v) { partita = v; }
        public String getQuantita() { return quantita; }
        public void setQuantita(String v) { quantita = v; }
        public String getPesoKg() { return pesoKg; }
        public void setPesoKg(String v) { pesoKg = v; }
    }

    private transient OperazioniCaricoService servizio;
    private transient Supplier<String> utente;
    private final String societa;
    private final long idViaggio;
    private Viaggio viaggio;
    private final List<Riga> righe = new ArrayList<>();
    private List<String> consegne = List.of();
    private List<String> avvisi = List.of();
    private boolean confermaSpedizione;

    public CaricoManualeModello(OperazioniCaricoService servizio, Supplier<String> utente, String societa, long idViaggio) {
        this.servizio = servizio;
        this.utente = utente;
        this.societa = societa;
        this.idViaggio = idViaggio;
    }

    private OperazioniCaricoService servizio() {
        if (servizio == null) {
            servizio = CaricoUi.get().operazioni();
        }
        return servizio;
    }

    private String utente() {
        if (utente == null) {
            utente = CaricoUi.get().utenteCollegato();
        }
        return utente.get();
    }

    public void carica() {
        avvisi = new ArrayList<>();
        // allinea a SAP (uscita merci o consegna cancellata dal backoffice); se SAP non risponde si prosegue
        try {
            servizio().allineaConSap(societa, idViaggio, utente());
        } catch (RuntimeException e) {
            avvisi.add("Stato delle consegne in SAP non verificato: " + e.getMessage());
        }
        viaggio = servizio().dettaglio(societa, idViaggio);
        righe.clear();
        OperazioniCaricoService.righeManuali(viaggio).forEach(r -> righe.add(new Riga(r)));
        confermaSpedizione = false;
    }

    // ------------------------------------------------------------------ azioni

    public void conferma(Riga r) {
        BigDecimal qta = ViaggioModello.numero(r.quantita, "Quantita'");
        BigDecimal peso = ViaggioModello.numero(r.pesoKg, "Peso lordo");
        RigaManuale d = r.dati;
        String nuova = r.partita == null ? "" : r.partita.trim();
        if (d.confermata() && d.pesoDichiarato() && !nuova.equals(d.partita() == null ? "" : d.partita())) {
            // correzione della partita: la conferma vecchia si toglie, altrimenti la riga risulterebbe caricata due volte
            servizio().annullaRigaManuale(societa, idViaggio, d.idBpm(), d.riga(), d.partita(), utente());
        }
        viaggio = servizio().confermaRigaManuale(societa, idViaggio, d.idBpm(), d.riga(), r.partita, qta, peso, utente());
        carica();
    }

    public void annullaConferma(Riga r) {
        RigaManuale d = r.dati;
        viaggio = servizio().annullaRigaManuale(societa, idViaggio, d.idBpm(), d.riga(), d.partita(), utente());
        carica();
    }

    /** Conferma con i valori proposti tutte le righe non ancora confermate (il caso normale: tutto caricato). */
    public int confermaTutte() {
        int n = 0;
        for (Riga r : List.copyOf(righe)) {
            if (!r.dati.confermata()) {
                conferma(r);
                n++;
            }
        }
        return n;
    }

    public void chiudiCamion() {
        viaggio = servizio().chiudiCamionManuale(societa, idViaggio, utente());
        carica();
    }

    /** Riapre il camion per correggere una riga (solo prima che esista una consegna). */
    public void riapriCamion() {
        viaggio = servizio().riapriCamionManuale(societa, idViaggio, utente());
        carica();
    }

    /** Primo clic: chiede conferma; secondo clic: crea le consegne in SAP. true = spedito. */
    public boolean spedisci() {
        if (!confermaSpedizione) {
            confermaSpedizione = true;
            return false;
        }
        confermaSpedizione = false;
        try {
            var esito = servizio().spedisci(societa, idViaggio, utente(), Registro.Origine.UI);
            consegne = esito.consegne();
            carica();
            avvisi.addAll(esito.avvisi());
        } catch (RuntimeException e) {
            carica();   // anche se SAP si e' fermato a meta': le consegne gia' create sono annotate sul BPM
            throw e;
        }
        return true;
    }

    public void lasciaStareSpedizione() { confermaSpedizione = false; }

    public void restituisciAFcs() {
        viaggio = servizio().restituisciAFcs(societa, idViaggio, utente());
        carica();
    }

    // ------------------------------------------------------------------ cosa si puo' fare adesso

    /** Cose da sapere dopo l'ultima operazione (uscita merci non registrata, SAP non verificato). */
    public List<String> avvisi() { return avvisi; }
    public boolean isUscitaMerciDaRegistrare() {
        return viaggio != null && GestioneViaggiService.uscitaMerciDaRegistrare(viaggio);
    }

    public boolean isManuale() { return viaggio != null && viaggio.conduzione() == Conduzione.MANUALE; }
    public boolean isInCarico() { return isManuale() && viaggio.stato() == StatoCarico.IN_CARICO; }
    public boolean isChiuso() { return isManuale() && viaggio.stato() == StatoCarico.CHIUSO; }
    public boolean isConfermaSpedizione() { return confermaSpedizione; }

    public boolean isTutteConfermate() {
        return !righe.isEmpty() && righe.stream().allMatch(r -> r.dati.confermata());
    }

    /** Righe ancora da confermare: la chiusura si puo' fare (non tutto e' sempre caricato), ma va detto. */
    public long daConfermare() {
        return righe.stream().filter(r -> !r.dati.confermata()).count();
    }

    // ------------------------------------------------------------------ dati

    public Viaggio viaggio() { return viaggio; }
    public long idViaggio() { return idViaggio; }
    public List<Riga> righe() { return righe; }

    /** Consegne del Viaggio: quelle dell'ultima spedizione o, se interrotta, quelle gia' create. */
    public List<String> consegne() {
        if (viaggio == null) return consegne;
        List<String> sulBpm = viaggio.bpm().stream().flatMap(b -> b.consegna().stream()).toList();
        return sulBpm.isEmpty() ? consegne : sulBpm;
    }

    public BigDecimal pesoConfermatoKg() {
        return viaggio == null ? BigDecimal.ZERO
                : viaggio.colli().stream().map(Collo::pesoLordoKg).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
