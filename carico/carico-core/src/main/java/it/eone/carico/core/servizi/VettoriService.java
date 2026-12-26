package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.AnagraficaVettore;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.persistenza.VettoriRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.Fornitore;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Vettori del carico (12/12): si abilitano fornitori che esistono in SAP. Niente anagrafica doppia: il codice e' quello
 * del fornitore SAP (serve anche al Freight Order), il nome si legge da SAP all'abilitazione e su richiesta.
 */
public class VettoriService {

    private final VettoriRepository vettori;
    private final ConnettoreSap sap;

    public VettoriService(VettoriRepository vettori, ConnettoreSap sap) {
        this.vettori = Objects.requireNonNull(vettori);
        this.sap = Objects.requireNonNull(sap);
    }

    public List<AnagraficaVettore> elenco(String societa) {
        return vettori.elenco(societa);
    }

    public List<AnagraficaVettore> attivi(String societa) {
        return vettori.elenco(societa).stream().filter(AnagraficaVettore::attivo).toList();
    }

    public Optional<AnagraficaVettore> trova(String societa, String fornitore) {
        return fornitore == null || fornitore.isBlank() ? Optional.empty() : vettori.trova(societa, fornitore.trim());
    }

    /**
     * Quali dei fornitori hanno in SAP il ruolo Carrier (CRM010), necessario per l'ordine di trasporto. Vuoto se non
     * si sa (SAP non raggiungibile): e' un'informazione, non blocca niente.
     */
    public Optional<java.util.Set<String>> carrier(java.util.Collection<String> fornitori) {
        if (fornitori == null || fornitori.isEmpty()) return Optional.of(java.util.Set.of());
        try {
            return sap.fornitoriCarrier(fornitori);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * Fornitori con il ruolo Carrier in SAP non ancora tra i vettori (18/12): la proposta di importazione. Quelli gia'
     * presenti, anche disattivati, non si ripropongono.
     */
    public List<Fornitore> carrierDaImportare(String societa) {
        java.util.Set<String> gia = new java.util.HashSet<>();
        vettori.elenco(societa).forEach(v -> gia.add(senzaZeri(v.fornitore())));
        return sap.fornitoriConRuoloCarrier().stream().filter(f -> !gia.contains(senzaZeri(f.codice()))).toList();
    }

    /** Abilita come vettori i fornitori indicati, con il nome gia' letto da SAP (niente rilettura uno per uno). */
    public int importa(String societa, List<Fornitore> fornitori) {
        int n = 0;
        for (Fornitore f : fornitori) {
            if (f.codice() == null || f.codice().isBlank()) continue;
            if (vettori.trova(societa, f.codice()).isPresent()) continue;
            vettori.salva(societa, new AnagraficaVettore(f.codice(), taglia(f.nome(), 80), null, true));
            n++;
        }
        return n;
    }

    private static String senzaZeri(String s) {
        String t = s == null ? "" : s.trim();
        String z = t.replaceFirst("^0+(?=.)", "");
        return z;
    }

    /**
     * Fornitori con il ruolo Carrier in SAP (26/12), anche gia' vettori, filtrati per codice o parte del nome (senza
     * testo: tutti). Il filtro e' sul codice senza zeri e sul nome, senza maiuscole.
     */
    public List<Fornitore> cercaCarrier(String testo) {
        String t = testo == null ? "" : testo.trim().toLowerCase(java.util.Locale.ROOT);
        String tz = senzaZeri(t);
        return sap.fornitoriConRuoloCarrier().stream().filter(f -> t.isEmpty()
                || senzaZeri(f.codice()).toLowerCase(java.util.Locale.ROOT).contains(tz)
                || (f.nome() != null && f.nome().toLowerCase(java.util.Locale.ROOT).contains(t))).toList();
    }

    /** Fornitori di SAP per codice o parte del nome, per sceglierli. */
    public List<Fornitore> cercaInSap(String testo) {
        if (testo == null || testo.isBlank()) {
            throw new TransizioneNonAmmessa("Per cercare tra tutti i fornitori scrivere il codice o una parte del nome"
                    + " (sono migliaia); tra i Carrier si puo' cercare anche senza");
        }
        return sap.cercaFornitori(testo.trim());
    }

    /** Abilita come vettore un fornitore di SAP (deve esistere); se c'e' gia' lo riattiva e ne rilegge il nome. */
    public AnagraficaVettore abilita(String societa, String fornitore) {
        String codice = fornitore == null ? "" : fornitore.trim();
        if (codice.isEmpty()) {
            throw new TransizioneNonAmmessa("Indicare il codice del fornitore");
        }
        Fornitore f = sap.fornitore(codice)
                .orElseThrow(() -> new TransizioneNonAmmessa("Fornitore " + codice + " non trovato in SAP"));
        AnagraficaVettore v = vettori.trova(societa, f.codice())
                .map(gia -> gia.con(taglia(f.nome(), 80), gia.nota(), true))
                .orElse(new AnagraficaVettore(f.codice(), taglia(f.nome(), 80), null, true));
        vettori.salva(societa, v);
        return v;
    }

    /** Cambia nota e stato attivo (il nome viene da SAP); la finestra proposta resta com'e'. */
    public AnagraficaVettore aggiorna(String societa, String fornitore, String nota, boolean attivo) {
        AnagraficaVettore v = trova(societa, fornitore)
                .orElseThrow(() -> new TransizioneNonAmmessa("Vettore " + fornitore + " non abilitato"));
        return aggiorna(societa, fornitore, nota, attivo, v.oraCarico(), v.oreFinestra());
    }

    /**
     * Cambia nota, stato attivo e finestra di carico proposta (26/12): ora e ampiezza vuote = quelle del file. Sono
     * proposte: un Viaggio con valori propri tiene i suoi.
     */
    public AnagraficaVettore aggiorna(String societa, String fornitore, String nota, boolean attivo,
                                      java.time.LocalTime oraCarico, Integer oreFinestra) {
        AnagraficaVettore v = trova(societa, fornitore)
                .orElseThrow(() -> new TransizioneNonAmmessa("Vettore " + fornitore + " non abilitato"));
        String n = nota == null || nota.isBlank() ? null : nota.trim();
        if (n != null && n.length() > 120) {
            throw new TransizioneNonAmmessa("Nota troppo lunga (al massimo 120 caratteri)");
        }
        AnagraficaVettore nuovo = new AnagraficaVettore(v.fornitore(), v.nome(), n, attivo, oraCarico, oreFinestra);
        vettori.salva(societa, nuovo);
        return nuovo;
    }

    public boolean elimina(String societa, String fornitore) {
        return vettori.elimina(societa, fornitore);
    }

    private static String taglia(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    /** Nessuna anagrafica (installazioni senza la tabella). */
    public static VettoriService nessuno(ConnettoreSap sap) {
        return new VettoriService(new VettoriRepository() {
            @Override public List<AnagraficaVettore> elenco(String s) { return List.of(); }
            @Override public Optional<AnagraficaVettore> trova(String s, String f) { return Optional.empty(); }
            @Override public void salva(String s, AnagraficaVettore v) {
                throw new UnsupportedOperationException("Anagrafica vettori non attiva in questa installazione");
            }
            @Override public boolean elimina(String s, String f) { return false; }
        }, sap);
    }
}
