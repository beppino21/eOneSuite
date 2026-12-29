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

    /**
     * Una schedulazione richiesta della posizione, per il dettaglio in sola lettura (23/12).
     *
     * @param consegnata la parte gia' consegnata (il consegnato della posizione si scala dalle schedulazioni piu' vecchie)
     */
    record DettaglioSchedulazione(String numero, LocalDate data, BigDecimal richiesta, BigDecimal consegnata,
                                  BigDecimal aperta) {
    }

    /**
     * Posizione d'ordine di vendita aperta, candidata al carico (fino al 22/12 una singola schedulazione: il nome e'
     * rimasto). Il riferimento ha schedulazione {@link RiferimentoSchedulazione#POSIZIONE}.
     *
     * @param quantitaOrdinata   quantita' richiesta della posizione (somma delle schedulazioni)
     * @param quantitaConfermata quantita' ancora da consegnare della posizione; se zero si usa {@code quantitaOrdinata}
     * @param dataConsegna       data dell'<b>ultima</b> schedulazione aperta: la posizione e' completa (23/12)
     * @param zona               zona di trasporto del destinatario (da chiarire con il cliente: puo' essere null)
     * @param ordineCliente      numero d'ordine del cliente (riferimento d'acquisto)
     * @param pesoLordoSapKg     peso lordo dall'anagrafica SAP, per la quantita' da caricare; null se non in kg
     * @param blocco             perche' SAP non consegnera' (blocco di consegna, credito non approvato); null se libero
     */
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
            String tipoOrdine,
            String stabilimento,
            String puntoSpedizione,
            String itinerario,
            String zona,
            String condizioneSpedizione,
            String ordineCliente,
            BigDecimal pesoLordoSapKg,
            String blocco,
            LocalDate dataPrima,
            List<DettaglioSchedulazione> dettaglio,
            BigDecimal quantitaConfermataSap) {

        public SchedulazioneAperta {
            dettaglio = dettaglio == null ? List.of() : List.copyOf(dettaglio);
            if (dataPrima == null) dataPrima = dataConsegna;
        }

        /** Senza dettaglio delle schedulazioni (connettori finti, dati storici): una sola data. */
        public SchedulazioneAperta(RiferimentoSchedulazione riferimento, String committente, String destinatario,
                                   String materiale, String descrizione, BigDecimal quantitaOrdinata,
                                   BigDecimal quantitaConfermata, String unitaMisura, LocalDate dataConsegna,
                                   String tipoOrdine, String stabilimento, String puntoSpedizione, String itinerario,
                                   String zona, String condizioneSpedizione, String ordineCliente,
                                   BigDecimal pesoLordoSapKg, String blocco) {
            this(riferimento, committente, destinatario, materiale, descrizione, quantitaOrdinata, quantitaConfermata,
                    unitaMisura, dataConsegna, tipoOrdine, stabilimento, puntoSpedizione, itinerario, zona,
                    condizioneSpedizione, ordineCliente, pesoLordoSapKg, blocco, dataConsegna, List.of(), null);
        }

        /** Vero se la posizione ha piu' schedulazioni aperte con date diverse. */
        public boolean piuDate() {
            return dataPrima != null && dataConsegna != null && !dataPrima.equals(dataConsegna);
        }

        /**
         * Quanto SAP ha confermato meno di quello che resta da caricare (23/12); zero se la conferma copre o se il
         * connettore non la conosce. La consegna via API non va oltre la quantita' confermata: va saputo prima.
         */
        public BigDecimal nonConfermataSap() {
            if (quantitaConfermataSap == null) return BigDecimal.ZERO;
            BigDecimal d = quantitaDaCaricare().subtract(quantitaConfermataSap);
            return d.signum() > 0 ? d : BigDecimal.ZERO;
        }

        /** Vero se SAP rifiuterebbe la consegna: l'ordine si sblocca in SAP prima di caricarlo. */
        public boolean bloccata() {
            return blocco != null && !blocco.isBlank();
        }

        /**
         * Quantita' gia' consegnata della schedulazione (18/12): quella richiesta meno quella che resta da caricare.
         * Zero se la schedulazione e' ancora intera. Serve a riconoscere i residui delle consegne parziali.
         */
        public BigDecimal giaConsegnata() {
            if (quantitaOrdinata == null) return BigDecimal.ZERO;
            BigDecimal d = quantitaOrdinata.subtract(quantitaDaCaricare());
            return d.signum() > 0 ? d : BigDecimal.ZERO;
        }

        /** Quantita' che il BPM prende per questa schedulazione. */
        public BigDecimal quantitaDaCaricare() {
            return quantitaConfermata != null && quantitaConfermata.signum() > 0 ? quantitaConfermata : quantitaOrdinata;
        }
    }

    /** Filtro del cruscotto di approntamento. Campi null = nessun filtro. */
    record FiltroSchedulazioni(String societa, String stabilimento, String puntoSpedizione,
                               LocalDate dataDa, LocalDate dataA, String committente, String destinatario,
                               String itinerario, String zona) {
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

    /**
     * Gruppo merci dei materiali (anagrafica del materiale), per cercare le regole imballo per famiglia (S20). Chiave:
     * codice del materiale come passato; i materiali che SAP non conosce mancano. Di base nessuno.
     */
    default java.util.Map<String, String> gruppiMerci(java.util.Collection<String> materiali) {
        return java.util.Map.of();
    }

    /**
     * La posizione d'ordine con le sue schedulazioni (dettaglio in sola lettura, 23/12), anche se gia' consegnata del
     * tutto. Vuoto se l'ordine o la posizione non ci sono, o se il connettore non lo sa leggere.
     */
    default java.util.Optional<SchedulazioneAperta> posizione(RiferimentoSchedulazione posizione) {
        return java.util.Optional.empty();
    }

    /**
     * Quanto resta da consegnare in SAP di ciascuna posizione (schedulazione {@link RiferimentoSchedulazione#POSIZIONE})
     * o schedulazione, letto dagli ordini qualunque sia il loro stato
     * (anche consegnati del tutto). Una schedulazione non piu' aperta (consegnata, rifiutata, ridotta a zero) vale 0;
     * una schedulazione di un ordine non trovato manca dalla mappa. Null: il connettore non sa fare il controllo
     * (allora il controllo di allineamento non si fa).
     */
    default java.util.Map<RiferimentoSchedulazione, BigDecimal> quantitaAncoraAperte(
            java.util.Collection<RiferimentoSchedulazione> schedulazioni) {
        return null;
    }

    /**
     * Dati del cliente su una posizione d'ordine, per le etichette: suo ordine d'acquisto, suo codice materiale e il
     * codice con cui il cliente conosce noi come fornitore ("nostro conto presso il cliente", KNVV-EIKTO di R/3).
     */
    record DatiClientePosizione(String ordineCliente, String codiceMaterialeCliente, String nostroCodicePressoCliente,
                                String ufficioVendite, String gruppoMerci) {
        public DatiClientePosizione(String ordineCliente, String codiceMaterialeCliente) {
            this(ordineCliente, codiceMaterialeCliente, "");
        }

        public DatiClientePosizione(String ordineCliente, String codiceMaterialeCliente, String nostroCodicePressoCliente) {
            this(ordineCliente, codiceMaterialeCliente, nostroCodicePressoCliente, "", "");
        }
    }

    /**
     * Ordine d'acquisto del cliente (testata) e codice materiale del cliente (posizione) per le posizioni date, con
     * ufficio vendite (testata, {@code SalesOffice}) e gruppo merci (posizione, {@code MaterialGroup}) per il
     * programma compatto (23/12);
     * chiave ordine + "/" + posizione come arrivano. Di base nessuno: le etichette li lasciano vuoti.
     */
    default java.util.Map<String, DatiClientePosizione> datiClienteDellePosizioni(java.util.Collection<RiferimentoSchedulazione> posizioni) {
        return java.util.Map.of();
    }

    /** Un fornitore di SAP (per abilitarlo come vettore). */
    record Fornitore(String codice, String nome) {
    }

    /** Fornitore per codice; vuoto se non esiste. Di base nessuno. */
    default java.util.Optional<Fornitore> fornitore(String codice) {
        return java.util.Optional.empty();
    }

    /**
     * Fornitori, tra quelli indicati, che in SAP hanno il ruolo di vettore del Transportation Management (Carrier,
     * CRM010): solo loro possono essere il vettore di un ordine di trasporto. Vuoto se il dato non si puo' leggere
     * (di base, o SAP non raggiungibile): "non so", diverso da "nessuno".
     */
    default java.util.Optional<java.util.Set<String>> fornitoriCarrier(java.util.Collection<String> fornitori) {
        return java.util.Optional.empty();
    }

    /**
     * Tutti i fornitori che in SAP hanno il ruolo Carrier (CRM010), con il nome (18/12): la base per importare i
     * vettori. Di base nessuno.
     */
    default List<Fornitore> fornitoriConRuoloCarrier() {
        return List.of();
    }

    /** Fornitori il cui codice e' il testo o il cui nome lo contiene (al massimo 50). Di base nessuno. */
    default List<Fornitore> cercaFornitori(String testo) {
        return List.of();
    }

    /** Indirizzo di un destinatario merci (anagrafica del business partner). */
    record IndirizzoSpedizione(String destinatario, String nome, String via, String cap, String citta, String provincia,
                               String paese) {
        /** "Via Roma 1, 42015 Correggio (RE) IT" */
        public String testo() {
            StringBuilder sb = new StringBuilder();
            if (via != null && !via.isBlank()) sb.append(via.trim());
            String luogo = ((cap == null ? "" : cap.trim()) + " " + (citta == null ? "" : citta.trim())).trim();
            if (!luogo.isEmpty()) sb.append(sb.length() > 0 ? ", " : "").append(luogo);
            if (provincia != null && !provincia.isBlank()) sb.append(" (").append(provincia.trim()).append(")");
            if (paese != null && !paese.isBlank()) sb.append(" ").append(paese.trim());
            return sb.toString();
        }
    }

    /**
     * Indirizzi dei destinatari merci, dall'anagrafica del business partner (non un indirizzo scritto a mano
     * sull'ordine). Di base nessuno: la pagina mostra solo il codice.
     */
    default java.util.Map<String, IndirizzoSpedizione> indirizzi(java.util.Collection<String> destinatari) {
        return java.util.Map.of();
    }

    /**
     * Data di consegna richiesta delle schedulazioni (per la richiesta di trasporto, 15/12). Mancano quelle che SAP non
     * restituisce. Di base nessuna: la richiesta stampa "da confermare".
     */
    default java.util.Map<it.eone.carico.core.modello.RiferimentoSchedulazione, java.time.LocalDate> dateConsegna(
            java.util.Collection<it.eone.carico.core.modello.RiferimentoSchedulazione> schedulazioni) {
        return java.util.Map.of();
    }

    /** Una consegna di SAP che si riferisce a una posizione d'ordine. Data di creazione null se SAP non la da'. */
    record ConsegnaDiPosizione(String consegna, String ordine, String posizione, LocalDate creataIl,
                               boolean uscitaMerciRegistrata) {
        /** Senza lo stato dell'uscita merci: si considera aperta. */
        public ConsegnaDiPosizione(String consegna, String ordine, String posizione, LocalDate creataIl) {
            this(consegna, ordine, posizione, creataIl, false);
        }
    }

    /**
     * Consegne esistenti in SAP per le posizioni d'ordine date (ordine + "/" + posizione), create da chiunque:
     * il chiamante toglie quelle del flusso. Di base nessuna (controllo non disponibile).
     */
    default List<ConsegnaDiPosizione> consegneDellePosizioni(java.util.Collection<RiferimentoSchedulazione> posizioni) {
        return List.of();
    }

    /** Stock E dell'ordine/posizione, per partita. */
    List<StockPartita> stockSuOrdine(String ordine, String posizione);

    /**
     * Stock E di piu' posizioni d'ordine (chiave: ordine + "/" + posizione). Di base una lettura per posizione;
     * il connettore S/4 le raggruppa in poche richieste.
     */
    default java.util.Map<String, List<StockPartita>> stockSuOrdini(java.util.Collection<RiferimentoSchedulazione> posizioni) {
        java.util.Map<String, List<StockPartita>> out = new java.util.HashMap<>();
        for (RiferimentoSchedulazione p : posizioni) {
            out.computeIfAbsent(p.ordine() + "/" + p.posizione(), k -> stockSuOrdine(p.ordine(), p.posizione()));
        }
        return out;
    }

    /**
     * Stock libero utilizzabile del materiale nello stabilimento (non su ordine cliente).
     * Serve all'ufficio spedizioni: la sovraproduzione svincolata dallo stock E finisce qui.
     */
    BigDecimal stockLibero(String materiale, String stabilimento);

    /** Stock libero di piu' materiali dello stesso stabilimento. Di base uno per volta; il connettore S/4 raggruppa. */
    default java.util.Map<String, BigDecimal> stockLiberoMateriali(java.util.Collection<String> materiali, String stabilimento) {
        java.util.Map<String, BigDecimal> out = new java.util.HashMap<>();
        for (String m : materiali) {
            out.computeIfAbsent(m, k -> stockLibero(k, stabilimento));
        }
        return out;
    }

    /** Porta la data della schedulazione alla data indicata (ex VA02 manuale). */
    void spostaDataSchedulazione(RiferimentoSchedulazione riferimento, LocalDate nuovaData);

    /**
     * Quantita' di ciascuna posizione d'ordine nella consegna (chiave "ordine/posizione", senza zeri), per il
     * confronto con quanto chiesto (23/12). Di base vuoto: il confronto non si fa.
     */
    default java.util.Map<String, BigDecimal> quantitaInConsegna(String consegna) {
        return java.util.Map.of();
    }

    /** Crea la consegna in uscita con riferimento agli ordini; restituisce il numero consegna. */
    String creaConsegna(List<RigaConsegna> righe);

    /**
     * Condizione di spedizione degli ordini (testata), per ordine come indicato dal chiamante. Decide se la consegna
     * e' rilevante per il trasporto (freight unit, ordine di trasporto). Di base nessuna (non si sa).
     */
    default java.util.Map<String, String> condizioniSpedizione(java.util.Collection<String> ordini) {
        return java.util.Map.of();
    }

    /**
     * Blocchi attuali in testata degli ordini (blocco di consegna, credito non approvato), per ordine come indicato dal
     * chiamante; mancano gli ordini liberi. Il credito cambia nel tempo: si rilegge prima di preparare la merce (16/12).
     * Di base nessuno (non si sa).
     */
    default java.util.Map<String, String> blocchiOrdini(java.util.Collection<String> ordini) {
        return java.util.Map.of();
    }

    /**
     * Dati del trasporto che vanno in SAP con la consegna (14/12): il vettore (fornitore SAP) diventa lo spedizioniere
     * della consegna, la targa il "mezzo di trasporto". Servono al DDT, che si stampa dalla consegna.
     */
    record Trasporto(String vettore, String targa) {
    }

    /**
     * Crea la consegna con i dati del trasporto. Di base ignora il trasporto (connettori che non sanno scriverlo); il
     * connettore S/4 Public scrive il vettore sugli ordini prima della consegna, che lo eredita.
     */
    default String creaConsegna(List<RigaConsegna> righe, Trasporto trasporto) {
        return creaConsegna(righe);
    }

    // ------------------------------------------------------------------ ordine di trasporto (SAP TM, 15/12)

    /** Unita' di trasporto (freight unit) di una consegna: nasce solo se la consegna e' rilevante per TM. */
    record UnitaTrasporto(String numero, String uuid) {
    }

    /** Ordine di trasporto appena creato in SAP. */
    record OrdineTrasportoSap(String numero, String uuid) {
    }

    /**
     * Fermata dell'ordine di trasporto.
     *
     * @param posizione ordine della fermata nel FO (1 = partenza)
     * @param localita  ubicazione TM (per un destinatario: il suo codice, es. "0001000076")
     * @param scarico   true per le fermate di arrivo (categoria I): quelle dei destinatari
     */
    record Fermata(String uuid, int posizione, String localita, boolean scarico) {
    }

    /** Il connettore sa creare ordini di trasporto. Di base no: i metodi qui sotto rifiutano. */
    default boolean conOrdiniTrasporto() {
        return false;
    }

    /** Unita' di trasporto della consegna; vuoto se la consegna non e' rilevante per il trasporto. */
    default List<UnitaTrasporto> unitaDiTrasporto(String consegna) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /** Crea un ordine di trasporto vuoto del tipo indicato (es. SFO2). */
    default OrdineTrasportoSap creaOrdineTrasporto(String tipo) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /**
     * Vettore (fornitore SAP con ruolo Carrier), organizzazione e gruppo acquisti di trasporto e riferimento
     * (il numero del Viaggio: il campo in SAP e' corto) sull'ordine di trasporto. Si puo' ripetere: riscrive gli stessi valori.
     */
    default void completaOrdineTrasporto(String uuidOrdine, String vettore, String organizzazioneAcquisti,
                                         String gruppoAcquisti, String riferimento, String responsabile) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /** UUID delle unita' di trasporto gia' nell'ordine (per riprendere senza assegnarle due volte). */
    default java.util.Set<String> unitaAssegnate(String uuidOrdine) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /** Assegna le unita' di trasporto all'ordine, nell'ordine dato. */
    default void assegnaUnita(String uuidOrdine, List<String> uuidUnita) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /** Fermate dell'ordine di trasporto nella sequenza di SAP. */
    default List<Fermata> fermate(String uuidOrdine) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /**
     * Veicolo sulla posizione veicolo (categoria AVR) dell'ordine di trasporto (16/12): tipo generico di veicolo
     * (gruppo e tipo di equipment, non il camion del vettore), targa e paese di immatricolazione. I valori null o
     * vuoti non si scrivono.
     */
    default void impostaVeicolo(String uuidOrdine, String gruppoEquipment, String tipoEquipment, String targa,
                                String paeseTarga) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /** Annulla l'ordine di trasporto in SAP (le unita' tornano libere). */
    default void annullaOrdineTrasporto(String uuidOrdine) {
        throw new UnsupportedOperationException("Ordini di trasporto non disponibili con questo connettore");
    }

    /** Stato di una consegna in SAP, per allineare il Viaggio a quello che fa il backoffice. */
    enum StatoConsegna {
        /** cancellata (o mai esistita) */
        INESISTENTE,
        /** esiste, uscita merci non registrata */
        USCITA_MERCI_DA_REGISTRARE,
        /** uscita merci registrata */
        USCITA_MERCI_REGISTRATA
    }

    /** Legge lo stato della consegna in SAP. */
    StatoConsegna statoConsegna(String consegna);

    /** Registra l'uscita merci della consegna. */
    void registraUscitaMerci(String consegna);
}
