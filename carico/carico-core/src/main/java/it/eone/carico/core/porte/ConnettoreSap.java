package it.eone.carico.core.porte;

import it.eone.carico.core.modello.RiferimentoSchedulazione;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Adattatore verso il sistema ERP (oggi S/4HANA Cloud Public Edition; domani anche sistemi on-premise).
 * Il nucleo ragiona con questi tipi e non vede mai OData, RFC o nomi di campo SAP.
 */
public interface ConnettoreSap {

    /** Schedulazione d'ordine di vendita aperta, candidata al carico. */
    record SchedulazioneAperta(
            RiferimentoSchedulazione riferimento,
            String committente,
            String destinatario,
            String materiale,
            String descrizione,
            BigDecimal quantitaOrdinata,
            BigDecimal quantitaConfermata,
            String unitaMisura,
            LocalDate dataConsegna,
            String tipoOrdine) {
    }

    /** Filtro per il cruscotto di composizione. Campi null = nessun filtro. */
    record FiltroSchedulazioni(String societa, String destinatario, LocalDate dataDa, LocalDate dataA,
                               String materiale) {
    }

    /** Stock su ordine cliente (stock E) per partita. */
    record StockPartita(RiferimentoSchedulazione riferimento, String materiale, String partita,
                        BigDecimal quantita, String unitaMisura) {
    }

    /** Riga della consegna da creare: schedulazione + partite con quantita'. */
    record RigaConsegna(RiferimentoSchedulazione riferimento, List<QuantitaPartita> partite) {
    }

    record QuantitaPartita(String partita, BigDecimal quantita, BigDecimal pesoLordoKg) {
    }

    List<SchedulazioneAperta> schedulazioniAperte(FiltroSchedulazioni filtro);

    /** Stock E dell'ordine/posizione, per partita. */
    List<StockPartita> stockSuOrdine(String ordine, String posizione);

    /** Porta la data della schedulazione alla data indicata (ex VA02 manuale). */
    void spostaDataSchedulazione(RiferimentoSchedulazione riferimento, LocalDate nuovaData);

    /** Crea la consegna in uscita con riferimento agli ordini; restituisce il numero consegna. */
    String creaConsegna(List<RigaConsegna> righe);

    /** Registra l'uscita merci della consegna. */
    void registraUscitaMerci(String consegna);
}
