# Connettore Vendite – inventario API e interfacce

**Stato:** bozza 0.3 – 4 dicembre 2026 (0.2: impegno MM per materiale-partita come alternativa al blocco fisico; spike 1 trasformato in confronto; 0.3: collocazione decisa – parte comune in `platform/eone-connector-s4public`, `Spedizione` nel modulo carico; consegne al carico con pesi effettivi e trasporto da consegna, S03, S04, S09). Prima stesura dall'analisi del ciclo dell'ordine ceramico. Le API sono state individuate su documentazione e note SAP: **niente è ancora provato sul tenant** (vedi capitolo 6), salvo dove indicato.

**A chi serve:** a chi disegna il modulo ordini della suite e a chi scrive le implementazioni per S/4HANA Public Cloud e R/3.

**Documenti collegati:** Ciclo dell'ordine ceramico – note di analisi; Suite e-One – Coda eventi tra moduli; Suite e-One – Regole della suite (R11, R12, R14, R24); Suite e-One – Registro decisioni (S03, S04, S06, S09); eWF – Registro delle decisioni (D03, D23); `carico/docs/architettura-carico.md`; Whiteboard "Suite e-One – mappa dei moduli" (https://claude.ai/artifact/6tZcfXcvEEF43M8fZZbVgs).

# 1. Metodo

L'inventario parte da **ciò che la suite deve fare in SAP**, non dal catalogo delle API. Per ogni operazione: il servizio su S/4 Public, l'equivalente su R/3 (BAPI standard o RFC da scrivere), i vincoli noti.

Architettura di riferimento: **S/4HANA Public Cloud**. Su R/3 ciò che manca si scrive come RFC nel namespace e-One.

# 2. Le operazioni

| # | Operazione della suite | S/4 Public | R/3 | Note |
| --- | --- | --- | --- | --- |
| 1 | Creare l'ordine con prezzo, data e partita imposti | `API_SALES_ORDER_SRV` (V2, SAP_COM_0109): inserimento profondo testata + posizioni + elementi di prezzo + schedule line | `BAPI_SALESORDER_CREATEFROMDAT2` | Vincoli al cap. 4 |
| 2 | Modificare una posizione (data, quantità, partita, motivo di rifiuto) | PATCH su posizione e schedule line, **V2** | `BAPI_SALESORDER_CHANGE` | In V4 (`API_SALESORDER`) le schedule line sono in sola lettura |
| 3 | Simulare l'ordine (controllo di prezzo e imposte prima della creazione) | API di simulazione dell'ordine | `BAPI_SALESORDER_SIMULATE` | Facoltativa: il prezzo lo calcola la suite |
| 4 | Leggere lo stock per partita | API di lettura dello stock materiale | RFC nostra | Conferma per il motore di disponibilità, non fonte primaria |
| 5 | Proteggere / liberare quantità di una partita | Due strade (vedi 3.3): **impegno MM** per materiale-partita con l'API dei documenti di prenotazione (creazione, PATCH quantità, cancellazione), oppure **stock bloccato** con `API_MATERIAL_DOCUMENT_SRV` (344 libero → bloccato, 343 ritorno) | Impegno: BAPI prenotazioni; blocco: `BAPI_GOODSMVT_CREATE` | Scelta dopo lo spike 1 |
| 6 | Creare le partite in SAP dall'anagrafica della suite | API delle partite (Batch) | RFC nostra | Gli attributi della partita restano nella suite |
| 7 | Creare le consegne al carico | `API_OUTBOUND_DELIVERY_SRV` (v0002) con riferimento all'ordine, in `$batch` | `BAPI_OUTB_DELIVERY_CREATE_SLS` | Vedi 3.2. **Le crea il modulo carico** (S04), a carico concluso, con quantità, partite e pesi effettivi (3.5) |
| 8 | Prelievo e uscita merci | Azioni dello stesso servizio, con ETag | `WS_DELIVERY_UPDATE` o RFC nostra | L'ETag rende l'uscita merci idempotente. Modulo carico |
| 9 | Trasferimento fra divisioni (fasi AX/TR) | Ordine di trasferimento via API OdA, oppure trasferimento 301 | BAPI OdA / `BAPI_GOODSMVT_CREATE` | Scelta da fare con i funzionali |
| 10 | Leggere i cambiamenti per le fasi | Polling su ordini, consegne, fatture (campi di ultima modifica) | RFC nostra con delta | Campi da verificare oggetto per oggetto |
| 11 | Approvazioni commerciali | `releaseApprovalRequest` / `rejectApprovalRequest` di `API_SALES_ORDER_SRV`; motivo con BAdI `SD_APM_SET_APPROVAL_REASON` | RFC nostra sul blocco | Schema "SAP trattiene, eWF decide" senza My Inbox |
| 12 | Fido | `API_SLS_DOC_WITH_CREDIT_BLOCK` (SAP_COM_0325): lettura, ricontrollo, rilascio, rifiuto | RFC nostra | Vedi 3.1 |
| 13 | Resi e note di credito | API resi cliente; API richieste di nota di credito (blocco Y8 rimovibile con PATCH) | BAPI documenti SD | Per le contestazioni |
| – | Fatturazione | Nessuna: la fa SAP con i suoi job; la suite legge | – | |
| – | Trasporto (FU, Freight Order, costi) | Nessuna chiamata dalla suite: FU e Freight Order nascono in SAP dalla consegna (S09) | – | Vedi 3.5 |

# 3. Scoperte che incidono sul disegno

## 3.1 Il fido si sblocca da fuori

Su Public esiste l'API *Sales Document with Credit Block – Read, Check, Release, Reject (A2X)*. Il fido diventa un processo eWF che chiude in SAP con un'API standard, come le approvazioni commerciali.

Rischio: una decisione di credito documentata (DCD) in stato bloccato può impedire il rilascio anche dopo la modifica del limite. Il connettore deve restituire un esito distinto ("rilascio non possibile") e il processo eWF deve prevederlo.

## 3.2 La guardia sulle consegne sta nella suite

Una nota SAP segnala che l'API delle consegne **crea consegne anche con blocco di consegna sulla posizione**, a differenza di VL01N. Un blocco in SAP non protegge da una consegna creata via API: il controllo "questa posizione si può caricare?" lo fa la suite prima della chiamata (decisione C15).

Per il resto l'API copre il bisogno: creazione con riferimento all'ordine; più consegne dallo stesso ordine con il batch request; uscita merci con ETag (senza: errori 412/428; ripetuta: respinta).

Il caso opposto va gestito dal modulo carico: **camion caricato e consegna non creabile** (fido, blocchi, ordine incompleto). Controllo preventivo quando il carico diventa disponibile, stato d'errore esplicito alla chiusura con possibilità di riprovare.

## 3.3 Proteggere in SAP la quantità prenotata dalla suite

Con l'ATP di SAP spento sugli ordini (C10), serve un meccanismo che impedisca a SAP di usare per altro la quantità di partita prenotata dalla suite. Due strade.

### A. Impegno MM per materiale-partita (come su R/3)

Un impegno per ogni materiale-partita con prenotazioni, riutilizzato: la quantità si aggiorna con PATCH, la riga si cancella (o si azzera) quando la partita non ha più prenotazioni. È l'equivalente degli impegni MM della soluzione All-in-one su R/3, compreso il comportamento standard (bloccare il versato non attribuito della partita) e la parametrizzazione dello sblocco.

- **Protezione logica, non fisica:** l'impegno non blocca lo stock, lo sottrae alla disponibilità **per chi fa il controllo disponibilità** con un ambito che include le prenotazioni (su Public l'ATP avanzato è sempre attivo; l'ambito si configura, SSCUI 101099; la disponibilità si controlla anche a livello di partita).
- **Non protegge** da movimenti manuali di magazzino (uscite, trasferimenti) fatti senza riferimento all'impegno: lì conta solo lo stock fisico.
- **Richiede l'ATP acceso** dove deve proteggere. Variante da provare: ATP **spento sugli ordini** (la promessa resta della suite, C10) e **acceso sulle consegne** con ambito che include le prenotazioni. In questo caso la suite riduce l'impegno **prima** di creare la propria consegna, altrimenti si blocca da sola.
- Dettagli pratici: tipo movimento e imputazione dell'impegno (su Public i tipi movimento custom danno problemi via API: meglio uno standard); protezione dal job di cancellazione degli impegni vecchi (data di fabbisogno lontana o configurazione apposita); comportamento a quantità zero.
- Pro: un oggetto per partita, nessun documento materiale per ogni variazione, nessun movimento al carico.

### B. Stock bloccato (344 / 343)

Trasferimento libero → bloccato (344) e ritorno (343) con l'API dei documenti materiale, anche per partita.

- **Protezione fisica:** lo stock bloccato non si consegna e non si movimenta come libero, da nessuno.
- L'ATP degli ordini può restare spento (C10 invariata).
- Contro: ogni blocco/sblocco è un **documento materiale** visibile nei report; al carico va fatto il 343 prima della consegna. Da contenere bloccando per partita (versato non attribuito), non per prenotazione.

### Criterio di scelta

Dipende da quanto il magazzino del cliente tipo lavora a mano nelle app SAP: se uscite e trasferimenti passano da consegne e WMS RFID, l'impegno (A) basta ed è più leggero; se il magazzino movimenta molto a mano, serve il blocco fisico (B). Domanda da girare anche ai colleghi che hanno seguito l'installazione R/3. La scelta si fa dopo lo spike 1.

## 3.4 La partita nell'ordine via API

Una nota SAP descrive un ordine creato via API con la partita nel payload e risultato **senza** partita. Causa non nota: va provato prima di contarci.

## 3.5 Pesi e trasporto: dalla consegna, non dall'ordine (verificato, 2608)

Sul tenant Lamplast (release 2608) il peso della posizione d'ordine non si modifica né con le BAdI key-user né con ABAP Cloud; la costruzione delle Freight Unit non ha estensioni; sul Freight Order si modificano solo le righe locali (`RAP_TM_TOR/008`). Il peso giusto (da imballo o pesato) entra in SAP **sulla consegna**, creata al carico; FU e Freight Order nascono dalla consegna e TM calcola costi e tragitto (S09). Restano da verificare: FU da consegna senza FU doppie dall'ordine, peso della FU uguale a quello della consegna, scrittura del peso sulla consegna (PATCH della posizione, imballaggio in HU o BAdI `LE_SHP_MODIFY_ITEM_WEIGHT_VOL`). Dettagli: "Carico – Peso lordo TM, stato 2608".

# 4. Vincoli dell'API ordini

- **Un ordine per change set** in `$batch`: niente creazione di più ordini in un'unica transazione.
- **Prezzo zero** non accettato in creazione (`ConditionRateValue` = 0): si crea e poi si fa PATCH. Rilevante per omaggi e campioni.
- **Condizioni statistiche** in sola lettura: il prezzo della suite va su una **condizione manuale** vera, configurata nello schema prezzi.
- **V2 per le schedule line** (V4 in sola lettura).

# 5. Interfacce intercambiabili

## 5.1 Regole

1. **Interfacce per capacità, non per oggetto SAP**, con vocabolario neutro (R14).
2. **Capacità dichiarate** da ogni implementazione, come `canAdd` in `DocumentAttachments` (D03): la suite sa in anticipo cosa un sistema non sa fare.
3. **Idempotenza della creazione:** l'id del carrello si scrive nell'ordine SAP (campo di estensione su Public, campo Z o riferimento su R/3); prima di ritentare una creazione in errore incerto si cerca per quell'id. È la chiave di idempotenza degli handler eWF applicata alla creazione.
4. **Tre implementazioni dal primo giorno:** S/4 Public (OData), R/3 (JCo), finta per i test (R24) con risposte reali salvate dal tenant, come il finto S/4 di `ewf-s4cloud` e `RecordedTransport` del connettore comune.
5. **Esiti espliciti:** fatto / respinto con motivo / incerto (come KO e UNKNOWN degli handler eWF; `WriteResult` DONE / REJECTED / UNCERTAIN nel connettore comune, S06). Un errore di rete durante una scrittura non è mai trattato come "non fatto".

## 5.2 Interfacce (prima ipotesi)

| Interfaccia | Operazioni | Capacità dichiarabili | Dove sta |
| --- | --- | --- | --- |
| `OrdiniVendita` | crea (con id esterno), modifica posizione, leggi, cerca per id esterno | prezzo imposto, partita in posizione | modulo Vendite |
| `Stock` | disponibile per partita, proteggi quantità, libera quantità | protezione per impegno, protezione per blocco fisico | modulo Vendite |
| `Spedizione` | crea consegne da un carico, prelievo, uscita merci | consegne multiple per posizione | **modulo carico** (porta `ConnettoreSap`, S04) |
| `Decisioni` | rilascia/respingi approvazione, rilascia/respingi fido, togli blocco fatturazione | rilascio approvazione da fuori, rilascio fido da fuori | da decidere: Vendite o eWF |
| `Variazioni` | eventi da un punto di ripresa in poi, nella forma comune R12 | – | modulo Vendite |

`Stock` espone "proteggi / libera", non "impegna" o "blocca": la strada (A o B) è una scelta dell'implementazione e della configurazione, non del modulo ordini.

**Collocazione (decisa, S03 e S04):** la parte comune per tipo di sistema (collegamento, autenticazione, client OData, CSRF, ETag, esiti delle scritture) sta in `platform/eone-connector-s4public`, già in uso. Le operazioni di dominio stanno nei connettori del modulo che le possiede (`<modulo>-connector-*`): `Spedizione` nel modulo carico, le altre nel modulo Vendite. eWF userà `Decisioni` per chiudere i suoi processi su ordini e fido: dove collocarla si decide quando si scrive.

# 6. Spike sul tenant di test

| # | Prova | Cosa decide |
| --- | --- | --- |
| 1 | **Confronto delle due protezioni sullo stesso materiale-partita:** (a) impegno MM per materiale-partita, poi tentativo di consegna creata fuori dalla suite (VL01N / app): viene fermata? (b) come (a) con ATP spento sugli ordini e acceso sulle consegne, ambito che include le prenotazioni; riduzione dell'impegno e consegna della suite; (c) uscita merci manuale sulla partita impegnata (cosa non protegge); (d) ciclo 344 → 343 → consegna → uscita merci come riferimento. Verificare anche tipo movimento e imputazione dell'impegno via API e il job di cancellazione degli impegni vecchi. | Strada A o B (3.3) e revisione di C10 |
| 2 | Gruppo di verifica senza ATP: ordine e consegna con data e quantità imposte | Decisione C10 |
| 3 | Partita nella posizione via API | Se la partita si scrive all'attribuzione o solo in consegna |
| 4 | Ordine con condizione manuale e id del carrello in un campo di estensione | Prezzo imposto e idempotenza |
| 5 | Consegne al carico: più ordini, destinatari diversi, più consegne per posizione, partite e **pesi effettivi** | Decisione C13; verifiche V3–V4 del modulo carico |
| 6 | Motivo di approvazione + `releaseApprovalRequest` / `rejectApprovalRequest`; modifica dopo l'approvazione | Approvazioni senza My Inbox |
| 7 | `API_SLS_DOC_WITH_CREDIT_BLOCK`: rilascio, rifiuto, caso DCD bloccata | Processo eWF del fido |
| 8 | Campi di ultima modifica su ordini, consegne, fatture | Polling delle fasi |

# 7. Punti aperti

| Tema | Domanda |
| --- | --- |
| Protezione della partita | Impegno (A) o blocco fisico (B)? Quanto il magazzino del cliente tipo movimenta a mano in SAP? |
| Trasferimenti fra divisioni | Ordine di trasferimento o movimento 301? |
| Eventi invece del polling | Gli eventi di business di SAP richiedono Event Mesh su BTP: si resta sul polling finché i volumi lo permettono? |
| R/3 | Elenco delle RFC nostre da scrivere (stock per partita, delta per le fasi, fido, blocco approvazione). |
| Autorizzazioni | Utente di comunicazione per scenario (0109, 0325, documenti materiale, prenotazioni, consegne): uno solo o separati per ridurre i permessi? |
| `Decisioni` | Nel modulo Vendite o in eWF, che le usa per chiudere i processi? |
