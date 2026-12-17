package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.OrdineTrasporto;
import it.eone.carico.core.modello.OrdineTrasporto.Esito;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.Fermata;
import it.eone.carico.core.porte.ConnettoreSap.UnitaTrasporto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Ordine di trasporto (freight order di SAP TM) del Viaggio, creato a mano dalla pagina del Viaggio dopo le consegne
 * (decisioni del 15/12):
 * <ul>
 *   <li>nel FO vanno solo le tappe la cui consegna ha l'unita' di trasporto (FU); le altre si segnalano, non bloccano;</li>
 *   <li>l'uscita merci e' indipendente: il FO si crea prima o dopo, ma non deve restare dimenticato (lista "FO da
 *       creare");</li>
 *   <li>il vettore del Viaggio deve avere in SAP il ruolo Carrier (CRM010): se no si blocca, e' anagrafica da sistemare.</li>
 * </ul>
 * <p>Passi (provati in Postman il 14-15/12): FU delle consegne, creazione del FO (salvato subito sul Viaggio),
 * vettore + organizzazione/gruppo acquisti + riferimento, assegnazione delle FU nell'ordine delle tappe, controllo della
 * sequenza delle fermate (per ora solo segnalata se diversa). Se un passo fallisce si ripreme il pulsante e si riparte dal FO gia' salvato: un FO orfano in
 * SAP e' il rischio da evitare.</p>
 */
public class OrdineTrasportoService {

    /** Parametri TM del cliente, dal file di configurazione. */
    public record Parametri(String tipo, String organizzazioneAcquisti, String gruppoAcquisti, String responsabile,
                            String gruppoVeicoli, String paeseTarga) {
        /** Senza responsabile: il FO si crea, ma SAP non determina le spese di trasporto (funzionali, 15/12). */
        public Parametri(String tipo, String organizzazioneAcquisti, String gruppoAcquisti) {
            this(tipo, organizzazioneAcquisti, gruppoAcquisti, null, null, null);
        }

        public Parametri(String tipo, String organizzazioneAcquisti, String gruppoAcquisti, String responsabile) {
            this(tipo, organizzazioneAcquisti, gruppoAcquisti, responsabile, null, null);
        }

        public boolean completi() {
            return pieno(tipo) && pieno(organizzazioneAcquisti) && pieno(gruppoAcquisti);
        }
    }

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;
    private volatile Parametri parametri = new Parametri(null, null, null);
    /** Mezzo TM dell'anagrafica mezzi per (societa', codice mezzo): il tipo di veicolo da scrivere sul FO. */
    private volatile java.util.function.BiFunction<String, String, Optional<String>> mezzoTm = (s, c) -> Optional.empty();

    public void usaMezzi(java.util.function.BiFunction<String, String, Optional<String>> mezzoTm) {
        this.mezzoTm = mezzoTm == null ? (s, c) -> Optional.empty() : mezzoTm;
    }

    public OrdineTrasportoService(ViaggioRepository viaggi, ConnettoreSap sap) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
    }

    public void usaParametri(Parametri p) {
        this.parametri = p == null ? new Parametri(null, null, null) : p;
    }

    /** Gli ordini di trasporto si possono creare: connettore capace e parametri TM nel file. */
    public boolean attivo() {
        return sap.conOrdiniTrasporto() && parametri.completi();
    }

    /** Perche' il pulsante e' spento (vuoto = si puo' premere). Controlli locali, senza chiamare SAP. */
    public Optional<String> impedimento(Viaggio v) {
        if (!attivo()) {
            return Optional.of("Ordini di trasporto non configurati (carico.tm.* nel file di configurazione)");
        }
        if (v.bpm().isEmpty() || v.bpm().stream().anyMatch(b -> b.consegna().isEmpty())) {
            return Optional.of("Prima si creano le consegne di tutte le tappe");
        }
        if (v.vettore().map(String::isBlank).orElse(true)) {
            return Optional.of("Indicare il vettore del Viaggio");
        }
        if (v.ordineTrasporto().map(o -> o.esito() != Esito.IN_CORSO).orElse(false)) {
            return Optional.of("Ordine di trasporto gia' creato: " + v.ordineTrasporto().get().descrizione());
        }
        return Optional.empty();
    }

    /**
     * Crea (o riprende) l'ordine di trasporto del Viaggio e lo salva sul Viaggio dopo ogni passo che conta.
     *
     * @return il Viaggio aggiornato; l'esito e la nota sono in {@link Viaggio#ordineTrasporto()}
     */
    public Viaggio crea(String societa, long idViaggio) {
        Viaggio v = trova(societa, idViaggio);
        impedimento(v).ifPresent(m -> {
            throw new TransizioneNonAmmessa(m);
        });
        String vettore = v.vettore().orElseThrow().trim();
        sap.fornitoriCarrier(Set.of(vettore)).ifPresent(carrier -> {
            if (carrier.stream().noneMatch(c -> senzaZeri(c).equals(senzaZeri(vettore)))) {
                throw new TransizioneNonAmmessa("Il vettore " + vettore + " non ha in SAP il ruolo Carrier (CRM010): "
                        + "sistemare l'anagrafica del business partner, poi riprovare");
            }
        });

        // 1. unita' di trasporto, tappa per tappa (le tappe sono i BPM nell'ordine del Viaggio)
        Map<Bpm, List<UnitaTrasporto>> perTappa = new LinkedHashMap<>();
        List<Integer> senzaUnita = new ArrayList<>();
        int n = 0;
        for (Bpm b : v.bpm()) {
            n++;
            List<UnitaTrasporto> u = sap.unitaDiTrasporto(b.consegna().get());
            if (u.isEmpty()) {
                senzaUnita.add(n);
            } else {
                perTappa.put(b, u);
            }
        }
        if (perTappa.isEmpty()) {
            v.impostaOrdineTrasporto(new OrdineTrasporto(null, null, Esito.NON_PREVISTO,
                    "nessuna consegna ha l'unita' di trasporto (condizione di spedizione non rilevante per TM)"));
            viaggi.salva(v);
            return v;
        }

        // 2. il FO: creato una volta sola, e salvato subito (se poi qualcosa fallisce, si riprende da qui)
        OrdineTrasporto ot = v.ordineTrasporto().filter(OrdineTrasporto::esisteInSap).orElse(null);
        if (ot == null) {
            ConnettoreSap.OrdineTrasportoSap creato = sap.creaOrdineTrasporto(parametri.tipo());
            ot = new OrdineTrasporto(creato.numero(), creato.uuid(), Esito.IN_CORSO, null);
            v.impostaOrdineTrasporto(ot);
            viaggi.salva(v);
        }

        // 3. vettore, acquisti di trasporto, riferimento al Viaggio: solo il numero. "VIAGGIO 101" (11 caratteri)
        //    mandava in dump il servizio (CONVT_DATA_LOSS, 15/12): il campo del riferimento e' corto
        sap.completaOrdineTrasporto(ot.uuid(), vettore, parametri.organizzazioneAcquisti(), parametri.gruppoAcquisti(),
                String.valueOf(idViaggio), pieno(parametri.responsabile()) ? parametri.responsabile().trim() : null);

        // 3b. veicolo (16/12): tipo generico dal "Mezzo TM" del mezzo del Viaggio, targa dai dati camion. Non blocca:
        //     un veicolo non scritto finisce nella nota, il FO resta valido.
        List<String> note = new ArrayList<>();
        String tipoVeicolo = v.mezzo().flatMap(m -> mezzoTm.apply(v.societa(), m.codice())).filter(OrdineTrasportoService::pieno)
                .orElse(null);
        if (tipoVeicolo != null && !pieno(parametri.gruppoVeicoli())) {
            // SAP vuole tipo e gruppo insieme (RAP_TM_TOR/039, FO 6600000366, 16/12)
            note.add("tipo di veicolo " + tipoVeicolo + " non scritto: manca il gruppo (carico.tm.gruppoVeicoli)");
            tipoVeicolo = null;
        }
        String targa = v.datiCamion() == null ? null : v.datiCamion().targa();
        if (tipoVeicolo == null && v.mezzo().isPresent()) {
            note.add("mezzo " + v.mezzo().get().codice() + " senza \"Mezzo TM\" in anagrafica: tipo di veicolo non scritto");
        }
        if (tipoVeicolo != null || pieno(targa)) {
            try {
                // paese: quello della targa sul Viaggio; se vuoto il predefinito del file; se vuoto anche quello IT
                String paese = v.datiCamion() != null && pieno(v.datiCamion().paeseTarga()) ? v.datiCamion().paeseTarga()
                        : pieno(parametri.paeseTarga()) ? parametri.paeseTarga().trim() : "IT";
                sap.impostaVeicolo(ot.uuid(), tipoVeicolo == null ? null : parametri.gruppoVeicoli().trim(), tipoVeicolo, targa, paese);
            } catch (RuntimeException e) {
                note.add("veicolo non scritto sul FO (" + e.getMessage() + ")");
            }
        }

        // 4. unita' di trasporto, nell'ordine delle tappe, saltando quelle gia' assegnate (ripresa)
        Set<String> gia = sap.unitaAssegnate(ot.uuid());
        List<String> daAssegnare = new ArrayList<>();
        perTappa.values().forEach(l -> l.stream().map(UnitaTrasporto::uuid).filter(u -> !gia.contains(u))
                .forEach(daAssegnare::add));
        if (!daAssegnare.isEmpty()) {
            sap.assegnaUnita(ot.uuid(), daAssegnare);
        }

        // 5. sequenza delle fermate come le tappe del Viaggio
        if (!pieno(parametri.responsabile())) {
            note.add("responsabile non configurato (carico.tm.responsabile): SAP non determina le spese di trasporto");
        }
        if (!senzaUnita.isEmpty()) {
            note.add((senzaUnita.size() == 1 ? "tappa " : "tappe ") + String.join(", ",
                    senzaUnita.stream().map(String::valueOf).toList()) + " senza unita' di trasporto: fuori dal FO,"
                    + " costi incompleti");
        }
        // la correzione automatica (ChangeLocationSequence) arrivera' dopo la prova in Postman: per ora si segnala
        List<String> attese = destinatariInOrdine(perTappa.keySet());
        if (!sequenzaRispettata(sap.fermate(ot.uuid()), attese)) {
            note.add("sequenza delle fermate nel FO diversa da quella del Viaggio: correggerla in SAP");
        }

        Esito esito = senzaUnita.isEmpty() ? Esito.COMPLETO : Esito.PARZIALE;
        v.impostaOrdineTrasporto(new OrdineTrasporto(ot.numero(), ot.uuid(), esito,
                note.isEmpty() ? null : String.join("; ", note)));
        viaggi.salva(v);
        return v;
    }

    /**
     * Annulla l'ordine di trasporto in SAP e lo toglie dal Viaggio (cambio di vettore, Viaggio riaperto). Un
     * "non previsto" si toglie e basta: ripremendo "Crea" si rivaluta.
     */
    public Viaggio annulla(String societa, long idViaggio) {
        Viaggio v = trova(societa, idViaggio);
        OrdineTrasporto ot = v.ordineTrasporto().orElseThrow(
                () -> new TransizioneNonAmmessa("Il Viaggio non ha un ordine di trasporto"));
        if (ot.esisteInSap()) {
            sap.annullaOrdineTrasporto(ot.uuid());
        }
        v.impostaOrdineTrasporto(null);
        viaggi.salva(v);
        return v;
    }

    /** Viaggi con consegne e FO da creare o incompleto: la lista di controllo dell'ufficio. */
    public List<Viaggio> daCreare(String societa) {
        return viaggi.conOrdineTrasportoDaCreare(societa);
    }

    // ------------------------------------------------------------------ sequenza

    /** Destinatari delle tappe nel FO, nell'ordine del Viaggio, senza ripetere quelli consecutivi uguali. */
    static List<String> destinatariInOrdine(java.util.Collection<Bpm> tappe) {
        List<String> out = new ArrayList<>();
        for (Bpm b : tappe) {
            String d = senzaZeri(b.destinatario());
            if (out.isEmpty() || !out.get(out.size() - 1).equals(d)) {
                out.add(d);
            }
        }
        return out;
    }

    /** Le fermate di scarico, nell'ordine di SAP, seguono i destinatari attesi. */
    static boolean sequenzaRispettata(List<Fermata> fermate, List<String> attese) {
        List<String> scarichi = new ArrayList<>();
        for (Fermata f : fermate.stream().sorted(java.util.Comparator.comparingInt(Fermata::posizione)).toList()) {
            if (f.scarico()) {
                String l = senzaZeri(f.localita());
                if (scarichi.isEmpty() || !scarichi.get(scarichi.size() - 1).equals(l)) {
                    scarichi.add(l);
                }
            }
        }
        return scarichi.equals(attese);
    }

    private Viaggio trova(String societa, long idViaggio) {
        return viaggi.trova(societa, idViaggio)
                .orElseThrow(() -> new TransizioneNonAmmessa("Viaggio " + idViaggio + " non trovato"));
    }

    private static String senzaZeri(String s) {
        if (s == null) return "";
        String t = s.trim().replaceFirst("^0+(?=.)", "");
        return t;
    }

    private static boolean pieno(String s) {
        return s != null && !s.isBlank();
    }
}
