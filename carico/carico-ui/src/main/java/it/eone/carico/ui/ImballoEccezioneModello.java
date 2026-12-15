package it.eone.carico.ui;

import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.persistenza.EccezioniImballo;
import it.eone.carico.core.servizi.PreparazioneCaricoService;
import it.eone.carico.core.servizi.RigaCruscotto;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Modello del popup "Imballo della riga" (12/12): cambia l'imballo di una schedulazione, anche dividendola su piu'
 * imballi (collo + bancale, con quantita' per collo e colli per bancale). Le parti partono dall'eccezione gia'
 * salvata o, se non c'e', dall'imballo dell'anagrafica per tutta la quantita'.
 */
public class ImballoEccezioneModello implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Una parte in modifica: testi come li scrive l'utente, controllati al salvataggio. */
    public static class Parte implements Serializable {
        private static final long serialVersionUID = 1L;
        private String collo = "", bancale = "", quantitaPerCollo = "", colliPerBancale = "", quantita = "";

        public String getCollo() { return collo; }
        public void setCollo(String v) { collo = v == null ? "" : v.trim(); }
        public String getBancale() { return bancale; }
        public void setBancale(String v) { bancale = v == null ? "" : v.trim(); }
        public String getQuantitaPerCollo() { return quantitaPerCollo; }
        public void setQuantitaPerCollo(String v) { quantitaPerCollo = v == null ? "" : v.trim(); }
        public String getColliPerBancale() { return colliPerBancale; }
        public void setColliPerBancale(String v) { colliPerBancale = v == null ? "" : v.trim(); }
        public String getQuantita() { return quantita; }
        public void setQuantita(String v) { quantita = v == null ? "" : v.trim(); }
    }

    private final transient PreparazioneCaricoService preparazione;
    private final String societa;
    /** La riga di cui si cambia l'imballo: dal cruscotto o da un Viaggio (15/12). */
    public record RigaImballo(it.eone.carico.core.modello.RiferimentoSchedulazione riferimento, String destinatario,
                              String materiale, String descrizione, BigDecimal quantita, String unitaMisura,
                              EsitoImballo imballo) {
        public static RigaImballo di(RigaCruscotto r) {
            var s = r.schedulazione();
            return new RigaImballo(s.riferimento(), s.destinatario(), s.materiale(), s.descrizione(), r.quantita(),
                    s.unitaMisura(), r.imballo());
        }

        public static RigaImballo di(it.eone.carico.core.modello.Bpm b, it.eone.carico.core.modello.RigaBpm r) {
            return new RigaImballo(r.schedulazione(), b.destinatario(), r.materiale(), r.descrizione(), r.quantita(),
                    r.unitaMisura(), r.imballo().orElse(null));
        }
    }

    private final RigaImballo riga;
    private final List<Parte> parti = new ArrayList<>();
    private final boolean conEccezione;

    public ImballoEccezioneModello(PreparazioneCaricoService preparazione, String societa, RigaCruscotto riga) {
        this(preparazione, societa, RigaImballo.di(riga));
    }

    public ImballoEccezioneModello(PreparazioneCaricoService preparazione, String societa, RigaImballo riga) {
        this.preparazione = Objects.requireNonNull(preparazione);
        this.societa = Objects.requireNonNull(societa);
        this.riga = Objects.requireNonNull(riga);
        preparazione.motivoImballoBloccato(societa, riga.riferimento()).ifPresent(m -> {
            throw new it.eone.carico.core.modello.TransizioneNonAmmessa(m);
        });
        Optional<EccezioniImballo.Eccezione> salvata = preparazione.eccezioni().trova(societa, riga.riferimento());
        conEccezione = salvata.isPresent();
        if (salvata.isPresent()) {
            for (EccezioniImballo.Parte p : salvata.get().parti()) {
                Parte x = new Parte();
                x.setCollo(p.collo());
                x.setBancale(p.bancale());
                x.setQuantitaPerCollo(testo(p.quantitaPerCollo()));
                x.setColliPerBancale(String.valueOf(p.colliPerBancale()));
                x.setQuantita(testo(p.quantita()));
                parti.add(x);
            }
        } else {
            Parte x = new Parte();
            if (riga.imballo() instanceof EsitoImballo.Risolto r) {
                Imballo i = r.imballo();
                x.setCollo(i.collo() != null ? i.collo() : i.codice());
                x.setBancale(i.tipoPallet());
                x.setQuantitaPerCollo(testo(i.quantitaPerImballo()));
                x.setColliPerBancale(String.valueOf(i.imballiPerPallet()));
            }
            x.setQuantita(testo(riga.quantita()));
            parti.add(x);
        }
    }

    public RigaImballo riga() { return riga; }

    /** "Ordine 637/10/1 – A62915 1120 FT 662 – 900 KG" per il titolo del popup. */
    public String titolo() {
        var r = riga.riferimento();
        return "Ordine " + r.ordine() + "/" + r.posizione() + "/" + r.schedulazione() + " – " + riga.materiale()
                + (riga.descrizione() == null ? "" : " " + riga.descrizione()) + " – " + Formati.kg(riga.quantita())
                + " " + riga.unitaMisura();
    }
    public List<Parte> parti() { return parti; }
    public boolean conEccezione() { return conEccezione; }
    public List<String> colli() { return preparazione.colli(); }
    public List<String> bancali() { return preparazione.bancali(); }

    /** Nuova parte con la quantita' che manca alla somma (e collo e bancale della prima, da cambiare). */
    public void aggiungiParte() {
        Parte x = new Parte();
        if (!parti.isEmpty()) {
            Parte prima = parti.get(0);
            x.setCollo(prima.getCollo());
            x.setBancale(prima.getBancale());
            x.setQuantitaPerCollo(prima.getQuantitaPerCollo());
            x.setColliPerBancale(prima.getColliPerBancale());
        }
        BigDecimal resto = riga.quantita().subtract(sommaParti());
        x.setQuantita(resto.signum() > 0 ? testo(resto) : "");
        parti.add(x);
    }

    public void togliParte(Parte p) {
        if (parti.size() > 1) {
            parti.remove(p);
        }
    }

    /** "Assegnati 1.500 su 2.000" per la riga di riepilogo del popup. */
    public String quadratura() {
        BigDecimal somma = sommaParti();
        BigDecimal resto = riga.quantita().subtract(somma);
        return "Assegnati " + Formati.kg(somma) + " su " + Formati.kg(riga.quantita()) + " " + riga.unitaMisura()
                + (resto.signum() == 0 ? "" : resto.signum() > 0 ? " (mancano " + Formati.kg(resto) + ")"
                : " (troppi " + Formati.kg(resto.negate()) + ")");
    }

    /** Salva l'eccezione e restituisce il nuovo imballo con la sua stima. Errori: TransizioneNonAmmessa con il motivo. */
    public Esito salva(String utente) {
        List<EccezioniImballo.Parte> lista = new ArrayList<>();
        int n = 0;
        for (Parte p : parti) {
            n++;
            lista.add(new EccezioniImballo.Parte(p.getCollo(), p.getBancale(),
                    numero(p.getQuantitaPerCollo(), "Parte " + n + ": quantita' per collo"),
                    numero(p.getColliPerBancale(), "Parte " + n + ": colli per bancale").intValue(),
                    numero(p.getQuantita(), "Parte " + n + ": quantita'")));
        }
        EsitoImballo e = preparazione.impostaEccezione(societa, riga.riferimento(),
                riga.quantita(), lista, utente);
        return new Esito(e, preparazione.stima(e, riga.quantita()));
    }

    /** Torna all'imballo dell'anagrafica. */
    public Esito eliminaEccezione() {
        preparazione.eliminaEccezione(societa, riga.riferimento());
        EsitoImballo e = preparazione.imballo(societa, riga.destinatario(), riga.materiale());
        return new Esito(e, preparazione.stima(e, riga.quantita()));
    }

    /** Nuovo imballo della riga con pesi e pallet. */
    public record Esito(EsitoImballo imballo, Optional<it.eone.carico.core.modello.StimaCarico> stima) {
    }

    private BigDecimal sommaParti() {
        BigDecimal s = BigDecimal.ZERO;
        for (Parte p : parti) {
            try {
                if (!p.getQuantita().isEmpty()) s = s.add(leggi(p.getQuantita()));
            } catch (NumberFormatException e) {
                // la quadratura conta solo i numeri validi; il salvataggio dira' quale non lo e'
            }
        }
        return s;
    }

    private static BigDecimal numero(String testo, String campo) {
        if (testo == null || testo.isBlank()) {
            throw new TransizioneNonAmmessa(campo + " mancante");
        }
        try {
            return leggi(testo);
        } catch (NumberFormatException e) {
            throw new TransizioneNonAmmessa(campo + " non e' un numero: " + testo);
        }
    }

    /** Accetta "1.200,5", "1200,5" e "1200.5". */
    static BigDecimal leggi(String testo) {
        String t = testo.trim().replace(" ", "");
        if (t.contains(",")) {
            t = t.replace(".", "").replace(',', '.');
        } else if (t.chars().filter(c -> c == '.').count() > 1 || t.matches("\\d{1,3}(\\.\\d{3})+")) {
            t = t.replace(".", "");
        }
        return new BigDecimal(t);
    }

    private static String testo(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }
}
