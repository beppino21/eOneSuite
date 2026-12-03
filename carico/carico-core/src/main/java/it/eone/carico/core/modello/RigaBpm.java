package it.eone.carico.core.modello;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Riga del BPM: una schedulazione d'ordine di vendita (ex ZFCS_BPMP).
 */
public class RigaBpm {

    private final int riga;
    private final RiferimentoSchedulazione schedulazione;
    private final String materiale;
    private final String descrizione;
    private BigDecimal quantita;
    private final String unitaMisura;
    private EsitoImballo imballo;
    private StimaCarico stima;
    /** UUID della Freight Unit TM collegata, se TM e' attivo. */
    private String freightUnitUuid;
    private final List<PartitaBpm> partite = new ArrayList<>();

    public RigaBpm(int riga, RiferimentoSchedulazione schedulazione, String materiale, String descrizione,
                   BigDecimal quantita, String unitaMisura) {
        this.riga = riga;
        this.schedulazione = Objects.requireNonNull(schedulazione, "schedulazione");
        this.materiale = Objects.requireNonNull(materiale, "materiale");
        this.descrizione = descrizione;
        this.quantita = Objects.requireNonNull(quantita, "quantita");
        this.unitaMisura = Objects.requireNonNull(unitaMisura, "unitaMisura");
    }

    public int riga() { return riga; }
    public RiferimentoSchedulazione schedulazione() { return schedulazione; }
    public String materiale() { return materiale; }
    public String descrizione() { return descrizione; }
    public BigDecimal quantita() { return quantita; }
    public String unitaMisura() { return unitaMisura; }
    public Optional<EsitoImballo> imballo() { return Optional.ofNullable(imballo); }
    public Optional<StimaCarico> stima() { return Optional.ofNullable(stima); }
    public Optional<String> freightUnitUuid() { return Optional.ofNullable(freightUnitUuid); }
    public List<PartitaBpm> partite() { return partite; }

    public void aggiornaQuantita(BigDecimal nuovaQuantita) {
        this.quantita = Objects.requireNonNull(nuovaQuantita, "quantita");
        this.stima = null; // va ricalcolata
    }

    public void impostaImballo(EsitoImballo esito, StimaCarico stima) {
        this.imballo = Objects.requireNonNull(esito, "esito");
        this.stima = stima;
    }

    public void collegaFreightUnit(String uuid) {
        this.freightUnitUuid = uuid;
    }

    /** Vero se l'imballo non e' stato risolto: la riga blocca il Viaggio. */
    public boolean inErrore() {
        return imballo == null || imballo instanceof EsitoImballo.Mancante;
    }

    /** Quantita' coperta dalle partite assegnate. */
    public BigDecimal quantitaInPartite() {
        return partite.stream().map(PartitaBpm::quantita).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
