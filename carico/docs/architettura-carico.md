# eOneSuite – Preparazione carico: architettura del modulo

2 dicembre 2026 · Giuseppe (e-One)

## Decisione e perimetro

Ricostruiamo la "Preparazione carico" come applicazione custom esterna, integrata con S/4HANA Cloud Public
Edition via API. Lo stack è Jakarta EE + CaptainCasa + PostgreSQL. La prima installazione è Lamplast;
l'architettura è pensata per diventare un modulo di eOneSuite, riusabile anche nel verticale ceramico.

Motivi della scelta, verificati sul sistema Lamplast (release 2608):

- TM costruisce le Freight Unit con le unità di misura del materiale (MARM). Non può leggere gli imballi
  specifici per Cliente + Materiale.
- Nessuna BAdI di Custom Logic sull'ordine di vendita permette di modificare peso lordo, peso netto o volume
  della posizione.
- Il flusso BPM di R/3 non ha un equivalente standard. Comprende la composizione del carico, gli stati 0–7,
  le partite e il dialogo con FCS.

Principio guida: si costruisce per Lamplast, ma ciò che è specifico del cliente sta dietro interfacce
(adattatori). Il nucleo non chiama mai direttamente la tabella imballi Lamplast o FCS.

### Flusso (deciso il 4 dicembre 2026)

1. **Cruscotto delle schedulazioni:** l'operatore estrae le righe da consegnare e le aggrega in un Viaggio con
   i criteri che valuta lui stesso nel cruscotto.
2. **Viaggio e BPM:** al Viaggio si associano il tipo di mezzo da chiamare e lo spedizioniere previsto. Il BPM
   guida l'approntamento fino al carico del camion, sempre con imballi e pesi corretti; le eccezioni di imballo
   della singola riga si gestiscono qui.
3. **A carico concluso:** si crea la **consegna** in SAP con quantità, partite e pesi effettivi (peso lordo
   scritto sulle posizioni). La FU nasce **dalla consegna**, non più dall'ordine di vendita, e ne riprende il
   peso. Poi l'app crea **il Freight Order del camion**, con vettore e riferimento del Viaggio, e gli assegna
   le FU delle consegne del Viaggio (S10). SAP torna al giro standard (consegna, DDT, uscita merci, costi del
   vettore).

TM non pianifica: mezzo e vettore li sceglie l'operatore nel BPM. TM serve per il **calcolo dei costi e del
tragitto** e per la liquidazione al vettore. Il trasporto varrà anche per le consegne di
**trasferimento** e di **conto lavoro**: il cliente le considera prioritarie, ma dipendono da modifiche
organizzative ancora da concordare (tempi previsti: mesi). Per ora il modulo copre le **vendite**.

## Gestione per posizione d'ordine (23/12)

> Questa sezione prevale su quanto scritto più sotto a proposito di "riga = schedulazione": le sezioni storiche
> restano per il percorso delle decisioni.

Alla dimostrazione del 22/12 Lamplast ha chiarito che le posizioni si trattano **a livello di posizione**: le
schedulazioni sono le date del piano di produzione, non unità di spedizione. Decisioni P1–P9 nel documento di
progetto *Carico – Gestione per posizione* (Claude Projects, Suite e-One).

**Comportamento SAP verificato sul tenant di test (2608, posizione 709/10, 23/12)** – da ripetere a ogni upgrade
con la collezione Postman *Prova_posizione_schedulazioni_future*:

| Prova | Esito |
|---|---|
| POST `A_OutbDeliveryHeader` con la posizione e una quantità pari all'aperto | Consegna dell'intera posizione, **schedulazioni future comprese** |
| Quantità inferiore (500 su 2000) | Consegna di 500: la quantità indicata è rispettata |
| Quantità superiore (3000 su 2000) | Consegna di 2000: SAP **taglia all'aperto in silenzio**, senza errore |
| VL01N sulla stessa posizione | Prende solo le schedulazioni scadute alla data di selezione: comportamento diverso dall'API |
| Quantità aperta non confermata dalla disponibilità | Da verificare |

**Come lavora il modulo:**

- **Unità di lavoro = posizione.** Il connettore restituisce una voce per posizione: quantità = somma delle
  schedulazioni richieste, aperto = quanto resta dopo il consegnato, data = **ultima schedulazione aperta** (la
  prima si mostra accanto: "prima → ultima"). I filtri di data del cruscotto si applicano all'ultima.
- **Nessuna modifica di schema** (resta la 0.8): nel database e nel modello la riga punta a
  `RiferimentoSchedulazione` con schedulazione `'0'` (`RiferimentoSchedulazione.posizione(o, p)`), la stessa
  convenzione già usata per lo stock E. Si legge "709/10". Dati di prova azzerati con `carico_reset_dati.sql`.
- **Dettaglio schedulazioni** in sola lettura (clic sulla data nel cruscotto, sulla riga nel Viaggio): data,
  richiesta, consegnata, aperta e copertura con lo stock E della posizione, prima le date più vicine.
- **Colori** come prima, per posizione: verde coperta, arancio in parte, rosso scoperta. La parte non confermata
  da SAP (`ConfdOrderQtyByMatlAvailCheck`) resta residuo da consegnare e si segnala sulla colonna Kg.
- **Prelievo solo a posizione completa** (P5): già garantito da `MacchinaStati.avviaPreparazione`. Una spedizione
  parziale la decide il backoffice dividendo la posizione in SAP; l'allineamento con SAP del Viaggio segnala la
  quantità ridotta.
- **Caricato oltre l'ordine** (P8): la chiusura del camion (pagina e API del magazzino) si ferma se per una posizione
  si è caricato più di quanto resta aperto in SAP, con il messaggio "Adeguare in SAP la quantità dell'ordine…".
  Se SAP non risponde il controllo non blocca. La tolleranza la stanno chiarendo i funzionali con il cliente.
- **Consegne fuori flusso nel cruscotto** (24/12): se su una posizione c'è una consegna **aperta** (senza uscita
  merci) che nessun BPM del modulo ha creato, la cella Ordine/pos è viola chiaro con il numero della consegna nel
  tooltip, in testata compare il conteggio e la riga non si seleziona; "Componi Viaggio" la rifiuta. Le consegne
  chiuse non si segnalano (la loro quantità è già tolta dall'aperto). Casella "Solo fuori flusso" per trovarle.
  Se SAP non risponde il controllo si salta: lo ripete l'allineamento del Viaggio.
- **Dopo la consegna** si confronta il messo in consegna da SAP (principale + sottoposizioni di partita) con il
  caricato: le differenze compaiono negli avvisi della spedizione.

### Vettori: ricerca e finestra di carico proposta (26/12)

- **Ricerca in testata** della pagina Vettori: un campo "Codice o parte del nome" e due pulsanti. "Cerca tra i
  Carrier" elenca i fornitori con ruolo Carrier (CRM010) in SAP, anche già vettori (segnati), filtrati sul testo se
  c'è. "Cerca tra tutti i fornitori" include i trasporti non contrattualizzati (senza ruolo Carrier): il testo è
  obbligatorio, perché i fornitori sono migliaia, e SAP restituisce i primi 50. Un vettore senza Carrier si usa nei
  Viaggi ma non nell'ordine di trasporto.
- **Finestra proposta per vettore** (schema 0.9, `vettore.ora_carico`, `ore_finestra`): ora e ampiezza che un
  Viaggio prende quando non ha valori propri. Catena, campo per campo: valore del Viaggio → valore del vettore
  principale → file (`carico.trasporto.oraCarico`, `ampiezzaFinestraOre`) → 2 ore. Il Viaggio editato tiene i suoi;
  cambiando vettore, un Viaggio non editato segue il nuovo vettore. Scegliendo il vettore nella testata del Viaggio,
  ora e ampiezza si riempiono con la sua proposta (le sue, altrimenti quelle del file) dove sono vuote o ancora
  uguali alla proposta del vettore di prima; un valore scritto a mano resta. Nell'elenco dei vettori le due colonne
  mostrano in grigio i valori del file quando il vettore non ne ha.
- **Vettore 2 (subappalto)** tolto dalla pagina del Viaggio (26/12): resta nel database e nei Viaggi che lo hanno. Il
  subappalto, se capita, si scrive nelle note per il vettore.
- Pulsanti delle tappe: "Inizio prelievo" e "Fine prelievo" (gli stati restano "2 Prelievo iniziato" e "3 Prelievo
  terminato").

### Programma spedizione: completo e compatto (23/12)

- **Selezione dei Viaggi** (entrambe le stampe): data di carico del Viaggio tra "dal" e "al" compresi, esclusi gli
  spediti e i Viaggi senza data; ordine per data, ora di carico (vuota = ora predefinita del file) e numero. Le date
  delle posizioni non c'entrano.
- **Stampa compatta** (bottone "Stampa compatta" accanto a "Stampa programma", nella pagina Programma spedizione e
  in Gestione Viaggi): una tabella sola sul modello del foglio Lamplast, fino alla colonna Famiglia. Una riga per
  posizione; con più partite la posizione e sotto una riga per partita (lotto, linea, quantità). Viaggi a sfondo
  alterno (zebrato).
- **Colonne:** numero del Viaggio, ordine, posizione, committente (codice e nome), località, provincia (`Region` del destinatario: per
  l'Italia la provincia, per l'estero di solito vuota) e paese del destinatario, ordine d'acquisto del cliente,
  ufficio vendite (`SalesOffice` dell'ordine, 001/002), materiale, descrizione, quantità, UM, lotto, linea (terzo
  carattere del lotto), imballo e pallet come nel buono, data e ora di carico, nome del vettore, famiglia (primo
  carattere del gruppo merci, `MaterialGroup` della posizione).
- Fuori: le righe senza ordine (trasferimenti, materie prime) e le colonne dopo Famiglia.

## Architettura

```
                 ┌──────────────────────────── Cruscotti CaptainCasa (ufficio spedizioni)
                 │
                 ▼
 ┌───────────────────────────────────────────────┐
 │  NUCLEO  (carico-core)                   │
 │  Viaggio → BPM → righe → partite / colli      │
 │  macchina a stati, stima, saturazione,        │
 │  servizi, persistenza PostgreSQL              │
 └──┬─────────┬──────────┬──────────┬─────────┬──┘
    │         │          │          │         │      interfacce (porte)
    ▼         ▼          ▼          ▼         ▼
 Risolutore Regole di  Magazzino  Connettore Stampe
 imballi    compati-   (REST)     SAP
            bilità
    │         │          │          │
    ▼         ▼          ▼          ▼
 tabella    regole     FCS RFID   S/4HANA Cloud PE (OData)
 imballi    cliente               consegna con pesi effettivi
 cliente                              │  (dentro SAP)
                                      ▼
                                  FU da consegna ──► Freight Order del Viaggio (creato dall'app) → costi in TM
```

Il nucleo gestisce Viaggi, BPM, stati e cruscotto e parla solo con gli adattatori. Per un nuovo cliente o un
altro sistema SAP si sostituisce un adattatore, non il nucleo. Verso TM l'app fa solo tre cose: crea il
Freight Order del Viaggio, gli assegna le FU nate dalle consegne, imposta vettore e mezzo. I pesi non li scrive
mai in TM: arrivano dalle consegne.

## Struttura del codice

Il prodotto vive nel monorepo eonesuite, accanto a eWF. Segue le stesse convenzioni:

- il pom della radice è solo un aggregatore;
- ogni modulo è autonomo e dichiara le sue versioni;
- `release 21`.

```
eonesuite/
   platform/
      eone-connect                it.eone.connect                    (scheduler, Json, JsonWriter, ...)
      eone-connector-s4public     it.eone.connector.s4public         (S4System: collegamento, CSRF, ETag, esiti)
   carico/
      docs/                       questo documento
      carico-core                 it.eone.carico.core                (modello, porte, regole, servizi, persistenza)
      carico-connector-s4public   it.eone.carico.connector.s4public  (ConnettoreSapPe)
      carico-wms-rest             it.eone.carico.wms                 (servlet REST per il magazzino)
   ewf/ ...

C:\cc_eone\lamplast-carico        it.eone.lamplast.carico            (progetto CLIENTE, fuori da eonesuite)
   RisolutoreImballiLamplast (ZIMBAL_1/2/3), RegoleLamplast, ConfigurazioneLamplast, ModuloCaricoLamplast, AvvioLamplast
   docs/riferimenti             manuale BPM R/3, tracciati ZFCS, verbali
```

La webapp Lamplast è un war CaptainCasa Jakarta, creato dal toolset come `ewfserver`, che dipende da
`lamplast-carico`.

| `groupId` | Contenuto |
|---|---|
| `it.eone.carico` | prodotto, riusabile |
| `it.eone.lamplast` | personalizzazione del cliente |

Il collegamento a S/4 passa da `platform/eone-connector-s4public` (R11), comune a tutti i moduli; `ewf-s4cloud` lo adottera' in un passo pianificato. I job del carico useranno lo scheduler di `eone-connect`.

## Modello dati (PostgreSQL, schema `carico_core`)

Il modello ha quattro livelli:

- il Viaggio è il camion;
- il BPM è la parte del carico destinata a un destinatario;
- la riga è la schedulazione d'ordine;
- il collo è il bancale.

Le tabelle di testata (viaggio, BPM, registro) portano la colonna `societa` fin dal primo rilascio, anche con un solo cliente; righe, partite e colli la ereditano dal padre.

Schema, utenti e script seguono R08 e R10, come in eWF:

| Script (in `carico-core/src/main/resources/db/postgres`) | Chi lo esegue | Quando |
|---|---|---|
| `carico_roles.sql` | superutente, con le password passate come variabili psql | una volta per database: crea `carico_owner`, `carico_app` e lo schema vuoto |
| `carico_schema_vX.Y.sql` | `carico_owner` | database nuovo |
| `carico_migrate_A_to_B.sql` | `carico_owner` | database esistente, una versione alla volta |
| `carico_grants_app.sql` | `carico_owner` | dopo lo schema e dopo ogni migrazione (rieseguibile) |

`carico_grants_app.sql` segue la forma di `ewf_grants_app.sql`: transazione unica, `REVOKE ALL` iniziale, poi lettura di tutto e scrittura solo di ciò che l'applicazione scrive davvero. `carico_app` non cancella viaggi, non modifica il registro, non cambia società del Viaggio né Viaggio del BPM (UPDATE solo su colonne elencate); righe e colli li cancella e reinserisce, le partite cadono in cascata. Gli script vanno eseguiti con `psql` (usano `\gexec` e variabili).

| Entità | Ex R/3 | Chiave | Dati principali |
|---|---|---|---|
| Viaggio | (nuovo: groupage) | id_viaggio | Data carico, vettore, vettore 2, automezzo, targa, targa rimorchio, container, sigilli, VGM, stato carico 4–7 |
| BPM | ZFCS_BPMK | id_bpm | Viaggio, committente, destinatario, stato A/B/C, stato preparazione 0–3, note, errori |
| Riga BPM | ZFCS_BPMP | id_bpm, riga | OdV, posizione, schedulazione, materiale, quantità, imballo risolto, pallet stimati, peso lordo stimato |
| Partita | ZFCS_BPMN | id_bpm, riga, partita | Quantità per partita, disponibilità stock E |
| Collo | (da FCS) | id_viaggio, id_collo | Riga, partita, tag RFID, peso effettivo, posizione di magazzino |
| Imballo | Tabella custom cliente | societa, materiale, cliente (opzionale) | Tipo imballo, quantità per imballo, imballi per pallet, tara |

Peso stimato e peso effettivo restano due dati distinti:

- il **peso stimato** viene dagli imballi, in pianificazione. Serve alla composizione del carico e al costo stimato;
- il **peso effettivo** viene dai colli FCS, al carico. Serve a consegna, DDT e costo effettivo.

## Imballi: anagrafica comune nella webapp standard (28/12, S20)

La webapp standard non ha piu' imballi vuoti: li prende dall'anagrafica comune della piattaforma
(`platform/eone-anagrafiche`, schema `eone_anagrafiche`), condivisa con il futuro modulo Vendite. Il modello e il
perche' sono in `Imballi_Anagrafica_comune.md` (documento di progetto); qui solo il collegamento al carico.

- **Adattatore** `RisolutoreImballiStandard` (carico-core), implementa la porta `RisolutoreImballi`: chiede
  all'anagrafica la regola per societa', cliente, materiale e gruppo merci, nell'ordine cliente+materiale →
  materiale → cliente+gruppo merci → gruppo merci. Nessun ripiego: senza regola la riga e' "Imballo non definito".
- **Gruppo merci** dall'ERP: `ConnettoreSap.gruppiMerci(materiali)`, su S/4 Public da `API_PRODUCT_SRV`
  (`A_Product`, `ProductGroup`), letto a blocchi. L'adattatore lo tiene 30 minuti; il cruscotto lo prepara per
  tutti i materiali prima di calcolare le righe (`preparaImballi`). Se l'ERP non risponde si usa l'ultimo valore
  noto e, senza, le sole regole per materiale.
- **Imballo** risultante: codice = collo + supporto, quantita' per collo, colli per supporto, tare. Una regola
  senza supporto da' **colli sfusi**: zero pallet, lordo = netto + tara dei colli.
- **Pagina "Imballi"** (`ImballiUI`, logica in `ImballiModello`): regole, colli e supporti con filtro e scheda,
  "Prova la risoluzione" (dice quale regola vince e perche', con il gruppo merci letto dall'ERP) e l'elenco delle
  regole attive che oggi non risolvono. La voce di menu compare solo se la webapp registra l'anagrafica
  (`CaricoUi.installaImballi`, lo fa `AvvioCaricoWeb`): in Lamplast no, gli imballi restano ZIMBAL_3.
- **Importazione da Excel**: non ancora; e' il passo successivo.

## Stati

Gli stati di preparazione riprendono quelli di R/3, divisi tra BPM e Viaggio: ogni destinatario si prepara
per conto suo, ma si carica un camion. Come in R/3 si può tornare indietro fino allo stato 3, mai oltre.

| Stato | Livello | Significato | Chi lo imposta |
|---|---|---|---|
| A / B / C | BPM | Composizione: A nuovo senza posizioni, B aperto con posizioni, C confermato (righe bloccate) | Utente spedizioni |
| 0 | BPM | Quantità o partite non complete in stock E | Sistema (verifica stock) |
| 1 | BPM | Quantità e partite complete: preparazione possibile | Sistema (verifica stock) |
| 2 | BPM | BPM da preparare: avviato il prelievo (R/3: "2.Preparare il prelievo") | Utente spedizioni |
| 3 | BPM | Prelievo effettuato | Utente spedizioni |
| 4 | Viaggio | Disponibile per il carico: tutti i BPM allo stato 3 | Sistema |
| 5 | Viaggio | Carico in corso | FCS (inizio carico), oppure l'ufficio con il carico manuale |
| 6 | Viaggio | Camion chiuso: colli e pesi registrati (pesati da FCS o dichiarati) | FCS (fine carico) o ufficio |
| 7 | Viaggio | Consegne create e uscita merci registrata | App (API `spedizione` di FCS o pulsante dell'ufficio) |

Un BPM senza imballo risolto resta in errore e blocca il passaggio del suo Viaggio allo stato 4.

Significati di A/B/C e dello stato 2 presi dal `Manuale_cruscotti_BPM_V3` il 7/12. In R/3 gli stati 4–7 stanno
sul BPM (il BPM è anche il camion: targa, vettore, sigilli nella sua testata, `ZFCS_BPMK`); qui stanno sul
Viaggio, perché un camion porta più BPM. In R/3 il 7 è "Chiusura BPM (completo)", impostato a mano per togliere
il BPM dalla lista; qui lo imposta l'app dopo l'uscita merci.

## Gestione Viaggi (prima versione il 7/12)

Codice: `GestioneViaggiService` nel nucleo (8 test), `ViaggiModello` e `ViaggioModello` in `carico-ui` (4 test)
con le pagine `/carico/Viaggi.xml` e `/carico/Viaggio.xml`, voce "Gestione Viaggi" nel menu di `carico-web`.
Cosa fa la prima versione: elenco con filtri (date di carico, destinatario, vettore, anche spediti), righe
coperte, kg, pallet, lordo, saturazione, avvisi; dettaglio con testata del trasporto modificabile fino al carico
in corso, BPM con copertura a tre livelli (completo, parziale, scoperto) e righe; azioni secondo lo stato
(conferma C e ritorno a B, preparare il prelievo 1→2, prelievo effettuato 2→3, retrocedere, togliere una riga,
disponibile per il carico, riaprire, annullare il Viaggio con conferma al secondo clic). All'apertura del
dettaglio lo stock E si rilegge e la regola di copertura si riapplica alle righe dei BPM non in preparazione:
**una partita proposta per riga**, non più tutto lo stock E della posizione. L'annullamento richiede il permesso
DELETE su `viaggio` (`carico_grants_app.sql` da rieseguire).

Non ancora: spostare righe tra Viaggi, aggiungere righe dal dettaglio (si compone dal cruscotto), stampe BPM ed
etichette pallet, vettore letto da SAP come business partner (oggi si scrive il codice), spedizioniere nello
schema.

### Proposta iniziale

Corrisponde al cruscotto 2 di R/3 (`ZFCS_BPM2`), portato al livello Viaggio. Il cruscotto di approntamento
corrisponde al cruscotto 1 (`ZFCS_BPM1`), con i BPM creati in automatico per committente e destinatario invece
che a mano.

- **Lista dei Viaggi**: filtri per data di carico, stato, vettore, destinatario; per riga stato, BPM, kg, pallet,
  lordo stimato e saturazione rispetto al mezzo, errori (imballi mancanti, righe scoperte, quantità diverse).
- **Dettaglio del Viaggio**: testata del trasporto (i campi della testata BPM di R/3: vettore, vettore 2,
  spedizioniere, automezzo, targa, rimorchio, container, sigilli, data di carico; colli e pesi effettivi da
  FCS); i BPM con stato e righe; per riga partita, quantità ordinata, confermata, da partita, caricata.
- **Azioni secondo lo stato**: composizione (aggiungi o togli righe, sposta tra Viaggi, annulla Viaggio) fino a
  B; conferma C; "Preparare il prelievo" 1 → 2; "Prelievo effettuato" 2 → 3; retrocessione fino allo stato 1
  come in R/3, mai oltre il 3; stampe BPM ed etichette pallet; dal 5 in poi comanda il magazzino.

Risposte di Giuseppe (7/12):
- **vettore/spedizioniere**: lo sceglie l'ufficio spedizioni nell'app; passa poi alla FO;
- **spedizioniere e peso VGM**: uno per Viaggio (da aggiungere allo schema con una migrazione);
- **incoterms**: possono differire tra destinatari dello stesso groupage, e anche tra due ordini dello stesso
  destinatario: restano sui documenti, non in testata Viaggio. Tema da riprendere con il cliente;
- **stato C**: il problema in R/3 era dichiarare "coperta" una riga entrata in un Viaggio prima che lo fosse;
  la copertura cambia solo con i versamenti successivi. Proposta: al posto della conferma, una copertura del BPM
  a tre livelli (scoperto / parziale / completo) ricalcolata a ogni lettura dello stock; oggi gli stati 0/1
  ne danno solo due. Da decidere se la conferma (righe bloccate) resta come passo a sé.

## Adattatori

Ogni punto in cui un cliente differisce da un altro è un'interfaccia Java del nucleo (`it.eone.carico.core.porte`).
Per Lamplast basta una sola implementazione per interfaccia; il verticale ceramico aggiungerà le sue.

| Interfaccia | Responsabilità | Implementazione Lamplast | Esigenza ceramica prevista |
|---|---|---|---|
| Risolutore imballi (`RisolutoreImballi`) | Da riga d'ordine a imballo, pallet e peso stimato | Tabella custom: Cliente + Materiale, poi solo Materiale. Nessun ripiego su MARM: senza imballo la riga va in errore | m² → scatole → pallet, peso per formato e spessore |
| Calcolo saturazione (`CalcoloSaturazione`) | Peso e pallet residui del Viaggio rispetto al mezzo | Peso lordo e numero pallet | Saturazione a peso, pallet misti |
| Regole di compatibilità (`RegoleCompatibilita`) | Cosa può stare nello stesso BPM o Viaggio | Un destinatario per BPM | Tono e calibro coerenti, sequenza di scarico |
| Magazzino (`carico-wms-rest`) | Prelievo, carico, colli e pesi effettivi | FCS con RFID, endpoint REST JSON | Barcode o conferma manuale |
| Connettore SAP (`ConnettoreSap`) | Ordini, stock, consegne, uscita merci | API OData di S/4HANA Cloud Public Edition | Anche RFC/OData per sistemi on-premise |
| Stampe (`Stampe`) | Etichette pallet, BPM, documenti di carico | PDF dall'app, layout Lamplast | Layout del cliente |

## Integrazione SAP

Tutte le chiamate passano dal connettore SAP. Le API marcate "Verificata" sono state provate sul tenant
Lamplast; le altre vanno provate prima dello sviluppo.

| Passo | API | Stato |
|---|---|---|
| Schedulazioni aperte | `API_SALES_ORDER_SRV` (v2), oppure CDS custom esposta | Da provare |
| Imballi | CDS custom sulla tabella imballi | Esistente |
| Stock E per partita | `API_MATERIAL_STOCK_SRV`, entità `A_MatlStkInAcctMod` (SAP_COM_0164), filtro su `SDDocument`/`SDDocumentItem`/`InventorySpecialStockType eq 'E'` | Verificato 6/12 |
| Data schedulazione a oggi | `API_SALES_ORDER_SRV`, PATCH (un solo ordine per change set) | Da provare |
| Consegna da OdV, batch split, uscita merci | `API_OUTBOUND_DELIVERY_SRV_0002` (SAP_COM_0106) | Verificato 6/12 (V4, consegna 80000305) |
| Peso effettivo sulla consegna | PATCH di `ItemGrossWeight` su `A_OutbDeliveryItem` (posizione o sottoposizione della partita), con ETag | **Verificata** (4/12/2026) |
| Pallet sulla consegna | Imballaggio in HU con materiale d'imballo del bancale | Da provare |
| Consegne di trasferimento e di conto lavoro | Da individuare | Da provare |
| Movimenti non da OdV | `API_MATERIAL_DOCUMENT_SRV` (SAP_COM_0108) | In uso in fcs-wms-bridge |
| Freight Unit della consegna (lettura) | `api_freightunit` (SAP_COM_0908), filtro `TranspBaseDocument eq '<consegna>'`, tipo documento base `73` | **Verificata**: una FU per consegna, peso della consegna |
| Freight Order del Viaggio | `api_freightorder` (SAP_COM_0905): `CreateFreightOrder`, PATCH di `CarrierUUID` e `TranspOrdPartnerReference`, `AssignFreightUnit`, `CalculateTransportationCharges` | **Verificata** (FO 6600000305). La PATCH delle righe prodotto resta rifiutata (`RAP_TM_TOR/008`) |
| Targa e tipo di mezzo | PATCH della riga veicolo (TRUC, riga locale) del FO | Da provare |

Regole tecniche già emerse, oggi implementate nel connettore comune `eone-connector-s4public`:

- **ETag:** ogni PATCH e ogni azione richiede `If-Match` con l'ETag dell'ultima lettura. Su 412 si rilegge
  e si riprova una volta.
- **CSRF:** il token si richiede con `X-CSRF-Token: Fetch` alla radice del servizio prima di POST e PATCH,
  mantenendo i cookie di sessione.
- **Ricerca FU:** filtro `TranspBaseDocument eq '625' and TranspBaseDocumentType eq '114'`, con il numero
  d'ordine senza zeri iniziali. Le righe prodotto hanno `TranspOrdItemCategory eq 'PRD'` e stanno sotto la
  radice `FUR`.
- **Riferimento schedulazione:** `TranspBaseDocumentItem = '100001'` sembra significare posizione 10 +
  schedulazione 0001. Da confermare con un ordine a due schedulazioni.
- **Numeri:** i pesi TM si leggono come `BigDecimal` arrotondati a 3 decimali, perché TM restituisce valori
  come `780000.0000000195`.

## Continuità operativa: carico manuale (9/12)

Se FCS si ferma, il camion parte lo stesso: l'ufficio prende in mano il Viaggio dall'applicazione.

- **Conduzione** (`viaggio.conduzione`): `FCS` o `MANUALE`, una per volta. Dal dettaglio Viaggio, stato 4 o 5,
  pulsante "Carico manuale (FCS non disponibile)" con conferma al secondo clic. Da quel momento le API di FCS
  non vedono più il Viaggio tra i caricabili e rispondono 409 a ogni scrittura. Da stato 5 (FCS fermo a metà)
  i colli già pesati da FCS restano. "Restituisci a FCS" solo se nessuna riga è stata confermata a mano.
- **Righe**: per ogni riga BPM la schermata `/carico/CaricoManuale.xml` propone partita (quella proposta dallo
  stock E), quantità e **peso lordo stimato** ripartito sulla quantità; l'operatore conferma o corregge, anche
  tutte insieme. Il collo nasce con `peso_dichiarato = true` e id `MAN-<bpm>-<riga>-<partita>` (riservato:
  FCS non può usarlo).
- **Chi può**: per ora la chiave `carico.manuale.utenti` nel file di configurazione (login separati da virgola,
  `*` = tutti; senza chiave nessuno). Con i ruoli di eone-org (R03) diventerà un ruolo.
- **Registro**: ogni passo (presa in mano, conferme con quantità e peso dichiarato, chiusura, consegne, uscita
  merci) va in `carico_core.registro` con utente e origine (`UI` o `WMS`). Prima versione in cui il registro
  si scrive davvero (`JdbcRegistro`).
- **Spedizione ripetibile**: la consegna creata e l'uscita merci si annotano sul BPM (`bpm.consegna`,
  `bpm.uscita_merci`) appena fatte; se SAP si ferma a metà, un nuovo tentativo riparte dal BPM non finito senza
  consegne doppie. Stessa logica per FCS, che ora ha la rotta `POST /api/carico/viaggi/{id}/spedizione`
  (errore SAP: HTTP 502 con il motivo).
- **Consegna in SAP** (`ConnettoreSapPe.creaConsegna`, sequenza della prova del 6/12): una posizione per
  posizione d'ordine (le schedulazioni si sommano), `CreateBatchSplitItem` per partita, peso lordo e
  **magazzino** sulle sottoposizioni (mai sulla principale), `PickAllItems`; poi `PostGoodsIssue` con l'ETag
  della testata. Il magazzino è quello dove sta lo stock E della partita: il materiale è approntato in
  un'unica area di prelievo (decisione 9/12). Se un passo fallisce dopo la creazione, l'errore riporta il
  numero della consegna da completare o cancellare (VL02N); esito incerto alla creazione: si controlla in SAP
  prima di ripetere.

**Uscita merci al backoffice (9/12, dopo la prima prova sul tenant).** "Spedisci" crea le consegne e si ferma:
lo stato 7 diventa "consegne create". L'uscita merci, fiscalmente rilevante, la registra il backoffice con le
transazioni standard quando consegna i documenti al trasportatore (il DDT Lamplast si stampa dalla consegna). L'app
la legge da SAP (`OverallGoodsMovementStatus` = C) aprendo il Viaggio o con "Verifica consegne in SAP" nella
lista; la lista ha il filtro "solo uscita merci da registrare" (lista di lavoro del backoffice, senza date). Una
consegna cancellata in SAP (404) si toglie dal BPM e il Viaggio spedito torna a camion chiuso, per correggere
("Riapri camion") e rispedire. L'uscita merci automatica resta un'opzione (`spedizione.uscitaMerci=automatica`):
un suo errore diventa un avviso, la spedizione resta. Motivo, oltre al controllo: alla prima prova
`PostGoodsIssue` subito dopo la creazione è fallito con `LE_SHP_ODATA_API_OD/026` (consegna 80000313),
probabilmente perché la consegna era ancora in elaborazione (FU di TM).

Schema 0.10 (28/12): `carico_schema_v0.10.sql` per i database nuovi; per quelli esistenti le migrazioni in ordine
(`0.1_to_0.2`, `0.2_to_0.3`, `0.3_to_0.4`, `0.4_to_0.5`, `0.5_to_0.6`, `0.6_to_0.7`, `0.7_to_0.8`, `0.8_to_0.9`,
`0.9_to_0.10`, da dove si e'), poi `carico_grants_app.sql`. La 0.10 cambia solo il controllo sull'origine
dell'imballo della riga (S, G, C, F).

Da provare sul tenant: la sequenza completa da applicazione con più partite e con due ordini nello stesso BPM;
la consegna non ancora provata con posizioni senza partita.

## Estrazione del cruscotto (10/12)

- **Cosa si legge:** schedulazioni con quantità aperta di ordini non completamente consegnati, posizioni senza
  rifiuto dello stabilimento configurato; tipi d'ordine da `cruscotto.tipiOrdine` (filtro nella richiesta a SAP).
- **Pagine:** la lettura OData segue le pagine successive del servizio (`__next` in V2, `@odata.nextLink` in V4,
  in `S4System.getCollection`): niente più tetto di 500 ordini; oltre 200 pagine si ferma con un errore.
- **Finestra:** `cruscotto.giorniPrima` / `giorniDopo` (default 30 / 14) propongono le date "da" e "a". Le
  schedulazioni in ritardo prima della data "da" non spariscono in silenzio: il cruscotto le conta e lo dice.
- **Blocchi:** blocco di consegna di testata o di schedulazione e credito non approvato (`TotalCreditCheckStatus`
  B o C) si mostrano nella colonna "Blocco SAP"; un ordine bloccato non entra in un Viaggio (la consegna verrebbe
  rifiutata a camion chiuso).
  Il credito cambia nel tempo (esposizione del cliente, modifiche all'ordine): i blocchi di testata si rileggono
  da SAP anche quando il Viaggio diventa "Disponibile per il carico", che si ferma con l'elenco degli ordini
  bloccati (16/12). Se SAP non risponde si prosegue: l'ultima parola resta alla creazione della consegna.
  Se SAP rifiuta la consegna di una tappa, le consegne gia' create restano, il Viaggio resta a camion chiuso e,
  sbloccato l'ordine, si ripreme Spedisci: si creano solo le consegne mancanti, senza rileggere niente.
- **Imballo:** codice e origine, S = specifico per cliente e materiale, G = generale per il materiale, nel
  cruscotto e nelle righe del Viaggio. Con l'anagrafica comune (28/12) anche C = cliente e gruppo merci,
  F = solo gruppo merci.

## Consegna, TM e verifiche aperte

Il Freight Order non può fare da BPM e non può ricevere il peso giusto (verificato il 4 dicembre 2026):
sulle righe prodotto il dato appartiene alla Freight Unit, e il FO accetta modifiche solo sulle righe locali
(`RAP_TM_TOR/008 – CRUD operations allowed only for local items`). Il peso giusto deve quindi arrivare in SAP
sulla **consegna**, da cui nasce la FU; il FO del camion lo crea l'app (S10).

Verifiche (4 dicembre 2026, tenant di test, consegne 80000299 e 80000304, FO 6600000305):

- [~] **V1 – FU da consegna:** configurazione fatta, la consegna genera la FU (tipo documento base `73`). Da
  confermare che i nuovi ordini non generino più FU proprie
- [x] **V2 – Peso della FU:** con la FUBR delle consegne senza divisione, una FU per consegna con il peso
  intero della consegna (con la FUBR iniziale il peso veniva ripartito su 2 FU)
- [x] **V3 – Peso sulla consegna:** PATCH di `ItemGrossWeight` sulla posizione (sottoposizione della partita
  `900001`) accettata e mantenuta; FU e FO la riprendono. Serve l'ETag aggiornato (altrimenti 412)
- [x] **V6 – FO creato dall'app:** `CreateFreightOrder` con numero vuoto, vettore con `CarrierUUID`, riferimento
  del Viaggio in `TranspOrdPartnerReference`, `AssignFreightUnit`: la riga prodotto porta il peso della
  consegna. Ogni passo vuole l'ETag aggiornato del FO
- [ ] Targa e tipo di mezzo sulla riga veicolo del FO (riga locale): PATCH da provare
- [ ] Pallet in TM: imballaggio della consegna in HU (un bancale per HU, tara dal materiale d'imballo)
- [ ] Quantità a 0 e unità vuota nelle righe delle FU da consegna: causa e impatto sulle tariffe a pallet
- [x] **V4 – Creazione della consegna via API** (6/12, ordine 645/10, consegna 80000305): verificata fino
  all'uscita merci. Sequenza e regole:
  1. POST `A_OutbDeliveryHeader` con la posizione d'ordine e la quantità (la schedulazione con data scaduta viene
     presa senza il passo "data a oggi": da confermare con la seconda schedulazione);
  2. `CreateBatchSplitItem` per ogni partita caricata: la quantità si toglie dalla posizione principale;
     `ActualDeliveryQuantity` della sottoposizione è modificabile con PATCH;
  3. PATCH sulle **sottoposizioni** di `ItemGrossWeight` e `StorageLocation` (il magazzino non è determinato
     da SAP; sulla posizione principale è in sola lettura). Mai pesi sulla principale: **la testata somma i
     lordi di tutte le posizioni, principale compresa**; un peso vuoto dà 400;
  4. controllo: posizione principale a quantità e lordo 0, lordo di testata = somma dei colli del BPM;
  5. `PickAllItems`, poi `PostGoodsIssue` (con If-Match della testata).
  - Targa in testata: con `MeansOfTransport` SAP vuole `MeansOfTransportType` (VL/145); sul tenant non ci sono
    tipi di mezzo configurati (domanda al funzionale).
  - **FU e rilevanza per TM:** la consegna 80000305 (condizione di spedizione 10, itinerario ZE3) non ha
    `TransportationPlanningStatus` e non ha generato FU; la 80000306, creata via API dallo stesso ordine dopo aver
    messo la condizione 06, sì (FU da consegna, tipo 73). Il canale API va bene: decide la configurazione della
    rilevanza per TM (domanda al funzionale: deve valere per tutte le consegne che passano dal carico).
    Il connettore, dopo la consegna, controlla che la FU esista prima di assegnarla al FO.
- [ ] **V5 – Trasferimenti e conto lavoro (rinviata):** quali documenti di origine, con quale API si leggono
  e da quale si crea la consegna. Dopo le decisioni organizzative del cliente
- [ ] Costi: `CalculateTransportationCharges` va senza errori ma dà 0 (mancano accordo e tariffe del vettore di
  test); da ripetere con le tariffe configurate
- [ ] Peso lordo del materiale di test corretto a 1,040 (oggi 1.040, fattore 1.000)
- [ ] Anagrafica A62915: peso netto 2.000 per KG e volume (352 m³ per 200 kg) errati in migrazione; verificare
  peso e volume degli altri materiali
- [ ] Tariffe dei vettori: a peso, a pallet o a camion completo?

Rischio da gestire nel disegno: **camion caricato e consegna non creabile** (blocco fido, blocco consegna,
ordine incompleto). Controllo preventivo quando il BPM diventa disponibile per il carico, stato d'errore
esplicito alla chiusura con possibilità di riprovare; per lo sblocco del fido si può usare eWF.

Da decidere per trasferimenti e conto lavoro (rinviato; nel frattempo il codice nuovo usa nomi neutri dove non costa nulla, senza colonne "per il futuro"):

- la riga del BPM oggi si riferisce a una schedulazione d'ordine di vendita; va generalizzata a un
  **documento di origine** con il suo tipo (ordine di vendita, trasferimento, conto lavoro), con vocabolario
  neutro (R14);
- il destinatario può essere un cliente, uno stabilimento o un fornitore (terzista);
- l'imballo "specifico" oggi è per cliente + materiale: per trasferimenti e conto lavoro vale solo quello
  generale per materiale, oppure serve una chiave per stabilimento o fornitore?

## Partite, schedulazioni e consegna (dal processo R/3)

Fonti: "Lamplast – Flusso Outbound Vendite" e le tabelle R/3 `ZFCS_BPMK` / `ZFCS_BPMP` / `ZFCS_BPMN` (6 dicembre 2026).
Il codice ABAP di R/3 serve a capire la regola, non a replicarla: era stato scritto in fretta, a progetto in chiusura.

- **La riga del BPM è una schedulazione** (`ZFCS_BPMP`: ordine, posizione, schedulazione). L'azienda lavora su
  commessa (MTO, stock E) e il cruscotto seleziona schedulazioni, non posizioni.
- **In SAP la partita non sta sulla schedulazione:** sta sulla posizione d'ordine, e lo stock E è per posizione
  (MSKA: ordine + posizione + partita). Il legame schedulazione → partite lo crea il BPM (`ZFCS_BPMN`, chiave con
  la partita: **più partite per schedulazione**, ciascuna con la sua quantità caricata).
- **Regola di copertura (decisa il 6/12, `CalcoloCopertura` nel nucleo):**
  - le schedulazioni di una posizione si coprono in ordine di **data di consegna promessa**, con lo stock E della
    posizione al netto di quanto già proposto su altri BPM;
  - per ognuna si propone la **partita minima che da sola copre** il fabbisogno, per la quantità della
    schedulazione; l'eccedenza della partita resta per le schedulazioni successive;
  - se nessuna partita basta da sola ma più partite insieme sì: **attenzione**, senza proposta. Combinare le
    partite o adattare le schedulazioni è una logica rinviata;
  - se lo stock E non basta: **scoperta** (con la disponibilità residua, per l'operatore).
- **Proposta ed effettivo:** le partite del BPM allo stato 1 sono una **proposta**; la **partita effettiva** la
  dice il carico (FCS: partita e quantità caricata) e va **solo in consegna** (in R/3 l'ufficio spedizioni la
  inseriva in VL02N). Nel modello: `bpm_partita` = proposta, `collo` = caricato davvero.
- **Confermato da Beppe (6/12):** per Lamplast solo kg; le partite non si trattengono (sono stock E della
  posizione); si spedisce sempre la quantità dell'ordine, e se serve si modifica l'ordine in back office dopo
  averlo concordato con il cliente.
- **Idea per dopo: residui di stock E.** La regola lascia residui di partita in stock E. Oggi l'ufficio li vede
  in stock e cerca a mano un ordine che chieda la stessa merce, poi trasferisce da stock E a stock E. Una vista dei
  residui con gli ordini aperti compatibili (stesso materiale) sarebbe un progresso concreto per il cliente. Il
  trasferimento via API è da verificare.
- **Non vale per il ceramico:** lì la partita si impegna prima del carico e le unità di misura sono più d'una
  (m2, m, pezzi): è un processo diverso, da trattare nel suo progetto.
- **Passi di R/3 e corrispondenza su S/4 Public:**

| Passo in R/3 | Su S/4 Public | Stato |
|---|---|---|
| MMBE: esiste lo stock E | Lettura dello stock su ordine cliente per partita | Verificato |
| VA02: data della schedulazione a oggi | PATCH della schedulazione (API ordini V2), come `SapScheduleLineService` della utility Lamplast | Codice esistente da riusare |
| VL01N: crea la consegna | POST `A_OutbDeliveryHeader` con la posizione d'ordine e la quantità | Verificato |
| VL02N: partite e quantità prelevate | `CreateBatchSplitItem`, una chiamata per partita caricata (sottoposizioni `9000xx`), poi magazzino sulle sottoposizioni | Verificato |
| VL02N: tipo di mezzo | PATCH `MeansOfTransportType` / `MeansOfTransport` in testata, insieme | Mancano i tipi di mezzo sul tenant |
| VL02N: gruppo nolo materiali | Non modificabile via API (assente tra i campi modificabili della posizione) | Da chiarire se serve |
| Peso | PATCH `ItemGrossWeight` sulle sottoposizioni | Verificato |

- **Date tra MRP e carico:** le date delle schedulazioni le aggiorna l'MRP esterno (utility Xlsx2schedlines). Il
  passo "data a oggi" va fatto subito prima della consegna; da verificare che l'MRP non riscriva le date di una
  schedulazione consegnata in parte.
- **Altri flussi in uscita citati da Lamplast:** resi a fornitori, conto deposito cliente, conto lavoro (rinviati,
  vedi sopra).

## Cruscotto di approntamento

Deciso il 7/12: flusso standard ordine → consegna → trasporto; la consegna nasce a carico del BPM avvenuto (vale
anche per il mockup eTile). Il cruscotto compone i Viaggi dalle schedulazioni aperte.

- **Quantita' aperta** (confermata il 7/12): conta la schedulazione richiesta (quantita' e data dell'MRP); SAP mette
  conferme e consegnato su una riga sola, quindi il consegnato della posizione si scala dalle schedulazioni piu'
  vecchie. Posizioni consegnate del tutto o rifiutate: escluse.
- **Itinerario:** l'API dell'ordine non lo espone (si determina in consegna). Si raggruppa per **zona di trasporto**
  del destinatario (business partner): ZI004 per 1000076, coerente con l'itinerario ZI3004 della consegna 80000304.
- **Filtri** (`FiltroSchedulazioni`): stabilimento o punto di spedizione, intervallo di date di consegna, committente,
  destinatario, itinerario, zona. Itinerari e zone vanno chiariti dal cliente con i funzionali.
- **Righe** (`CruscottoService.righe`): schedulazioni aperte non ancora in un Viaggio non spedito, con:
  - copertura dallo stock E (`CalcoloCopertura`), al netto delle partite gia' proposte su altri Viaggi;
  - stock libero del materiale nello stabilimento (la sovraproduzione svincolata dallo stock E).
  Anche le righe scoperte compaiono e si possono aggregare: la produzione, sollecitata, puo' completarle prima del carico.
- **Aggregazioni automatiche** (`Aggregazioni`, bottoni della griglia): per destinatario, per destinatario e data, per
  itinerario, per zona. Propongono gruppi; resta la selezione manuale riga per riga.
- **Composizione** (`CruscottoService.componiViaggio`): un BPM per committente e destinatario, partita proposta dove c'e',
  stato 0/1 calcolato. Le regole del cliente si verificano prima di scrivere (niente Viaggi a meta'); se nel frattempo un
  altro operatore ha composto una delle righe, la composizione si ferma.
- **Da fare:**
  - ~~connettore: lettura delle schedulazioni aperte~~ fatta il 7/12 sulle risposte registrate: una lettura degli
    ordini non consegnati con partner, posizioni e schedulazioni; zona dal business partner; stock libero verificato
    (stock speciale vuoto, 1.234 kg di TEST003). Filtro `OverallDeliveryStatus ne 'C'` verificato (20 ordini aperti di
    1000076, 27 schedulazioni aperte); da misurare i tempi con i volumi veri (oggi `$top=500` senza paginazione);
  - `PreparazioneCaricoService.aggiornaDaStock` mette ancora tutto lo stock E sulla riga: va allineato alla regola di
    copertura;
  - ~~interfaccia CaptainCasa del cruscotto~~ prima versione il 7/12 nel modulo `carico-ui`: `CruscottoModello`
    (filtri, raggruppamenti, selezione, totali, composizione; senza CaptainCasa, 10 test), `CruscottoUI` e
    `ComponiViaggioUI` con le pagine `/carico/Cruscotto.xml` e `/carico/ComponiViaggio.xml`, nello stile di eWF.
    Le pagine CaptainCasa non sono state compilate qui (repository CaptainCasa non raggiungibile): vanno
    aperte nell'editor CaptainCasa; da verificare `t:checkbox selected` e il caricamento delle pagine dal jar;
  - 7/12: le pagine compilano contro CaptainCasa (build di `carico-ui` riuscita in Eclipse);
  - **webapp standard `carico-web`** (regole R27 e R28 della suite, decise il 7/12): progetto CaptainCasa dove si
    disegnano e si provano le schermate standard sul tenant di test. Login con Keycloak tramite il nuovo modulo
    comune `platform/eone-web` (nato da `Sso`, `OidcServlet`, `SecurityHeadersFilter` di eWF), oppure, solo sul PC
    di sviluppo, ingresso senza login (`accesso.sviluppo`). Regole del cliente: nessuna; imballi: nessuno, quindi
    pallet e lordo stimato vuoti con "Imballo non definito";
  - webapp Lamplast: monta gli stessi jar con le regole, gli imballi e il connettore Lamplast; contiene solo le
    pagine che Lamplast cambia (oggi nessuna).
- **Trasporto a valle:** la FU nasce dalla consegna se la configurazione la rende rilevante per TM; il Freight Order resta
  dell'app (S10), perche' solo il Viaggio sa quali consegne viaggiano sullo stesso camion.

## Stampe: buono di preparazione ed etichette pallet (12/12)

Due stampe PDF (OpenPDF, gia' nel classpath di CaptainCasa), dai pulsanti della pagina Viaggio, in anteprima con
il dialogo di stampa del browser.

- **Buono di preparazione merci** (A4 orizzontale). E' un solo documento per Viaggio: testata con i dati del
  trasporto (data, vettori, automezzo, targhe, container, sigilli, VGM) e "Viaggio N - Pag. x di y" su ogni pagina.
  Nel groupage c'e' una **rottura per tappa**: una fascia colorata "Tappa n di N · BPM · Destinatario" con indirizzo
  e committente, le righe (una per partita, con imballo e pallet stimati) e il totale della tappa. In fondo le firme
  e i controlli, che il magazzino compila a mano: il buono torna firmato e solo allora l'ufficio procede.
  La colonna "Qta' caricata" e' un riquadro vuoto da scrivere a penna. Con un imballo **misto** (eccezione con piu'
  imballi) sotto la posizione c'e' una riga per parte ("» 2 × Z5BB da 500", colli, pallet, kg), calcolata come la
  stima: la composizione vale per la posizione, non per la partita. Nella pagina Viaggio la stessa composizione e'
  nel tooltip della cella Imballo, come nel Cruscotto.
- **Etichette pallet** (A4 verticale): due etichette uguali per foglio, un foglio per pallet, come lo Smartform
  ZETICH_PALLET di R/3. Pallet stimati della riga ripartiti tra le partite in proporzione (almeno uno ciascuna).
  Il **codice a barre (Code 128) contiene l'id del BPM**, come l'"Id buono" di R/3 (decodificato da una stampa vera:
  "1199"); e' quello che legge FCS. Ordine del cliente e codice materiale del cliente si leggono da `A_SalesOrder`
  (`PurchaseOrderByCustomer`, `MaterialByCustomer`), in blocchi di 15 ordini.
- **Testi fissi** in `carico/stampe/stampe.properties` (UTF-8): intestazione e piede del buono, intestazione
  dell'etichetta, logo, colore, firme e controlli (`testo;FIRMA|SINO|TESTO`). La suite ha una versione neutra; il
  cliente la sostituisce nella sua webapp (overlay) con la sua e il suo logo. Lamplast: testi del listino, verde
  #1A7B52.
- Dati: `DocumentiCarico` (core, senza dipendenze di stampa) prepara buono ed etichette; `BuonoPdf` ed
  `EtichettePdf` (web) impaginano. Se SAP non risponde sugli indirizzi si stampa con i soli codici.
- "Cod. forn." dell'etichetta = il codice con cui il cliente conosce Lamplast come fornitore: "nostro numero conto
  presso il cliente" (KNVV-EIKTO in R/3), letto da `A_CustomerSalesArea.AccountByCustomer` del committente,
  nell'area di vendita dell'ordine. Vuoto se non e' compilato o se la lettura non e' autorizzata.

## Registro delle decisioni

| Data | Decisione | Motivo |
|---|---|---|
| 23 dic 2026 | **Gestione per posizione d'ordine** nel modulo standard: una riga per posizione (schedulazione `'0'`, nessuna modifica di schema), data = ultima schedulazione, dettaglio schedulazioni in sola lettura, chiusura del camion bloccata se si carica oltre l'aperto, confronto dopo la consegna | Il cliente lavora per posizione; l'API di consegna prende anche le schedulazioni future e taglia l'eccesso in silenzio (verificato sulla 709/10) |
| 10 dic 2026 | **Estrazione del cruscotto**: tipi d'ordine e finestra di date da configurazione, paginazione OData, ordini bloccati segnalati e non componibili, imballo S/G. Il trasferimento a stock E (412) resta manuale in SAP | Il cruscotto deve mostrare il lavoro dei prossimi giorni senza perdere i ritardi; un taglio silenzioso delle righe è il peggiore degli errori. Il 412 introduce questioni organizzative e autorizzative: in R/3 si faceva a mano da MIGO |
| 9 dic 2026 | **Uscita merci al backoffice**: la spedizione crea solo le consegne; l'uscita merci si registra in SAP con le transazioni standard e l'app la legge (lista di lavoro, link alla consegna configurabile). Automatica solo come opzione | L'uscita merci è un movimento contabile e fiscale: la decide chi controlla i documenti, non il piazzale. In R/3 lo stato 7 era manuale. Registrarla subito dopo la creazione è anche il passo più fragile (80000313) |
| 9 dic 2026 | **Continuità operativa**: carico manuale dall'ufficio (conduzione FCS/MANUALE, una per volta; pesi dichiarati proposti dalla stima e registrati con l'utente; abilitazione da configurazione), spedizione ripetibile con consegna annotata sul BPM, API `spedizione` per FCS, magazzino della consegna = magazzino dello stock E della partita. Schema 0.2 | FCS può fermarsi e il camion deve partire; due conduttori insieme sullo stesso Viaggio non si sa chi ha caricato cosa. Il materiale si appronta in un'unica area: la partita sta dove sta il suo stock |
| 9 dic 2026 | **Overlay**: pagine e classi delle pagine tornano nella webapp standard `carico-web`; `lamplast-carico` si costruisce sopra il suo war (overlay Maven) e contiene solo adattatori, avvio, `web.xml` e pagine sostituite (prova: `Menu.xml`). `carico-ui` resta jar con i modelli degli schermi e l'avvio comune. Tolto il percorso `../carico-ui` dal `.ccproject` | Con le pagine nel jar il painter funzionava solo con un trucco e la sostituzione di una pagina dipendeva dall'ordine del classloader; con l'overlay la regola e' di Maven (i file del progetto vincono) e il war del cliente contiene gia' tutto |
| 7 dic 2026 (sera) | Verificato: la webapp Lamplast parte con le pagine e la cornice del jar `carico-ui`; pallet e lordo stimato dagli imballi ZIMBAL corretti a una prima occhiata. Il Toolset apre le pagine standard dal progetto `carico-web`, il cui `.ccproject` punta a `carico-ui/src/main/resources` e `src/main/java` (provato: 2 + 4 pagine visibili, Outest avviabile). `index.html` in ogni webapp per l'indirizzo breve. Il Deploy del Toolset per `lamplast-carico` non copiava la build Maven: per ora `deploy_lamplast_carico.bat` | Le pagine standard devono restare disegnabili nel Layout Editor (R28) senza tornare a copiarle nelle webapp |
| 7 dic 2026 | Webapp Lamplast: `lamplast-carico` diventa war. La cornice web (pagina principale, menu, sessione, configurazione, avvio con pool e login) passa da `carico-web` a `carico-ui` (`it.eone.carico.ui.web`, `AvvioWebCarico`), cosi' le due webapp hanno solo nome e assemblaggio. Configurazione in `C:\eone\carico\<webapp>.properties`, segreti con il prefisso della webapp. Tolti `ConfigurazioneLamplast`, il DataSource JNDI e i frammenti di web.xml | R27: copiare la cornice nella webapp Lamplast avrebbe creato la prima copia da mantenere a mano |
| 7 dic 2026 | Gestione Viaggi, prima versione; l'aggiornamento da stock del Viaggio usa la stessa regola di copertura del cruscotto (una partita per riga, al netto degli altri Viaggi) | Prima ogni riga riceveva tutto lo stock E della posizione: due schedulazioni della stessa posizione si contendevano le stesse partite |
| 7 dic 2026 | Nuovo esito di copertura **Parziale**: stock E presente ma insufficiente (es. 190 kg su 200), distinto da Scoperta (nessuno stock E); nel cruscotto "Parziale 190/200" in arancione, e tra parentesi le partite della posizione quando non c'e' proposta | Segnalato da Giuseppe sull'ordine 638: "scoperta" nascondeva che mancava poco |
| 7 dic 2026 | Stati A/B/C e stato 2 chiariti dal manuale R/3 (`STATO_2_DA_CONFERMARE` diventa `DA_PREPARARE`, il codice 2 resta) | Il significato era rimasto in sospeso; il database non cambia |
| 7 dic 2026 | Webapp standard `carico-web` e modulo comune `platform/eone-web`; regole R27 e R28 della suite | Le schermate standard hanno una casa propria; login e sicurezza non si copiano tra webapp |
| 7 dic 2026 | Cruscotto di approntamento: filtri, righe con copertura e stock libero, aggregazioni automatiche come bottoni con selezione manuale, righe scoperte ammesse | Flusso standard ordine → consegna → trasporto; la consegna resta a carico avvenuto |
| 6 dic 2026 | Copertura delle schedulazioni: per data promessa, partita minima che copre da sola; più partite = attenzione senza proposta | Logica semplice e spiegabile all'operatore; la logica R/3 non si replica |
| 4 dic 2026 (sera) | Il Freight Order del Viaggio lo crea l'app e gli assegna le FU delle consegne; torna una piccola integrazione TM (creazione FO, assegnazione FU, riga veicolo), senza pesi (registro della suite, S10) | Il camion lo conosce solo il carico; verificato sul tenant di test (FO 6600000305) |
| 4 dic 2026 (sera) | Il peso lordo si scrive sulla posizione di consegna via API, non con HU né BAdI | Verificato: accettato e ripreso da FU e FO. Le HU restano per i pallet |
| 4 dic 2026 | Flusso: cruscotto → Viaggio con mezzo e spedizioniere → BPM fino al carico → **consegna a carico concluso**, FU e Freight Order **da consegna** | Il FO non può fare da BPM né ricevere il peso giusto. Con la consegna SAP torna standard e i pesi giusti (effettivi) entrano alla fonte |
| 4 dic 2026 | L'app non chiama più TM (in parte superata la sera stessa: il FO lo crea l'app). Tolti `carico-tm`, `FreightUnitLookup`, l'interfaccia `Trasporti`, i riferimenti a FU e FO nel modello e le colonne `freight_order_uuid` / `freight_unit_uuid` (schema 0.1 mai rilasciato: corretto senza migrazione) | TM resta in SAP per costi, tragitto e liquidazione; non pianifica. Un costo stimato per la composizione si aggiungerà quando servirà davvero |
| 4 dic 2026 | Prima le vendite; trasferimenti e conto lavoro dopo le decisioni organizzative del cliente | Prioritari per il cliente ma non ancora definiti; il modello si generalizzerà con una migrazione (R10) |
| 4 dic 2026 | Abbandonata la PATCH del peso sul Freight Order | Verificato: `RAP_TM_TOR/008`, sul FO si modificano solo le righe locali |
| 4 dic 2026 | Schema `carico_core` con `carico_owner` / `carico_app`, script completo `carico_schema_v0.1.sql` più migrazioni, permessi solo in `carico_grants_app.sql` (forma di `ewf_grants_app.sql`, UPDATE per colonna) | R08 e R10, stessa convenzione di eWF. I permessi in un solo file rieseguibile, non anche nei blocchi `DO` delle versioni |
| 4 dic 2026 | Il repository assegna gli id a Viaggio e BPM solo dopo il commit; un aggiornamento che non trova la riga è un errore | Prima un salvataggio fallito lasciava in memoria un id inesistente e il salvataggio successivo aggiornava zero righe senza errori |
| 3 dic 2026 | Il carico usa il connettore comune `platform/eone-connector-s4public`; `ewf-s4cloud` migrera' in un passo pianificato | Regola R11 senza deroghe; il secondo modulo mette alla prova la piattaforma senza toccare eWF |
| 3 dic 2026 | Il carico e' **il modulo dei carichi**: Vendite gli parla con la coda eventi | Un modulo non dipende da un altro; evita due implementazioni di consegne e carico |
| 3 dic 2026 | Progetti con la forma fissa della suite (`carico-core`, `carico-connector-s4public`, `carico-tm`, `carico-wms-rest`); personalizzazione cliente in `<cliente>-carico` fuori dal repository | Consegna per cartelle (R26); il prodotto non contiene codice del cliente |
| 3 dic 2026 | Il peso calcolato dall'imballo **non** si scrive sull'ordine di vendita | Verificato in 2608: peso della posizione in sola lettura anche via EML (`I_SalesOrderTP`), oltre che nelle BAdI key-user. Dettagli in `peso-lordo-tm-stato-2608.md` |
| 3 dic 2026 | Tare nelle tabelle imballo (`tara_kg` in ZIMBAL_1 e ZIMBAL_2), calcolo comune `ZCL_PESO_IMBALLO` | La tara si mantiene una volta per collo e per bancale; stesso calcolo per webapp, consegna e app esterna |
| 2 dic 2026 | Prodotto in `eonesuite/carico`, personalizzazione Lamplast in progetto separato `lamplast-carico` | Il codice del cliente non entra nel monorepo di prodotto; stesse convenzioni di eWF |
| 2 dic 2026 | App custom esterna, futuro modulo eOneSuite | Imballi Cliente + Materiale non gestibili da TM; nessuna BAdI modifica i pesi dell'OdV (verificato in 2608) |
| 2 dic 2026 | Nessun ripiego su MARM per gli imballi | Un dato mancante si vede e si corregge; uno sbagliato ma credibile no |
| 2 dic 2026 | Peso stimato e peso effettivo distinti | In R/3 il peso arrivava solo da FCS; la stima dagli imballi è un requisito nuovo |
| 2 dic 2026 | Nucleo + adattatori; colonna `societa` ovunque | Riuso nel verticale ceramico senza riscrivere il nucleo |
| 20 nov 2026 | Livello Viaggio sopra il BPM | Il groupage era rimasto sospeso in R/3; un camion porta più BPM |
| 20 nov 2026 | Interfaccia FCS ridisegnata come REST JSON | Il servizio ICF di R/3 era sperimentale; stesso stile di fcs-wms-bridge |
| 20 nov 2026 | TM per percorso e costo di trasporto, come modulo opzionale | Il cliente vuole il costo anche per il margine |

## Documenti di riferimento

Si trovano in `lamplast-carico/docs/riferimenti`.

| Documento | Contenuto |
|---|---|
| Incontro_20250923_RFID_Carico_Camion.docx | Incontro RFID: esigenza di carico camion |
| Lamplast_Flusso_Outbound_Vendite.docx | Flusso outbound vendite in R/3 |
| Manuale_cruscotti_BPM_V3.docx | Manuale dei cruscotti BPM realizzati in R/3 |
| ZFCS_BPMK.pdf, ZFCS_BPMP.pdf, ZFCS_BPMN.pdf | Tracciati delle tabelle BPM di R/3 |
| [Lamplast – Spedizioni con BPM, Viaggi e TM](https://claude.ai/artifact/8Y9Xd4LT13TXQRd1FBFZLN) | Proposta del 20 novembre (in parte superata da questo documento) |

### Avanzamento e tempi del cruscotto (10/12)

L'apertura del cruscotto durava circa 30 secondi con la sola "ruota" del client. Ora:

- `CruscottoService.estrai(filtro, Avanzamento)` racconta le fasi (ordini, stock E, stock libero, imballi e coperture) con una percentuale; la pagina le passa a `BlockerInfo.sendProgressToClient`, che le mostra nel blocker del client tramite WebSocket. In `system.xml` il `blockerinfo` e' attivo di default: nessuna configurazione. Se il canale non e' disponibile la chiamata non fa nulla.
- Le letture ripetute per riga sono raggruppate: lo stock E di 15 posizioni e lo stock libero di 15 materiali per richiesta (`ConnettoreSap.stockSuOrdini`, `stockLiberoMateriali`, con implementazione di base una per volta per gli altri connettori); l'imballo si risolve una volta per destinatario e materiale.
- Il log (livello INFO, `CruscottoService`) riporta i millisecondi per fase: e' il dato su cui decidere se servono altri interventi (per esempio sugli imballi ZIMBAL, che restano una lettura per coppia destinatario/materiale).

Primo dato dal tenant (10/12, 36 righe): 13 s in tutto, di cui 11,5 s nella fase "ordini" (gli altri passaggi sono sotto il secondo). La fase "ordini" comprende la lettura di `A_SalesOrder` con expand e la zona di trasporto di ogni destinatario: ora le zone si leggono 15 destinatari per richiesta e il connettore registra nel log i due tempi separati, per capire quale delle due pesa.

### Peso netto in consegna (10/12)

Alla divisione per partita (`CreateBatchSplitItem`) SAP ritaglia i pesi della sottoposizione da quelli della posizione principale in proporzione alla quantita' (consegna di prova 80000305: principale 1000 kg, partita da 100 -> 100 netto / 110 lordo alla sottoposizione, 900/990 restano alla principale). Scrivevamo solo il lordo: il netto restava quello proporzionato e il netto di testata non tornava. Ora sulle sottoposizioni (e sulle posizioni senza partita) si scrive anche `ItemNetWeight` = quantita' caricata, quando l'unita' e' KG e il netto non supera il lordo; per le altre unita' resta il netto di SAP.

### Righe in coda e lista stabile nel cruscotto (11/12)

- Le schedulazioni gia' in un Viaggio ancora nello stato iniziale (`IN_COMPOSIZIONE`, solo creato) restano nel cruscotto "in coda": sfondo arancio chiaro, copertura "In coda – Viaggio N", partite del BPM, spunta disattivata. Non entrano nei totali dei gruppi, che riportano a parte "in coda: N righe, X kg" nella colonna descrizione. Appena il Viaggio passa a "disponibile per il carico" (o oltre) le righe non si vedono piu', come prima. Decisione di Beppe dell'11/12.
- `ViaggioRepository.Impegno` porta lo stato del Viaggio; per le righe in coda la copertura non si ricalcola sullo stock (le loro partite sono gia' impegnate). Nessuna chiamata a SAP in piu'.
- La spunta di una riga non ricostruisce piu' la griglia: prima la riportava all'inizio.

### Allineamento del Viaggio con SAP (11/12)

Caso dei test: consegne create da VL01N su righe gia' in un Viaggio. `AllineamentoSap` controlla ogni riga di BPM senza consegna del flusso:

- la schedulazione deve essere ancora aperta in SAP per almeno la quantita' del BPM (`ConnettoreSap.quantitaAncoraAperte`: ordini letti senza filtro sullo stato di consegna; posizione consegnata del tutto o rifiutata = 0; ordine non trovato = anomalia);
- sulla posizione d'ordine non devono esserci consegne create fuori dal flusso dal giorno di creazione del Viaggio (`consegneDellePosizioni` su `A_OutbDeliveryItem`, riferimento posizione a 6 cifre; si tolgono quelle annotate su un BPM, `ViaggioRepository.consegneDelFlusso`; le piu' vecchie del Viaggio sono storia).

Le anomalie si vedono nella pagina Viaggio (colonna Avvisi in rosso, avviso in testata) e bloccano i passaggi in avanti: disponibile per il carico, inizio carico FCS (409 all'API), carico manuale, creazione delle consegne (`ViaggioNonAllineato`, sottoclasse di `TransizioneNonAmmessa`). Restano liberi togli riga, retrocedi, riapri, annulla. Se l'anomalia compare a carico gia' iniziato, il rimedio e' in SAP (cancellare in VL02N la consegna fatta fuori dal flusso). Connettori senza le due letture: nessun controllo, nessun blocco.

### Imballo di eccezione, sequenza delle tappe, anagrafica mezzi (12/12)

Richieste di Lamplast dopo la presentazione del cruscotto (11/12). Schema 0.3.

**Imballo di eccezione.** Dal cruscotto si cambia l'imballo di una schedulazione, anche dividendola su piu' imballi
(clic sulla colonna Imballo, popup "Imballo della riga"). Ogni parte e' collo + bancale (Lamplast: ZIMBAL_1 e
ZIMBAL_2, solo quelli con la tara), quantita' per collo, colli per bancale e quantita'; la somma delle parti deve dare
la quantita' della schedulazione.
- Si salva per schedulazione in `imballo_eccezione` (prima di ogni Viaggio) e vale al posto dell'anagrafica per
  pallet e pesi; nel cruscotto si vede "X5 (E)" o "Misto (E)", con le parti nel tooltip.
- Quando la schedulazione entra in un BPM la riga prende l'eccezione (`imballo_esito` 'E', parti in
  `bpm_riga_imballo`); se si cambia mentre la riga e' in un Viaggio ancora in composizione, la riga si ricalcola
  subito. I Viaggi gia' disponibili o oltre non si toccano.
- Stima: ogni parte con i suoi colli e i suoi pallet (pallet misti non si combinano: stima prudente).
- Se in SAP la quantita' della schedulazione cambia (MRP esterno), l'eccezione non si ricalcola in silenzio:
  l'imballo diventa Mancante "da rivedere", come un imballo non definito, e la riga va sistemata.
- Porta `RisolutoreImballi`: `colli()`, `bancali()`, `componi(...)` (di base non disponibili: la webapp standard
  non ha anagrafiche imballi). Le eccezioni non usate restano in tabella: sono legate a schedulazioni ormai chiuse.

**Sequenza delle tappe.** L'ordine dei BPM nel Viaggio e' la sequenza delle tappe (`bpm.sequenza`, 1 = prima tappa,
scaricata per prima e quindi caricata per ultima). Nella pagina Viaggio frecce su/giu' sui BPM, finche' il Viaggio
e' in composizione o disponibile. Le consegne si creano in quest'ordine. Un BPM per destinatario merci, una consegna
per BPM (groupage), come deciso con Beppe il 12/12.

**Anagrafica mezzi.** Tabella `mezzo` (codice, descrizione, portata kg, posti pallet, volume m3, mezzo di TM,
attivo), pagina "Mezzi" dal menu. Nella testata del Viaggio il mezzo si sceglie dall'elenco degli attivi e porta
con se' portata e posti (correggibili); il Viaggio ne copia i dati, quindi resta com'era se l'anagrafica cambia.
Sotto il riepilogo la capienza ("Mezzo BILICO: 8.808 di 28.000 kg (31,5%), 15 di 33 pallet"), in rosso se si
supera portata o posti. Il volume si registra ma non si controlla: manca il volume per imballo. I vettori restano da
collegare ai business partner di SAP (da chiarire con i funzionali).

Archivi della suite attivati da `AvvioWebCarico` per tutte le webapp (`PreparazioneCaricoService.usaEccezioni`,
`GestioneViaggiService.usaMezzi`): l'overlay del cliente non cambia, salvo il risolutore degli imballi.

**Correzione del 12/12 (notte).** Una consegna di prova del 4/12 (con Freight Order), rimasta senza uscita merci,
teneva impegnata la partita TEST004: la divisione per partita e' stata rifiutata con il generico
LE_SHP_ODATA_API_OD/026. Ora: (1) il controllo di allineamento segnala le consegne fuori dal flusso ancora aperte
(GoodsMovementStatus diverso da C) di qualunque data, e ignora solo quelle chiuse e piu' vecchie del Viaggio;
(2) `S4System` aggiunge agli errori i messaggi di dettaglio di SAP (V2 `innererror.errordetails`, V4 `details`).

### Vettori, indirizzi, tappe a inizio riga (12/12 mattina)

**Vettori.** Decisione di Beppe: nessuna anagrafica vettori propria che copi quella di SAP (le specificita'
anagrafiche cambiano da progetto a progetto). La tabella `vettore` (schema 0.4) abilita fornitori di SAP come vettori
del carico: codice fornitore (lo stesso che servira' al Freight Order), nome letto da `A_Supplier` all'abilitazione
(promemoria, si rilegge a richiesta), nota e attivo. Pagina "Vettori" dal menu: cerca in SAP per codice o parte del
nome, abilita, disattiva, annota. Nella testata del Viaggio vettore e vettore 2 si scelgono tra gli attivi.
`A_Supplier` sta in API_BUSINESS_PARTNER, gia' usata dal carico per gli indirizzi.

**Indirizzi.** Sul BPM la colonna "Destinazione": nome e primo indirizzo dell'anagrafica del destinatario merci
(`A_BusinessPartner`, `A_BusinessPartnerAddress`), una lettura per Viaggio. Non vede un indirizzo scritto a mano
sull'ordine (destinatario occasionale): per quello va letto l'indirizzo del partner dell'ordine.

**Tappe.** Le frecce ▲▼ sono nella prima colonna della griglia del Viaggio, sempre visibili.

### Vettore e targa sulla consegna (14/12)

Il DDT si stampa dalla consegna, quindi vettore e targa devono esserci. L'API delle consegne non permette di scrivere
un partner, ne' alla creazione ne' dopo: tutti i campi di `A_OutbDeliveryPartner` sono non creabili e non modificabili
(metadata del tenant), e la nota SAP 3401834 lo conferma. Si e' quindi scelto di passare dall'ordine:

1. al passo "Crea consegna", per ogni ordine del BPM, il vettore del Viaggio si scrive come **spedizioniere** in testata
   dell'ordine (`A_SalesOrder(...)/to_Partner`, funzione `CR`, codice interno `SP`): POST se manca, PATCH se e' un altro
   vettore, niente se e' gia' lui;
2. subito dopo si crea la consegna, che eredita lo spedizioniere dall'ordine (provato sul tenant il 14/12: ordine 657);
3. la targa del Viaggio va sulla testata della consegna (`MeansOfTransport`, PATCH dopo la creazione).

Regole: senza vettore nel Viaggio la consegna non si crea; se la scrittura su un ordine fallisce (per esempio ordine
aperto in SAP da un utente) la consegna non si crea e il messaggio dice quale ordine; se fallisce solo la targa la
consegna resta valida e lo si annota nel log. Lo spedizioniere e' un fornitore qualunque: il ruolo Carrier serve solo
per l'ordine di trasporto. Scelta tecnica presa senza i funzionali: e' il modo in cui il dato del Viaggio arriva in SAP,
non una regola di processo.

### Decisioni dei funzionali del 15/12 (prima parte)

- **Buono di preparazione ed etichette** si stampano solo con il Viaggio coperto da stock: tutti i BPM interessati
  almeno "completi" (stato 1). Pulsanti disattivati e controllo anche nel servizio di stampa.
- **Condizioni di spedizione rilevanti per il trasporto** nel `.properties` del cliente
  (`carico.tm.condizioniSpedizione`, Lamplast `05,06`): solo queste generano la freight unit. Il Viaggio avvisa,
  con una fascia arancione, quali tappe hanno ordini con un'altra condizione e resterebbero fuori dall'ordine di
  trasporto. La condizione si legge dalla testata degli ordini (`A_SalesOrder.ShippingCondition`). Se nessuna
  tappa avra' la freight unit, il pulsante "Crea ordine di trasporto" e' spento (non ci sarebbe niente da mettere).
- **Organizzazione e gruppo acquisti di trasporto** (`carico.tm.organizzazioneAcquisti`, `carico.tm.gruppoAcquisti`,
  Lamplast `OA01` e `001`, verificati il 15/12 sull'ordine di trasporto 6600000350): useranno il pulsante
  "Crea ordine di trasporto".
- **Ricerca dei vettori** anche in minuscolo e con l'iniziale maiuscola di ogni parola.

## Imballo di eccezione dal Viaggio (15/12)

- L'imballo di una riga si cambia anche dalla pagina del Viaggio: clic sulla cella "Imballo" (in blu quando è modificabile), stesso popup del cruscotto.
- Si può cambiare finché la riga non è stata trasmessa al magazzino per il prelievo: Viaggio in composizione e BPM in stato 0 o 1. Dallo stato 2 ("da preparare", inviato a FCS) e per i Viaggi Disponibili, In carico o Chiusi il servizio rifiuta: `PreparazioneCaricoService.motivoImballoBloccato`. Lo stesso vale dal cruscotto: prima si salvava l'eccezione senza toccare il Viaggio già avviato, e i due restavano disallineati.
- Solo l'ufficio spedizioni: `carico.spedizioni.utenti` nel `.properties` (login separati da virgola, `*` = tutti). Senza la chiave possono tutti, come prima. Con i ruoli di eone-org diventerà un ruolo.

## Cruscotto: ordine, filtro, posizione e accesso al Viaggio (15/12)

- **Ordine di partenza**: senza raggruppamento la lista è ordinata per destinatario, data di consegna, ordine (`CruscottoModello.ORDINE_PREDEFINITO`).
- **Colonne ordinabili** (Consegna, Ordine, Ordine cliente, Destinatario, Zona, Materiale, Kg): il clic sull'intestazione passa da `CruscottoUI.Griglia.sortGrid` al modello. Con un raggruppamento attivo si ordinano le righe *dentro* ogni gruppo e i gruppi restano al loro posto: l'ordinamento standard di CaptainCasa avrebbe mescolato righe di gruppo e di dettaglio.
- **Filtro "Filtra"**: restringe le righe già lette (ordine, ordine cliente, committente, destinatario, zona, materiale, descrizione, blocco, "viaggio N"), senza rileggere SAP; più parole devono esserci tutte. La selezione resta anche sulle righe nascoste dal filtro, che entrano nel Viaggio: il riepilogo lo dice ("di cui N nascoste dal filtro"). Il filtro per colonna "vero" sarebbe del CCDataGridView2 degli addon, cioè riscrivere la griglia: scartato.
- **Posizione stabile**: dopo la composizione, un cambio d'imballo, "Togli selezione" e il ritorno dal Viaggio la griglia resta alla riga in cima che si guardava (`sbvalue`).
- **Dal cruscotto al Viaggio**: colonna "Viaggio" (link sulle righe in coda) e bottone "Apri Viaggio N" dopo la composizione. "« Lista" nel Viaggio riporta al cruscotto, che rilegge da SAP mantenendo filtri, raggruppamento, ordinamento e posizione.

## Ordine di trasporto (freight order) dal Viaggio (15/12)

Decisioni con i funzionali: il FO si crea a mano dalla pagina del Viaggio dopo le consegne; contiene solo le tappe la cui consegna ha l'unità di trasporto (FU); l'uscita merci è indipendente (prima o dopo, non importa), ma nessun FO deve restare dimenticato; il vettore deve avere il ruolo Carrier (CRM010), altrimenti si blocca perché è anagrafica da sistemare.

- **Servizio**: `OrdineTrasportoService` (in `OperazioniCaricoService.ordiniTrasporto()`), parametri da `carico.tm.tipoOrdineTrasporto`, `carico.tm.organizzazioneAcquisti`, `carico.tm.gruppoAcquisti`: senza tutti e tre il pulsante resta spento con la spiegazione.
- **Passi**: FU delle consegne → `CreateFreightOrder` (numero e UUID salvati **subito** sul Viaggio, esito `IN_CORSO`) → vettore (CarrierUUID dal BP), acquisti di trasporto, riferimento = numero del Viaggio (con "VIAGGIO 101" il servizio va in dump CONVT_DATA_LOSS: campo corto) → `AssignFreightUnit` nell'ordine delle tappe, saltando le FU già nel FO → controllo della sequenza delle fermate di scarico.
- **Ripresa**: se un passo fallisce il Viaggio resta con il FO "incompleto"; il pulsante diventa "Completa ordine di trasporto" e riparte dal FO salvato, senza crearne un secondo. Un esito incerto della creazione (nessuna risposta) si segnala: controllare in SAP prima di riprovare.
- **Esiti**: `COMPLETO`; `PARZIALE` (tappe senza FU fuori dal FO, costi incompleti, nella nota); `NON_PREVISTO` (nessuna FU: nessun FO in SAP); la nota segnala anche una sequenza delle fermate diversa dal Viaggio. La correzione automatica (`ChangeLocationSequence`) arriverà dopo la prova in Postman con due tappe.
- **Annullamento**: "Annulla ordine di trasporto" (doppio clic di conferma) → `CancelFreightOrder` e FO tolto dal Viaggio.
- **Visibilità**: riga "Ordine di trasporto" nella pagina del Viaggio (arancione se da creare, incompleto o con note); colonna "Ordine trasporto" e filtro "solo ordine di trasporto da creare" nella lista Viaggi, a qualunque data e stato (`ViaggioRepository.conOrdineTrasportoDaCreare`).
- **Legame FU → consegna**: `FreightUnit?$filter=_FreightUnitItem/any(i:i/TranspBaseDocument eq '…')`, verificato sul tenant il 15/12 (consegna 80000350 → FU 4200011003).
- **Schema 0.5**: `viaggio.fo_numero`, `fo_uuid`, `fo_esito`, `fo_nota`; i permessi di modifica sono per colonna, quindi dopo la migrazione va rieseguito `carico_grants_app.sql`.
- **Responsabile** (15/12, dai funzionali): senza `TranspOrdResponsiblePerson` SAP non determina le spese di trasporto. Chiave `carico.tm.responsabile`; se manca il FO si crea lo stesso, con la nota sulle spese e un avviso nel log di avvio.

## Richiesta di trasporto (15/12)

- **Cosa**: PDF per il vettore (A4 verticale, carta intestata, senza prezzi) dal pulsante "Richiesta di trasporto" del Viaggio: vettore (nome e indirizzo dal BP), luogo di carico (`richiesta.luogoCarico.N` in `stampe.properties`), data e finestra di carico, mezzo richiesto (descrizione dall'anagrafica mezzi), tappe nell'ordine del Viaggio con data di consegna richiesta (dalle schedulazioni: "dal/al" se le righe hanno date diverse, "da confermare" se SAP non le dà), pallet e kg lordi stimati, note. L'invio (mail, fax...) lo fa l'ufficio spedizioni.
- **Quando**: da subito, anche senza merce in stock (serve per prenotare il camion); serve il vettore.
- **Finestra e note**: campi del Viaggio (si salvano con "Salva trasporto"); finestra vuota = `carico.trasporto.finestraCarico` del file.
- **Revisioni**: all'emissione si registra sul Viaggio revisione, data e un'impronta dei dati (calcolata solo dal Viaggio, senza SAP). Ristampa con dati uguali = stessa revisione; dati cambiati = revisione successiva, e finché non si riemette il Viaggio mostra "modificato dopo la richiesta rev. N: rimandarla al vettore".
- **Schema 0.6**: `viaggio.finestra_carico`, `note_trasporto`, `rt_revisione`, `rt_emessa_il`, `rt_impronta` (poi `carico_grants_app.sql`).
- **Veicolo sul FO** (16/12): sulla posizione veicolo che SAP crea con il FO (categoria AVR, tipo TRUC) si scrivono gruppo e tipo di equipment (`TransportationEquipmentGroup` da `carico.tm.gruppoVeicoli`, `TransportationEquipmentType` = "Mezzo TM" dell'anagrafica mezzi), targa (`TranspEquipmentPlateNumber`, dai dati camion) e paese (`TranspEquipRegistrationCountry`: il paese della targa nei dati camion del Viaggio; se vuoto `carico.tm.paeseTarga`; se vuoto anche quello IT). SAP vuole tipo e gruppo insieme (RAP_TM_TOR/039): senza `carico.tm.gruppoVeicoli` il tipo non si manda e la nota lo dice. La posizione si modifica al suo indirizzo diretto `FreightOrderItem(uuid)`: attraverso `FreightOrder(uuid)/_FreightOrderItem(uuid)` SAP risponde 501 (navigazione non di composizione). Tipi generici, non i camion del vettore. Se la scrittura fallisce il FO resta valido e la nota lo dice.

- **Consegne di un Viaggio caricato da FCS** (17/12): a camion chiuso, la pagina del Viaggio mostra "Crea consegne", con conferma al secondo clic. La consegna la crea l'ufficio (vettore in SAP e DDT dalla consegna), non FCS; `POST /api/carico/viaggi/{id}/spedizione` resta per un'eventuale automazione. Il carico manuale ha lo stesso pulsante nella sua pagina. Ripetibile se SAP si ferma a meta'. Accanto, "Riapri camion" (6 -> 5, conduzione FCS invariata) finche' nessuna consegna e' creata: FCS corregge, oppure l'ufficio passa al carico manuale.
- **Riepilogo nel menu** (17/12): accanto alle card, i Viaggi per stato (totale, attivi = non spediti) e le due liste di lavoro del backoffice (uscita merci da registrare, ordini di trasporto da creare), come i riepiloghi di Ticketing ed eWF. Si legge all'apertura del menu e con "Aggiorna"; tre `count` sul database (`ViaggioRepository.riepilogo`). Se il database non risponde il riquadro non compare.
- **Finestra di carico strutturata** (17/12, schema 0.8): al posto del testo libero, "Ora" e "Finestra ore" accanto alla data di carico (`viaggio.ora_carico`, `ore_finestra`); vuoti = `carico.trasporto.oraCarico` e `carico.trasporto.ampiezzaFinestraOre` (di base 2 ore). La richiesta di trasporto stampa "8:00-10:00"; senza ora "da concordare". La vecchia chiave `carico.trasporto.finestraCarico` e' ignorata, con avviso all'avvio. Paese della targa prima della targa; sul BPM la descrizione e' "N righe" (lo stato di composizione A/B/C non si mostra piu').
- **Stati su due livelli** (17/12): il prelievo (0-3) e' della tappa, carico/chiusura/consegne (4-7) del Viaggio. Il Viaggio ha un solo stato (`GestioneViaggiService.avanzamento`): fino al prelievo quello della tappa piu' indietro con "k di n tappe prelevate", poi il suo. Titolo della pagina, lista Viaggi e indicatore in testa (Composizione > Prelievo k/n > 4 > 5 > 6 > 7, piu' Uscita merci e Ordine di trasporto) usano questo. La colonna "Stato tappa" mostra il prelievo fino a 3, poi colli caricati, consegna e uscita merci della tappa.
- **Programma spedizione** (17/12): dalla lista Viaggi, periodo di base da domani a +7. `GestioneViaggiService.programmaSpedizione` prende i Viaggi non spediti con data di carico nel periodo (per giorno, ora di carico, numero); `DocumentiCarico.programma` riusa tappe e righe del buono senza obbligo di copertura; `ProgrammaSpedizionePdf` (A4 orizzontale, carta intestata): per giorno, testata del Viaggio (stato, finestra, vettori, mezzo, targa, kg, lordo, pallet su posti, saturazione, note) e righe con partite e copertura (all'ultima lettura dello stock E). Un giorno non comincia in fondo a una pagina.
- **Copertura con piu' partite** (17/12, regola 1 scelta con Lamplast): se nessuna partita basta da sola ma piu' partite insieme si', la schedulazione e' COPERTA con il minor numero di partite (le piu' capienti prima, l'ultima per la parte che serve). Prima l'esito era "Piu' partite" senza proposta e il BPM restava a 0 senza via d'uscita. Buono, etichette e consegna (sottoposizioni per partita) gestivano gia' piu' partite per riga.

### Rifiniture del 18/12 (dopo la presentazione al cliente)

- **Indicatore**: "7 Consegne create" diventa verde quando tutte le tappe hanno la consegna; resta azzurro se ne manca una (SAP fermo a meta').
- **Modifiche al trasporto non salvate**: il modello confronta i campi con l'ultima versione salvata (`ViaggioModello.isTestataModificata`). Il pulsante diventa "Salva trasporto *" in arancione, compare "Annulla modifiche"; i campi hanno `flush` per accorgersene all'uscita dal campo. "« Lista" con modifiche in sospeso avvisa al primo clic e abbandona al secondo; richiesta di trasporto, crea consegne e ordine di trasporto si fermano finche' non si salva o si annulla (userebbero i dati vecchi). Le modifiche sopravvivono alla rilettura del Viaggio (azione su una tappa, salvataggio rifiutato). La chiusura del browser non si puo' intercettare.
- **Testi del prelievo**: "Prelievo iniziato (2)" e "Prelievo terminato (3)", anche negli stati della tappa (prima "Prepara prelievo" / "Da preparare" e "Prelievo effettuato").
- **Programma spedizione**: card nel menu con pagina propria (dal/al, Domani, Prossimi 7 giorni, Proposta, Stampa). Periodo proposto da domani per `carico.programma.giorni` (1 = solo domani; di base 7), anche nella lista Viaggi.
- **Quantita' spedita**: colonne "Kg previsti" (la schedulazione nel Viaggio) e "Kg spediti" (somma dei colli caricati, cioe' quanto va in consegna) dal carico in poi; arancione e tooltip con il residuo se si spedisce meno.
- **Nome del destinatario nel cruscotto**: `CruscottoService.nomiDestinatari` (nome dal BP, in memoria per 12 ore, una lettura SAP per i soli codici nuovi). Tooltip sul codice nelle righe; sul gruppo per destinatario il nome va nella colonna Descrizione; il filtro di testo cerca anche il nome. In una fixgrid una cella non puo' occupare piu' colonne: per questo il nome sta nella Descrizione del gruppo.
- **Condizioni di spedizione diverse nella stessa tappa**: SAP divide la consegna quando la condizione (testata dell'ordine) cambia, e la creazione delle consegne si fermava (687/688 del 17/12). `PreparazioneCaricoService.tappeConCondizioniDiverse`: avviso rosso nel Viaggio, e blocco a "Disponibile per il carico" con l'elenco ordine per condizione. Se SAP non risponde il controllo non si fa (log). Controlla solo la condizione di spedizione: altri campi di testata che dividono la consegna non sono verificati.
- **Verifica automatica delle consegne**: all'apertura del Viaggio la verifica in SAP c'era gia'. Il link alla consegna apre SAP in un'altra scheda e la pagina non sa quando l'utente torna: un `t:timer` ricontrolla SAP ogni minuto finche' c'e' un'uscita merci da registrare, per al massimo 30 minuti dall'apertura o dall'ultima "Verifica consegne in SAP" (poi `duration` 0, timer fermo). Errori in silenzio (log), messaggio solo quando un'uscita merci risulta registrata.
- **Vettori importati da SAP**: "Importa Carrier da SAP" elenca i fornitori con ruolo Carrier (CRM010, `A_BusinessPartnerRole`) che sono anche fornitori (`A_Supplier`, nome) e non sono ancora vettori (neanche disattivati); "Abilita tutti (N)" o uno per uno. Pagina a due colonne: elenco dei vettori piu' alto a sinistra, ricerca e importazione a destra.
- **Residui di consegne parziali nel cruscotto**: colonna "Gia' sped." (arancione, con tooltip richiesto / consegnato / resta) quando la quantita' richiesta della schedulazione supera quella ancora da caricare (`SchedulazioneAperta.giaConsegnata`, dai dati che il connettore Public gia' legge: `ScheduleLineOrderQuantity` e `DeliveredQtyInOrderQtyUnit`). Il filtro di testo "parziale" le isola.

### Fido e divisione delle consegne (19/12)

- **Prove sul tenant (18-19/12)**: date di schedulazione diverse nello stesso BPM **non** dividono la consegna (prova con 685 + 687). Le divisioni viste erano per **itinerario** (426/427: stesso destinatario, ZI3008 e ZI3004). La PATCH della data richiesta di una schedulazione (API ordini V2, cookie di sessione + token) funziona e non cambia il numero della schedulazione, ma non serve: l'allineamento delle date non si fa. Le regole sull'itinerario le definiscono i funzionali con il cliente.
- **Fido controllato fino alla consegna**: oltre al controllo a "Disponibile per il carico", il Viaggio mostra un avviso rosso con gli ordini ancora da consegnare bloccati in SAP (`TotalCreditCheckStatus` B/C o blocco di consegna in testata), e "Crea consegne" lo ricontrolla prima di toccare SAP fermandosi con l'ordine nominato. Se SAP rifiuta comunque (il blocco puo' scattare alla scrittura del vettore sull'ordine, che fa ripetere il controllo del fido), l'app rilegge i blocchi della tappa e nomina l'ordine, con la risposta di SAP in coda: prima il messaggio VL/060 finiva su tutte le righe del BPM.
- **Sblocco**: app "Manage Documented Credit Decisions" (Release o Recheck); se la decisione documentata non c'e' (caso visto sulla 703), si alza il limite del cliente nel segmento di credito e si fa ripetere il controllo con una modifica all'ordine. In prospettiva: processo eWF del fido con `API_SLS_DOC_WITH_CREDIT_BLOCK`.
