# Suite e-One – Registro delle decisioni

**Stato:** bozza 0.2 – 4 dicembre 2026. Prima stesura: riporta le due decisioni del capitolo 7.1 delle Regole
(S01, S02) e aggiunge quelle prese con il secondo modulo, il carico (S03–S09). 0.2: S10, il Freight Order del camion
lo crea il modulo carico (verificato sul tenant di test).

Raccoglie le scelte che valgono per **tutta la suite**, con il motivo e le alternative scartate. Le scelte di un
solo modulo stanno nel registro di quel modulo (eWF: "eWF – Registro delle decisioni"; carico:
`carico/docs/architettura-carico.md`, capitolo "Registro delle decisioni"). Una decisione si può rivedere: si
aggiunge una voce nuova che sostituisce la vecchia, senza cancellarla.

**Documenti collegati:** Suite e-One – Regole della suite; Suite e-One – Struttura distribuibile; Suite e-One –
Coda eventi; Connettore Vendite; Ciclo dell'ordine ceramico – note; Carico – Peso lordo TM, stato 2608.

# 1. Indice delle decisioni

| N. | Decisione | Data | Stato |
| --- | --- | --- | --- |
| S01 | Repository unico `eOneSuite` | 1/12/2026 | Valida (dalle Regole, 7.1) |
| S02 | Coda eventi comune in `eone_connect` | 1/12/2026 | Valida (dalle Regole, 7.1) |
| S03 | Connettore comune per S/4 Public in `platform/`, subito | 3/12/2026 | Valida; eWF lo adotterà in un passo pianificato |
| S04 | Il carico è **il** modulo dei carichi; Vendite gli parla con la coda eventi | 3/12/2026 | Valida |
| S05 | Personalizzazioni del cliente in progetti `<cliente>-<modulo>` fuori dal repository | 3/12/2026 | Valida; proposta come regola R27 |
| S06 | RFC "omnibus": contratto comune, su S/4 Public solo come eccezione | 3/12/2026 | Valida |
| S07 | Un database `eone` per installazione, anche in sviluppo; `eone_test` separato | 3/12/2026 | Valida |
| S08 | Kit del database di un modulo: ruoli, schema, migrazioni, permessi | 4/12/2026 | Valida |
| S09 | Trasporto: la suite prepara il carico, SAP genera consegna e FU | 4/12/2026 | Valida, precisata da S10 |
| S10 | Il Freight Order del camion lo crea il modulo carico e gli assegna le FU delle consegne | 4/12/2026 | Valida; verificata sul tenant di test |

# 2. Le decisioni

## S01 – Repository unico `eOneSuite`

| Voce | Contenuto |
| --- | --- |
| **Data** | 1/12/2026 |
| **Decisione** | Un solo repository `eOneSuite` con piattaforma e moduli (R26): versioni indipendenti per area, `pom.xml` radice solo aggregatore, dipendenze solo verso il basso, consegna al cliente per cartelle. |
| **Perché** | Le modifiche trasversali (la piattaforma nasce da eWF e cambia insieme a lui) si fanno e si provano in un solo passaggio. |
| **Scartato** | Un repository per modulo: rispecchiava meglio la vendita, ma rendeva lente le modifiche trasversali. |
| **Conseguenze** | Se un giorno servisse, una cartella si stacca in un repository suo con lo storico. Il codice del cliente non entra (S05). |

## S02 – Coda eventi comune

| Voce | Contenuto |
| --- | --- |
| **Data** | 1/12/2026 |
| **Decisione** | I moduli si parlano con una coda eventi comune in `eone_connect` (vedi "Suite e-One – Coda eventi"). |
| **Perché** | Un solo meccanismo affidabile per tutti i moduli invece di chiamate dirette (R09, R12). |
| **Scartato** | Chiamate dirette tra moduli. |
| **Conseguenze** | È la strada tra Vendite e carico (S04). |

## S03 – Connettore comune per S/4 Public in `platform/`, subito

| Voce | Contenuto |
| --- | --- |
| **Data** | 3/12/2026 |
| **Decisione** | Il collegamento a S/4HANA Cloud Public sta in `platform/eone-connector-s4public` (`S4System`): HTTP, CSRF, ETag, lettura V2/V4, scritture con esito esplicito **fatto / respinto / incerto**, credenziali da variabili d'ambiente `EONE_S4_<SISTEMA>_URL/USER/PASSWD`. Il carico lo usa dal primo giorno; `ewf-s4cloud` lo adotterà in un passo pianificato. |
| **Perché** | R11 senza deroghe. Il secondo modulo è il momento più economico per estrarre il connettore e mette alla prova la piattaforma senza toccare eWF. |
| **Scartato** | Un client OData proprio nel carico, da unificare dopo; spostare subito anche eWF (rischio inutile su un modulo funzionante). |
| **Conseguenze** | Nel frattempo il connettore accetta anche i nomi `EWF_S4_<SISTEMA>_*`. Un errore di rete o un 5xx durante una scrittura è sempre **incerto**, mai "non fatto". Alla migrazione di eWF si toglie il `Json` locale di `ewf-s4cloud`. |

## S04 – Il carico è il modulo dei carichi

| Voce | Contenuto |
| --- | --- |
| **Data** | 3/12/2026 |
| **Decisione** | Composizione del carico, approntamento, colli e creazione delle consegne al carico stanno nel modulo **carico** (`carico/`). Gli altri moduli (Vendite ceramica per primo) gli parlano con la coda eventi, non con chiamate dirette né leggendone le tabelle. |
| **Perché** | Un modulo non dipende da un altro (principio 6, R09): due implementazioni di consegne e carico divergerebbero. Il carico nasce ora per Lamplast e serve a ogni cliente che spedisce. |
| **Scartato** | Approntamenti e carichi dentro il modulo Vendite ceramica, come previsto nelle note del ciclo ordine (6.2). |
| **Conseguenze** | Nelle note del ciclo ordine, "approntamenti, carichi, calendari di carico" escono da Vendite ceramica. L'interfaccia `Spedizione` del Connettore Vendite ("crea consegne da un carico, prelievo, uscita merci") si realizza come porta del modulo carico (`ConnettoreSap` in `carico-core`, implementata in `carico-connector-s4public` sopra il connettore comune). I calendari di carico restano in Vendite per C21 (la quota si salva con prenotazione e posizione); il carico ne realizza gli slot e lo comunica con eventi (proposta nelle note del ciclo ordine, 3.2). |

## S05 – Personalizzazioni del cliente fuori dal repository

| Voce | Contenuto |
| --- | --- |
| **Data** | 3/12/2026 |
| **Decisione** | Il codice specifico di un cliente sta in un progetto `<cliente>-<modulo>` in un repository a parte (primo caso: `lamplast-carico`, `groupId` `it.eone.<cliente>`). Il progetto dipende dal modulo e ne implementa le porte (adattatori); il modulo non sa nulla del cliente. Proposta come **regola R27**. |
| **Perché** | Il prodotto resta consegnabile per cartelle (R26) e non contiene codice di un cliente; la personalizzazione ha i suoi tempi di rilascio. |
| **Scartato** | Cartelle cliente dentro `eOneSuite`; parametri e `if` per cliente nel modulo. |
| **Conseguenze** | Il progetto cliente si compila dopo `mvn install` del monorepo. Configurazione non segreta in un file esterno al WAR, segreti in variabili d'ambiente (R16): la configurazione Lamplast rifiuta password nel file. |

## S06 – RFC "omnibus" e mondo a servizi

| Voce | Contenuto |
| --- | --- |
| **Data** | 3/12/2026 |
| **Decisione** | Il contratto della RFC unica di eWF (`/EWF/ENGINE_DISPATCH`: operazione + chiave di idempotenza → OK / KO / UNKNOWN) diventa il **contratto comune** delle scritture verso i sistemi di origine. Su R/3 e S/4 on-premise resta la RFC. Su S/4 Public il "dispatcher" sta in Java, sopra le API standard del connettore comune. Un servizio HTTP custom in ABAP Cloud che faccia da omnibus si ammette **solo come eccezione documentata**, quando un'operazione non ha API standard. |
| **Perché** | Su Public le API standard sono il punto di estensione stabile e aggiornato da SAP; un omnibus custom sposterebbe in ABAP logica che va mantenuta a ogni release. Il contratto (esiti espliciti, idempotenza) è il valore vero della RFC e si conserva. |
| **Scartato** | Riprodurre su Public un servizio omnibus come regola generale. |
| **Conseguenze** | Ogni eccezione si scrive nel registro del modulo con il motivo e l'API mancante. Gli esiti `WriteResult` del connettore (DONE / REJECTED / UNCERTAIN) corrispondono a OK / KO / UNKNOWN di eWF. |

## S07 – Un database `eone` per installazione

| Voce | Contenuto |
| --- | --- |
| **Data** | 3/12/2026 |
| **Decisione** | Ogni installazione, **compreso lo sviluppo**, ha un database PostgreSQL `eone` con gli schemi comuni e uno schema per modulo (R08). Le prove automatiche e le prove delle migrazioni girano su un database **`eone_test`** separato (R10). Il database di sviluppo `ewf` è stato rinominato `eone`. |
| **Perché** | Il carico ha bisogno di `eone_connect` (scheduler, coda eventi) nello stesso database; due database avrebbero voluto dire due scheduler. Lo sviluppo deve somigliare alle installazioni dai clienti. |
| **Scartato** | Un database per modulo. |
| **Conseguenze** | Futuro assetto: `eone` su un PC in rete per lo sviluppo condiviso, `eone` e `eone_test` sul PC di ciascuno. I ruoli PostgreSQL sono dell'istanza: si creano una volta per istanza, con password diverse per ambiente. Sul database condiviso le migrazioni le esegue una sola persona, dopo averle provate su `eone_test`. |

## S08 – Kit del database di un modulo

| Voce | Contenuto |
| --- | --- |
| **Data** | 4/12/2026 |
| **Decisione** | Ogni modulo consegna i suoi script PostgreSQL con la stessa forma, eseguiti con `psql`: `<modulo>_roles.sql` (superutente, una volta: ruoli `<modulo>_owner` / `<modulo>_app` e schema vuoto, password passate come variabili psql); `<modulo>_schema_vX.Y.sql` (proprietario, database nuovo); `<modulo>_migrate_A_to_B.sql` (proprietario, database esistente); `<modulo>_grants_app.sql` (proprietario, dopo ogni installazione o migrazione: transazione unica, `REVOKE ALL` iniziale, lettura di tutto, scrittura solo di ciò che l'applicazione scrive davvero, `UPDATE` per colonna dove serve). |
| **Perché** | È la forma di eWF resa esplicita e ripetibile. Il `REVOKE` iniziale fa sparire anche dai database esistenti un permesso tolto in una versione nuova. |
| **Scartato** | Permessi sparsi nei blocchi `DO` delle singole versioni. |
| **Conseguenze** | Il proprietario non ha `CREATE` sul database: lo schema lo crea lo script dei ruoli (`CREATE SCHEMA IF NOT EXISTS` lo pretenderebbe anche a schema esistente). Primo modulo con questa forma: carico (schema `carico_core`, 4/12/2026). eWF ha già script, migrazioni e `ewf_grants_app.sql`; da verificare come sono stati creati `ewf_owner` / `ewf_app`, per aggiungere `ewf_roles.sql` se manca. |

## S09 – Trasporto: la suite prepara il carico, SAP genera i documenti

| Voce | Contenuto |
| --- | --- |
| **Data** | 4/12/2026 |
| **Decisione** | Il principio "SAP resta il sistema dei documenti" vale anche per il trasporto. La suite (modulo carico) compone il carico, sceglie mezzo e spedizioniere e guida l'approntamento con imballi e pesi propri. **A carico concluso** crea la consegna in SAP con quantità, partite e pesi effettivi; le FU nascono **dalla consegna**, il Freight Order del camion lo crea il modulo (S10) e TM serve per costi, tragitto e liquidazione al vettore, non per la pianificazione. |
| **Perché** | Su S/4 Public 2608 il peso della posizione d'ordine non si modifica (né key-user né ABAP Cloud), la costruzione delle FU non ha estensioni e sul Freight Order si modificano solo le righe locali (`RAP_TM_TOR/008`, verificato il 4/12/2026). La consegna è il primo documento SAP in cui la suite può portare il dato giusto. |
| **Scartato** | Freight Order come documento di carico (BPM); PATCH dei pesi su FO o FU; app esterna che scrive i pesi in TM. |
| **Conseguenze** | Risponde al punto aperto "Trasporto" delle note del ciclo ordine. Verificato il 4/12/2026: peso lordo scritto sulla posizione di consegna via API (PATCH con ETag), ripreso per intero dalla FU (FUBR delle consegne senza divisione) e dal Freight Order. Da verificare: creazione della consegna via API con partite e quantità (le consegne di prova sono state create a mano), assenza di FU dall'ordine sui nuovi ordini, quantità a zero nelle FU, pallet tramite HU (dettagli in `carico/docs/architettura-carico.md`). Da gestire: camion caricato con consegna non creabile (fido, blocchi), con controllo preventivo e sblocco del fido con eWF (R13). Trasferimenti e conto lavoro seguiranno dopo le decisioni organizzative del cliente. |

## S10 – Il Freight Order del camion lo crea il modulo carico

| Voce | Contenuto |
| --- | --- |
| **Data** | 4/12/2026 |
| **Decisione** | A carico concluso, dopo le consegne, il modulo carico crea **un Freight Order per Viaggio** con `CreateFreightOrder`, imposta vettore (`CarrierUUID`) e riferimento del Viaggio (`TranspOrdPartnerReference`), gli assegna le FU nate dalle consegne del Viaggio con `AssignFreightUnit` e, se serve, chiede il calcolo dei costi (`CalculateTransportationCharges`). I pesi **non** si scrivono su FU e FO: arrivano solo dalle consegne (S09). Precisa S09: la suite non pianifica e non scrive pesi in TM, ma crea il documento di trasporto del camion che ha composto. |
| **Perché** | Il Viaggio (un camion, più consegne) lo conosce solo la suite: la pianificazione automatica di TM raggrupperebbe con criteri suoi, e l'assegnazione a mano in Fiori ripeterebbe il lavoro già fatto nel BPM. Verificato il 4/12/2026 sul tenant di test: consegna 80000304 con peso scritto via API → una FU (FUBR delle consegne senza divisione) → FO 6600000305 creato dall'API (origine `AE`), vettore e riferimento impostati, FU assegnata, riga prodotto con il peso della consegna. |
| **Scartato** | Pianificazione automatica di TM; Freight Order creato e riempito a mano dall'operatore. |
| **Conseguenze** | Nel modulo carico torna una piccola integrazione TM (creazione del FO, assegnazione delle FU, riga veicolo), **senza** scrittura di pesi. Ogni azione sul FO richiede l'ETag aggiornato: si rilegge prima di ogni passo (412 altrimenti). Il riferimento del Viaggio nel FO rende la creazione ripetibile senza doppioni (si cerca prima di creare). Il mezzo (`TranspMeansOfTransport`) non si imposta in testata: targa e tipo di mezzo vanno sulla riga veicolo, che è una riga locale e quindi modificabile (da provare). Costi a zero sul tenant di test: mancano accordo e tariffe del vettore (configurazione). |

# 3. Documenti da allineare

| Documento | Cosa cambiare |
| --- | --- |
| Regole della suite | Capitolo 7.1: rimandare a questo registro. Aggiungere R27 (S05) dopo l'approvazione. In R10 citare la forma degli script (S08). |
| Struttura distribuibile | `platform/eone-connector-s4public` esistente (S03); modulo `carico/` con i suoi progetti; database `eone` (S07). |
| Connettore Vendite | `Spedizione` realizzata come porta del modulo carico (S04). |
| Ciclo dell'ordine ceramico – note | 6.2: approntamenti e carichi passano al modulo carico (S04); capitolo 8, punto "Trasporto": chiuso da S09. |
