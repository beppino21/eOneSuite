package it.eone.carico.core.servizi;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.ConsegnaDiPosizione;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Controllo di allineamento tra il Viaggio e SAP (11/12): SAP e' il sistema dei documenti, e se qualcuno ci lavora
 * fuori dal flusso (una consegna da VL01N, una posizione rifiutata o ridotta in VA02) il Viaggio non deve andare
 * avanti su dati che non valgono piu'.
 *
 * <p>Per ogni riga di BPM senza consegna del flusso si controlla che la schedulazione sia ancora aperta in SAP per
 * almeno la quantita' del BPM, e che sulla posizione d'ordine non ci siano consegne fuori dal flusso ancora aperte
 * (senza uscita merci: impegnano le partite, di qualunque data) o create dal giorno del Viaggio in poi. Le consegne
 * chiuse e piu' vecchie del Viaggio sono storia, non un'anomalia di questo Viaggio.</p>
 *
 * <p>Le anomalie bloccano i passaggi in avanti (disponibile, inizio carico, carico manuale, spedizione); restano
 * liberi quelli che servono a rimettere a posto: togliere la riga, retrocedere, riaprire, annullare.</p>
 */
public class AllineamentoSap {

    /** Una riga del Viaggio non piu' allineata con SAP. */
    public record Anomalia(Long idBpm, int riga, RiferimentoSchedulazione schedulazione, String testo) {
    }

    /** Passaggio rifiutato perche' il Viaggio non e' allineato: porta le anomalie, la pagina le mostra sulle righe. */
    public static class ViaggioNonAllineato extends TransizioneNonAmmessa {
        private final transient List<Anomalia> anomalie;

        public ViaggioNonAllineato(String messaggio, List<Anomalia> anomalie) {
            super(messaggio);
            this.anomalie = List.copyOf(anomalie);
        }

        public List<Anomalia> anomalie() {
            return anomalie;
        }
    }

    private final ViaggioRepository viaggi;
    private final ConnettoreSap sap;

    public AllineamentoSap(ViaggioRepository viaggi, ConnettoreSap sap) {
        this.viaggi = Objects.requireNonNull(viaggi);
        this.sap = Objects.requireNonNull(sap);
    }

    /** Anomalie del Viaggio; vuoto se e' tutto allineato o se il connettore non sa fare il controllo. */
    public List<Anomalia> verifica(Viaggio v) {
        if (v.stato() == StatoCarico.SPEDITO) {
            return List.of();
        }
        List<RigaBpm> righe = new ArrayList<>();
        Map<RigaBpm, Bpm> bpmDellaRiga = new LinkedHashMap<>();
        for (Bpm b : v.bpm()) {
            if (b.consegna().isPresent()) {
                continue;   // gia' consegnato dal flusso: SAP e' andato avanti per conto nostro
            }
            for (RigaBpm r : b.righe()) {
                righe.add(r);
                bpmDellaRiga.put(r, b);
            }
        }
        if (righe.isEmpty()) {
            return List.of();
        }
        List<RiferimentoSchedulazione> rif = righe.stream().map(RigaBpm::schedulazione).toList();
        Map<RiferimentoSchedulazione, BigDecimal> aperte = sap.quantitaAncoraAperte(rif);
        if (aperte == null) {
            return List.of();
        }

        // consegne sulle stesse posizioni, create fuori dal flusso da quando esiste il Viaggio
        LocalDate dal = v.creatoIl().orElse(LocalDate.now());
        List<ConsegnaDiPosizione> consegne = sap.consegneDellePosizioni(rif);
        Set<String> delFlusso = consegne.isEmpty() ? Set.of()
                : viaggi.consegneDelFlusso(v.societa(), consegne.stream().map(ConsegnaDiPosizione::consegna).distinct().toList());
        Map<String, List<String>> fuoriFlusso = new LinkedHashMap<>();
        for (ConsegnaDiPosizione c : consegne) {
            // del flusso: nostra. Chiusa (uscita merci) e piu' vecchia del Viaggio: storia. Una consegna aperta invece
            // impegna le partite qualunque sia la sua data (12/12: una prova del 4/12 teneva ferma TEST004).
            boolean storia = c.uscitaMerciRegistrata() && c.creataIl() != null && c.creataIl().isBefore(dal);
            if (delFlusso.contains(c.consegna()) || storia) {
                continue;
            }
            fuoriFlusso.computeIfAbsent(posizione(c.ordine(), c.posizione()), k -> new ArrayList<>())
                    .add(c.consegna() + (c.uscitaMerciRegistrata() ? "" : " (aperta)"));
        }

        List<Anomalia> out = new ArrayList<>();
        Set<String> posizioniSegnalate = new HashSet<>();
        for (RigaBpm r : righe) {
            RiferimentoSchedulazione s = r.schedulazione();
            List<String> testi = new ArrayList<>();
            BigDecimal aperta = aperte.get(s);
            if (aperta == null) {
                testi.add("Ordine " + s.ordine() + " non trovato in SAP");
            } else if (aperta.signum() <= 0) {
                testi.add("Schedulazione non piu' aperta in SAP (consegnata, rifiutata o cancellata)");
            } else if (r.quantita() != null && aperta.compareTo(r.quantita()) < 0) {
                testi.add("In SAP restano da consegnare " + kg(aperta) + " invece di " + kg(r.quantita()));
            }
            String pos = posizione(s.ordine(), s.posizione());
            List<String> estranee = fuoriFlusso.get(pos);
            if (estranee != null && posizioniSegnalate.add(pos)) {
                testi.add((estranee.size() == 1 ? "Consegna " : "Consegne ") + String.join(", ", estranee)
                        + " creata in SAP fuori dal flusso");
            }
            if (!testi.isEmpty()) {
                out.add(new Anomalia(bpmDellaRiga.get(r).id().orElse(null), r.riga(), s, String.join("; ", testi)));
            }
        }
        return out;
    }

    /** Rifiuta il passaggio se il Viaggio non e' allineato con SAP. */
    public void richiediAllineato(Viaggio v, String passaggio) {
        List<Anomalia> anomalie = verifica(v);
        if (!anomalie.isEmpty()) {
            throw new ViaggioNonAllineato(messaggio(v, anomalie, passaggio), anomalie);
        }
    }

    /** "Viaggio 15 non allineato con SAP, impossibile <passaggio>: 637/10/1 Consegna ... (togliere le righe ...)". */
    public static String messaggio(Viaggio v, List<Anomalia> anomalie, String passaggio) {
        StringBuilder sb = new StringBuilder("Viaggio ").append(v.id().map(String::valueOf).orElse(""))
                .append(" non allineato con SAP, impossibile ").append(passaggio).append(": ");
        List<String> righe = new ArrayList<>();
        for (Anomalia a : anomalie) {
            RiferimentoSchedulazione s = a.schedulazione();
            righe.add(s.ordine() + "/" + s.posizione() + "/" + s.schedulazione() + " " + a.testo());
        }
        return sb.append(String.join(" | ", righe)).append(". Togliere le righe dal Viaggio (o annullarlo)").toString();
    }

    private static String posizione(String ordine, String posizione) {
        return zeri(ordine) + "/" + zeri(posizione);
    }

    private static String zeri(String s) {
        String t = s == null ? "" : s.trim();
        return t.chars().allMatch(Character::isDigit) && !t.isEmpty() ? t.replaceFirst("^0+(?=.)", "") : t;
    }

    private static String kg(BigDecimal q) {
        return q.stripTrailingZeros().toPlainString();
    }
}
