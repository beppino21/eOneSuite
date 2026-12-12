package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.AnagraficaMezzo;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.persistenza.MezziRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Gestione dell'anagrafica dei mezzi (12/12): controlli e scelta del mezzo per il Viaggio. */
public class MezziService {

    private final MezziRepository mezzi;

    public MezziService(MezziRepository mezzi) {
        this.mezzi = Objects.requireNonNull(mezzi);
    }

    public List<AnagraficaMezzo> elenco(String societa) {
        return mezzi.elenco(societa);
    }

    /** Solo quelli attivi: la scelta del mezzo nel Viaggio. */
    public List<AnagraficaMezzo> attivi(String societa) {
        return mezzi.elenco(societa).stream().filter(AnagraficaMezzo::attivo).toList();
    }

    public Optional<AnagraficaMezzo> trova(String societa, String codice) {
        return codice == null || codice.isBlank() ? Optional.empty() : mezzi.trova(societa, codice.trim());
    }

    /** Controlla e salva (inserisce o aggiorna). Il codice si scrive in maiuscolo, senza spazi ai lati. */
    public AnagraficaMezzo salva(String societa, AnagraficaMezzo m) {
        String codice = m.codice() == null ? "" : m.codice().trim().toUpperCase(java.util.Locale.ROOT);
        if (codice.isEmpty()) {
            throw new TransizioneNonAmmessa("Indicare il codice del mezzo");
        }
        if (codice.length() > 20) {
            throw new TransizioneNonAmmessa("Codice del mezzo troppo lungo (al massimo 20 caratteri)");
        }
        if (m.portataKg().signum() <= 0) {
            throw new TransizioneNonAmmessa("La portata deve essere maggiore di zero");
        }
        if (m.postiPallet() < 0) {
            throw new TransizioneNonAmmessa("I posti pallet non possono essere negativi");
        }
        if (m.volumeM3() != null && m.volumeM3().signum() <= 0) {
            throw new TransizioneNonAmmessa("Il volume, se indicato, deve essere maggiore di zero");
        }
        String descrizione = vuotoNull(m.descrizione());
        if (descrizione != null && descrizione.length() > 80) {
            throw new TransizioneNonAmmessa("Descrizione troppo lunga (al massimo 80 caratteri)");
        }
        String tm = vuotoNull(m.mezzoTm());
        if (tm != null && tm.length() > 20) {
            throw new TransizioneNonAmmessa("Mezzo di TM troppo lungo (al massimo 20 caratteri)");
        }
        AnagraficaMezzo pulito = new AnagraficaMezzo(codice, descrizione, m.portataKg(), m.postiPallet(), m.volumeM3(),
                tm, m.attivo());
        mezzi.salva(societa, pulito);
        return pulito;
    }

    public boolean elimina(String societa, String codice) {
        return mezzi.elimina(societa, codice);
    }

    private static String vuotoNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Nessuna anagrafica (installazioni senza la tabella): elenco vuoto, salvataggio rifiutato. */
    public static MezziService nessuno() {
        return new MezziService(new MezziRepository() {
            @Override public List<AnagraficaMezzo> elenco(String s) { return List.of(); }
            @Override public Optional<AnagraficaMezzo> trova(String s, String c) { return Optional.empty(); }
            @Override public void salva(String s, AnagraficaMezzo m) {
                throw new UnsupportedOperationException("Anagrafica mezzi non attiva in questa installazione");
            }
            @Override public boolean elimina(String s, String c) { return false; }
        });
    }

}
