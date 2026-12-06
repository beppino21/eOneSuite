# Suite e-One – Struttura distribuibile

**Stato:** bozza 0.2 – 4 dicembre 2026 (0.2: connettore comune S/4 Public esistente, modulo carico, personalizzazioni cliente fuori dal repository, database `eone`, forma degli script; decisioni S03–S09 del registro della suite). Fotografia della meta: come saranno il repository, gli artefatti e l'installazione quando la suite si potrà consegnare a un cliente. Non è un piano di lavoro dettagliato.

**Documenti collegati:** Regole della suite (R08, R11, R15, R18, R19, R23, R26); Suite e-One – Registro decisioni (S01–S09); Ciclo ordine ceramico – note (cap. 6, mappa dei moduli); Connettore Vendite; Coda eventi.

**Legenda:** ✔ esiste · ◐ esiste in parte o va spostato · ○ da fare

# 1. Repository `eOneSuite`

```
eOneSuite/
├─ pom.xml                         ✔ solo aggregatore (nessuno eredita la versione)
├─ README.md                       ✔ struttura e regole del repository
├─ docs/                           ✔ documenti della suite (Regole, Registro decisioni, Coda eventi, Connettore Vendite, note, questo)
│
├─ platform/                       versione propria: platform-x.y.z
│  ├─ eone-connect/                ✔ scheduler, punti di ripresa, coda mail, client OIDC, JSON
│  │                               ○ + coda eventi (outbox, sottoscrizioni, consegne)
│  ├─ eone-org/                    ○ schema eone_org: utenti, team, aree, società, divisioni, agente→clienti
│  ├─ eone-connector-api/          ○ sistemi di origine, evento documento, contratto delle scritture (R11, R12, R14, S06)
│  ├─ eone-connector-s4public/     ✔ S4System: OData V2/V4, CSRF, ETag, esiti fatto/respinto/incerto (S03)
│  │                                 usato dal carico; ewf-s4cloud lo adotterà in un passo pianificato
│  ├─ eone-connector-sap/          ◐ JCo R/3 e S/4 on-premise (oggi dentro ewf-sap)
│  ├─ eone-connector-fake/         ◐ finto sistema per i test (oggi RecordedTransport nei test del connettore e nei test di eWF)
│  ├─ eone-shell/                  ○ WAR: accesso unico, menu dei moduli, amministrazione eone_org
│  └─ kit/
│     ├─ keycloak/                 ○ realm eone di esempio, un client per modulo
│     ├─ sap-onpremise/            ◐ oggetti ABAP comuni (abapGit)
│     └─ s4public/                 ○ comunicazioni, utenti tecnici, campi di estensione
│
├─ ewf/                            versione propria: ewf-x.y.z
│  ├─ ewf-engine/                  ✔ motore dei processi
│  ├─ ewf-service/                 ✔ servizi applicativi
│  ├─ ewf-sap/                     ◐ resta solo la parte approvativa SAP (il resto va in platform)
│  ├─ ewf-s4cloud/                 ◐ idem per S/4 Public; passerà a eone-connector-s4public
│  ├─ ewfserver/                   ✔ WAR CaptainCasa
│  ├─ kit/                         ○ script DB, configurazione d'esempio, oggetti ABAP /EWF/, guida
│  ├─ docs/                        ✔ analisi, architettura, registro decisioni, lezioni
│  └─ deploy_ewfserver.bat         ✔ solo sviluppo (copia nel Tomcat locale)
│
├─ carico/                         versione propria: carico-x.y.z  (S04: il modulo dei carichi)
│  ├─ carico-core/                 ✔ Viaggio, BPM, righe, partite, colli; stati; stima imballi/pallet;
│  │                                 servizi; persistenza JDBC; script DB carico_core (S08)
│  ├─ carico-connector-s4public/   ✔ schedulazioni, stock, consegne al carico, uscita merci (sopra S4System)
│  ├─ carico-wms-rest/             ✔ API REST per il magazzino (FCS RFID e altri)
│  ├─ caricoserver/                ○ WAR CaptainCasa (cruscotto, Viaggi, BPM)
│  ├─ kit/                         ○
│  └─ docs/                        ✔ architettura e registro decisioni del modulo, stato del peso in TM
│
├─ vendite/                        ○ modulo Vendite ceramica (eTile NEXT nella suite)
│  ├─ vendite-core/                   partite, disponibilità e prenotazioni, carrello, fasi,
│  │                                  calendari di carico, job notturno (approntamenti e carichi: modulo carico, S04)
│  ├─ vendite-connector-*/            OrdiniVendita, Stock, Decisioni, Variazioni (S/4 Public, R/3, finto)
│  ├─ venditeserver/                  WAR CaptainCasa (cruscotti, carrello, calendari)
│  ├─ kit/  ·  docs/
│
├─ contestazioni/                  ○ modulo Contestazioni e resi (stessa forma)
└─ (portale-b2b/, wms/, …)         ○ moduli futuri, stessa forma
```

**Connettori (deciso, S03 e S04):** in `platform/` sta solo la parte comune per tipo di sistema (collegamento, autenticazione, client OData/JCo, esiti delle scritture, evento documento); le operazioni di dominio stanno nel modulo che le possiede. Per questo l'interfaccia `Spedizione` del Connettore Vendite è la porta `ConnettoreSap` del modulo carico, mentre `OrdiniVendita`, `Stock`, `Decisioni` e `Variazioni` andranno nei connettori del modulo Vendite. Così la piattaforma non conosce i domini (principio 6).

**Forma fissa di ogni modulo:** `<modulo>-core` · `<modulo>-connector-*` · `<modulo>server` (WAR) · `kit/` · `docs/`.

**Personalizzazioni del cliente (S05):** fuori da `eOneSuite`, in progetti `<cliente>-<modulo>` con repository propri (primo: `lamplast-carico`, `groupId` `it.eone.lamplast`). Dipendono dal modulo e ne implementano le porte; si compilano dopo `mvn install` della suite.

# 2. Dipendenze (solo verso il basso)

```
   ewfserver   caricoserver   venditeserver   contestazioniserver   eone-shell
       │             │              │                 │                 │
   ewf-*         carico-*       vendite-*      contestazioni-*          │
       └─────────────┴──────────────┴────────┬────────┴─────────────────┘
                                             ▼
                eone-connector-api / -s4public / -sap / -fake
                                             ▼
                             eone-org      eone-connect

   <cliente>-<modulo>  ──►  <modulo>-*   (fuori dal repository)
```

- Un modulo non dipende mai da un altro modulo: si parlano con la **coda eventi** o con servizi esposti (es. Vendite → carico, S04).
- Le approvazioni passano da eWF **via eventi** (R13), non con una dipendenza Maven.

# 3. Cosa produce la build

| Area | Artefatti |
| --- | --- |
| platform | JAR `eone-connect`, `eone-org`, `eone-connector-*`; WAR `eone-shell` |
| ewf | WAR `ewfserver` (con dentro i JAR della piattaforma che usa) |
| carico, vendite, contestazioni, … | JAR del modulo e un WAR per modulo |
| `<cliente>-<modulo>` | JAR (o WAR) del cliente, nel suo repository |

Comando unico dalla radice: `mvn clean install`. Rilascio per area con un tag Git (`platform-1.0.0`, `ewf-1.0.0`, `carico-1.0.0`).

# 4. Pacchetto di consegna

Un pacchetto per area, generato dalla build. Gli script del database hanno la stessa forma per ogni modulo (S08): ruoli, schema completo, migrazioni, permessi.

```
eone-platform-1.0.0.zip
├─ webapps/eone-shell.war
├─ db/        eone_connect.sql, eone_org.sql, migrazioni/
├─ keycloak/  realm-eone.json
├─ sap-onpremise/   (oggetti ABAP comuni)
├─ s4public/        (configurazione del tenant)
├─ config/    setenv di esempio (nomi delle variabili, mai i valori)
└─ LEGGIMI.md       sequenza di installazione e prova finale

eone-carico-1.0.0.zip
├─ webapps/caricoserver.war
├─ db/        carico_roles.sql, carico_schema_vX.Y.sql, carico_migrate_A_to_B.sql, carico_grants_app.sql
├─ s4public/        comunicazioni (consegne, stock, ordini di vendita)
├─ config/    setenv e properties di esempio
└─ LEGGIMI.md
```

eWF segue la stessa forma (`ewf_schema_vX.Y.sql`, `ewf_migrate_A_to_B.sql`, `ewf_grants_app.sql`, oggetti /EWF/ per on-premise).

Al cliente: **piattaforma + i moduli acquistati** (+ l'eventuale progetto `<cliente>-<modulo>`). Il deposito del codice (escrow) segue lo stesso taglio: `platform/` + le cartelle dei moduli comprati (R26).

# 5. Installazione presso il cliente

```
┌──────────────────── Server applicativo ────────────────────┐
│ Tomcat                                                      │
│   eone-shell.war  ewfserver.war  caricoserver.war  …        │
│   setenv: DB, IdP, sistemi di origine, SMTP, API magazzino  │  ← segreti solo qui (R16)
└───────────────┬───────────────────────┬────────────────────┘
                │                       │
   ┌────────────▼──────────┐   ┌────────▼────────────────────┐
   │ PostgreSQL: DB `eone` │   │ Identity provider            │
   │  eone_connect         │   │  Keycloak (realm eone)       │
   │  eone_org             │   │  o Entra ID / SAP IAS        │
   │  ewf_core             │   └──────────────────────────────┘
   │  carico_core   …      │
   │  owner + app per schema│
   └───────────────────────┘
                │ connettori
   ┌────────────▼──────────────────────────────┐
   │ S/4HANA Public (OData)  ·  R/3 (JCo/RFC)  │
   └───────────────────────────────────────────┘
```

- Un database `eone` per installazione, sviluppo compreso; le prove automatiche e delle migrazioni su `eone_test` (S07).
- Più WAR sullo stesso DB: lo scheduler esegue in ciascuno solo i job che ha registrato (✔ verificato il 1/12/2026).
- Alternativa: container o BTP con la stessa forma (un'immagine per WAR).

# 6. Dal punto di oggi alla meta

| # | Passo | Stato |
| --- | --- | --- |
| 1 | Repository unico, build aggregata | ✔ |
| 2 | Coda eventi in `eone-connect` | ○ |
| 3 | `eone-org` estratto da `ewf_org` (prima del modulo Vendite, C19) | ○ |
| 4 | `eone-connector-*`: `-s4public` fatto e usato dal carico; `-sap` da estrarre da `ewf-sap`; `ewf-s4cloud` da migrare | ◐ |
| 5 | `kit/` e pacchetto zip per eWF (primo modulo consegnabile) | ○ |
| 6 | `eone-shell` | ○ |
| 7 | Modulo carico (primo cliente Lamplast): nucleo, connettore, API magazzino, schema `carico_core` provato su PostgreSQL 18; mancano WAR, cruscotto e consegna con pesi effettivi (verifiche V1–V4) | ◐ |
| 8 | Modulo Vendite ceramica (dopo gli spike sul tenant di test) | ○ |
| 9 | Modulo Contestazioni e resi | ○ |

# 7. Punti da decidere

- Versione unica della piattaforma oppure una per ciascun JAR (proposta: unica).
- Pacchetti zip generati da Maven (assembly) oppure da uno script.
- Kit ABAP: abapGit nel repository oppure trasporti SAP a parte.
- Allineare la versione di `ewfserver` (0.0.1) con gli altri progetti eWF (0.1.0).
- Script dei ruoli per eWF (`ewf_roles.sql`), per completare la forma di S08.
