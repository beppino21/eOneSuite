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
3. **A carico concluso:** si crea la **consegna** in SAP con quantità, partite e pesi effettivi. FU e Freight
   Order nascono **dalla consegna**, non più dall'ordine di vendita: SAP torna al giro standard (consegna,
   DDT, uscita merci, costi del vettore).

TM non pianifica: mezzo e vettore li sceglie l'operatore nel BPM. TM serve per il **calcolo dei costi e del
tragitto** e per la liquidazione al vettore. Il trasporto varrà anche per le consegne di
**trasferimento** e di **conto lavoro**: il cliente le considera prioritarie, ma dipendono da modifiche
organizzative ancora da concordare (tempi previsti: mesi). Per ora il modulo copre le **vendite**.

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
                                  FU e Freight Order da consegna → costi e tragitto in TM
```

Il nucleo gestisce Viaggi, BPM, stati e cruscotto e parla solo con gli adattatori. Per un nuovo cliente o un
altro sistema SAP si sostituisce un adattatore, non il nucleo. L'app non chiama TM: FU e Freight Order li
genera SAP dalla consegna.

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

## Stati

Gli stati di preparazione riprendono quelli di R/3, divisi tra BPM e Viaggio: ogni destinatario si prepara
per conto suo, ma si carica un camion. Come in R/3 si può tornare indietro fino allo stato 3, mai oltre.

| Stato | Livello | Significato | Chi lo imposta |
|---|---|---|---|
| A / B / C | BPM | Stato di composizione (cruscotto 1), come in R/3 | Utente spedizioni |
| 0 | BPM | Quantità o partite non complete in stock E | Sistema (verifica stock) |
| 1 | BPM | Quantità e partite complete | Sistema (verifica stock) |
| 2 | BPM | Come in R/3, da confermare sul manuale | Da confermare |
| 3 | BPM | Prelievo preparato | Utente spedizioni |
| 4 | Viaggio | Disponibile per il carico: tutti i BPM allo stato 3 | Sistema |
| 5 | Viaggio | Carico in corso | FCS (inizio carico) |
| 6 | Viaggio | Camion chiuso: colli e pesi effettivi registrati | FCS (fine carico) |
| 7 | Viaggio | Consegne create e uscita merci registrata | App (dopo PostGoodsIssue) |

Un BPM senza imballo risolto resta in errore e blocca il passaggio del suo Viaggio allo stato 4.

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
| Stock E per partita | `API_MATERIAL_STOCK_SRV`, entità `A_MatlStkInAcctMod` | Da provare |
| Data schedulazione a oggi | `API_SALES_ORDER_SRV`, PATCH (un solo ordine per change set) | Da provare |
| Consegna da OdV, batch split, uscita merci | `API_OUTBOUND_DELIVERY_SRV_0002` (SAP_COM_0106) | Da provare (V4) |
| Peso effettivo sulla consegna | PATCH della posizione di consegna, imballaggio in HU, oppure BAdI `LE_SHP_MODIFY_ITEM_WEIGHT_VOL` | Da provare (V3) |
| Consegne di trasferimento e di conto lavoro | Da individuare | Da provare |
| Movimenti non da OdV | `API_MATERIAL_DOCUMENT_SRV` (SAP_COM_0108) | In uso in fcs-wms-bridge |
| Freight Unit (sola lettura, verifica) | `api_freightunit` (SAP_COM_0908, servizio `API_FREIGHTUNIT_G4BA`) | Verificata |
| Freight Order (sola lettura, verifica) | `api_freightorder` (SAP_COM_0905) | Verificata. La PATCH della riga prodotto è rifiutata: `RAP_TM_TOR/008`, solo righe locali |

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

## Consegna, TM e verifiche aperte

Il Freight Order non può fare da BPM e non può ricevere il peso giusto (verificato il 4 dicembre 2026):
sulle righe prodotto il dato appartiene alla Freight Unit, e il FO accetta modifiche solo sulle righe locali
(`RAP_TM_TOR/008 – CRUD operations allowed only for local items`). Il peso giusto deve quindi arrivare in SAP
sulla **consegna**, da cui nascono FU e FO.

Verifiche prima dello sviluppo:

- [ ] **V1 – FU da consegna:** rilevanza al trasporto spostata dall'ordine alla consegna (configurazione,
  collega funzionale), senza FU doppie da ordine e da consegna
- [ ] **V2 – Peso della FU:** la FU nata dalla consegna prende il peso della consegna; FUBR senza divisione
  per pallet EPL da MARM
- [ ] **V3 – Peso sulla consegna:** quale strada funziona tra PATCH della posizione via API, imballaggio in HU
  con materiali d'imballo, BAdI `LE_SHP_MODIFY_ITEM_WEIGHT_VOL`
- [ ] **V4 – Creazione della consegna via API:** dalle posizioni d'ordine, con quantità e partite effettive;
  uscita merci nello stesso giro o subito dopo
- [ ] **V5 – Trasferimenti e conto lavoro (rinviata):** quali documenti di origine, con quale API si leggono
  e da quale si crea la consegna. Dopo le decisioni organizzative del cliente
- [ ] Il calcolo dei costi in TM usa il peso del Freight Order nato dalla consegna
- [ ] Peso lordo del materiale di test corretto a 1,040 (oggi 1.040, fattore 1.000)
- [ ] Anagrafica A62915: peso netto 2.000 per KG (errore di caricamento), verificare gli altri materiali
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

## Registro delle decisioni

| Data | Decisione | Motivo |
|---|---|---|
| 4 dic 2026 | Flusso: cruscotto → Viaggio con mezzo e spedizioniere → BPM fino al carico → **consegna a carico concluso**, FU e Freight Order **da consegna** | Il FO non può fare da BPM né ricevere il peso giusto. Con la consegna SAP torna standard e i pesi giusti (effettivi) entrano alla fonte |
| 4 dic 2026 | L'app non chiama più TM. Tolti `carico-tm`, `FreightUnitLookup`, l'interfaccia `Trasporti`, i riferimenti a FU e FO nel modello e le colonne `freight_order_uuid` / `freight_unit_uuid` (schema 0.1 mai rilasciato: corretto senza migrazione) | TM resta in SAP per costi, tragitto e liquidazione; non pianifica. Un costo stimato per la composizione si aggiungerà quando servirà davvero |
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
