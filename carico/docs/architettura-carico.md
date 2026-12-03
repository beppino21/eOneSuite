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
 Risolutore Regole di  Magazzino  Connettore Trasporti   Stampe
 imballi    compati-   (REST)     SAP        (opzionale)
            bilità
    │         │          │          │         ┆
    ▼         ▼          ▼          ▼         ▼
 tabella    regole     FCS RFID   S/4HANA    SAP TM
 imballi    cliente               Cloud PE   (Freight Order)
 cliente                          (OData)
```

Il nucleo gestisce Viaggi, BPM, stati e cruscotto e parla solo con gli adattatori. Per un nuovo cliente o un
altro sistema SAP si sostituisce un adattatore, non il nucleo. TM è tratteggiato perché opzionale.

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
      carico-connector-s4public   it.eone.carico.connector.s4public  (ConnettoreSapPe, FreightUnitLookup)
      carico-tm                   it.eone.carico.tm                  (TmTrasporti)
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
| Viaggio | (nuovo: groupage) | id_viaggio | Data carico, vettore, vettore 2, automezzo, targa, targa rimorchio, container, sigilli, VGM, stato carico 4–7, UUID Freight Order (opzionale) |
| BPM | ZFCS_BPMK | id_bpm | Viaggio, committente, destinatario, stato A/B/C, stato preparazione 0–3, note, errori |
| Riga BPM | ZFCS_BPMP | id_bpm, riga | OdV, posizione, schedulazione, materiale, quantità, imballo risolto, pallet stimati, peso lordo stimato, UUID Freight Unit |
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
| Trasporti (`Trasporti`) | Percorso, costo stimato ed effettivo | TM via API Freight Order (opzionale) | Tariffe interne per chi non ha TM |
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
| Consegna da OdV, batch split, uscita merci | `API_OUTBOUND_DELIVERY_SRV_0002` (SAP_COM_0106) | Da provare |
| Movimenti non da OdV | `API_MATERIAL_DOCUMENT_SRV` (SAP_COM_0108) | In uso in fcs-wms-bridge |
| Freight Unit da ordine | `api_freightunit` (SAP_COM_0908, servizio `API_FREIGHTUNIT_G4BA`) | Verificata |
| Freight Order | `api_freightorder` | Metadata analizzato, PATCH da provare |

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

## TM opzionale e test aperti

TM è un modulo attivabile per configurazione (`tm.attivo`). Per Lamplast si attiva quando la PATCH del peso
sul Freight Order sarà verificata. Corrispondenza: il Viaggio è il Freight Order, con una tappa per
destinatario. Le FU nascono solo per quantità confermate, quindi il Freight Order si crea quando il Viaggio
arriva allo stato 4.

La regola di costruzione delle FU (FUBR) va modificata. Oggi divide per pallet EPL secondo MARM: 2.000 kg
diventano FU da 750 + 750 + 500. Senza divisione per pallet si ottiene una FU per schedulazione, coerente con
la riga BPM; pallet e peso li calcola l'app.

- [ ] PATCH di `TranspOrdItemGrossWeight` su una riga prodotto del Freight Order: accettata e mantenuta?
- [ ] PATCH di `TranspOrdItemQuantity` in EPL, se le tariffe dei vettori sono a pallet
- [ ] `CalculateTransportationCharges` usa il peso aggiornato?
- [ ] Una modifica in VA02 sovrascrive il peso sul Freight Order?
- [ ] Ordine con due schedulazioni: compare `100002`?
- [ ] Peso lordo del materiale di test corretto a 1,040 (oggi 1.040, fattore 1.000)
- [ ] FUBR senza divisione per pallet: verificare chi altro usa le unità EPL in MARM
- [ ] Ripartizione del costo del Freight Order sulle righe d'ordine, leggibile via API o CDS?
- [x] Peso della posizione d'ordine modificabile da ABAP Cloud? **No** in 2608 (sola lettura via EML), vedi `peso-lordo-tm-stato-2608.md`
- [ ] Behavior definition `I_SalesOrderTP`: `ItemGrossWeight` in sola lettura fissa o per stato del documento?
- [ ] Anagrafica A62915: peso netto 2.000 per KG (errore di caricamento), verificare gli altri materiali
- [ ] Parametri della BAdI `LE_SHP_MODIFY_ITEM_WEIGHT_VOL` (peso effettivo sulla consegna)
- [ ] Tariffe dei vettori: a peso, a pallet o a camion completo?

## Registro delle decisioni

| Data | Decisione | Motivo |
|---|---|---|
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
