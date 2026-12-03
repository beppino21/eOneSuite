# Suite e-One – Struttura distribuibile

**Stato:** bozza 0.1 – 2 dicembre 2026. Fotografia della meta: come saranno il repository, gli artefatti e l'installazione quando la suite si potrà consegnare a un cliente. Non è un piano di lavoro dettagliato.

**Documenti collegati:** Regole della suite (R08, R11, R15, R18, R19, R23, R26); Ciclo ordine ceramico – note (cap. 6, mappa dei moduli); Connettore Vendite; Coda eventi.

**Legenda:** ✔ esiste · ◐ esiste in parte o va spostato · ○ da fare

# 1. Repository `eOneSuite`

```
eOneSuite/
├─ pom.xml                         ✔ solo aggregatore (nessuno eredita la versione)
├─ README.md                       ✔ struttura e regole del repository
├─ docs/                           ✔ documenti della suite (Regole, Coda eventi, Connettore Vendite, note, questo)
│
├─ platform/                       versione propria: platform-x.y.z
│  ├─ eone-connect/                ✔ scheduler, punti di ripresa, coda mail, client OIDC
│  │                               ○ + coda eventi (outbox, sottoscrizioni, consegne)
│  ├─ eone-org/                    ○ schema eone_org: utenti, team, aree, società, divisioni, agente→clienti
│  ├─ eone-connector-api/          ○ sistemi di origine, evento documento, vocabolario neutro (R11, R12, R14)
│  ├─ eone-connector-s4public/     ◐ OData S/4 Public (oggi dentro ewf-s4cloud)
│  ├─ eone-connector-sap/          ◐ JCo R/3 e S/4 on-premise (oggi dentro ewf-sap)
│  ├─ eone-connector-fake/         ◐ finto sistema per i test (oggi nei test di eWF)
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
│  ├─ ewf-s4cloud/                 ◐ idem per S/4 Public
│  ├─ ewfserver/                   ✔ WAR CaptainCasa
│  ├─ kit/                         ○ script DB, configurazione d'esempio, oggetti ABAP /EWF/, guida
│  ├─ docs/                        ✔ analisi, architettura, registro decisioni, lezioni
│  └─ deploy_ewfserver.bat         ✔ solo sviluppo (copia nel Tomcat locale)
│
├─ vendite/                        ○ modulo Vendite ceramica (eTile NEXT nella suite)
│  ├─ vendite-core/                   partite, disponibilità e prenotazioni, carrello, fasi,
│  │                                  approntamenti, carichi, calendari, job notturno
│  ├─ vendite-connector-*/            implementazioni del Connettore Vendite (S/4 Public, R/3, finto)*
│  ├─ venditeserver/                  WAR CaptainCasa (cruscotti, carrello, calendari)
│  ├─ kit/  ·  docs/
│
├─ contestazioni/                  ○ modulo Contestazioni e resi (stessa forma)
└─ (portale-b2b/, wms/, …)         ○ moduli futuri, stessa forma
```

\* **Da decidere:** il Connettore Vendite sta in `platform/` (come dice la nota, cap. 6.1) o dentro `vendite/` (come oggi `ewf-sap` sta dentro `ewf/`). Proposta: in `platform/` solo la parte comune per tipo di sistema (collegamento, autenticazione, client OData/JCo, evento documento); le operazioni di vendita (`OrdiniVendita`, `Stock`, `Spedizione`, …) nel modulo che le usa. Così la piattaforma non conosce i domini (principio 6).

**Forma fissa di ogni modulo:** `<modulo>-core` · `<modulo>-connector-*` · `<modulo>server` (WAR) · `kit/` · `docs/`.

# 2. Dipendenze (solo verso il basso)

```
   ewfserver   venditeserver   contestazioniserver   eone-shell
       │             │                 │                 │
   ewf-*         vendite-*       contestazioni-*         │
       └─────────────┴────────┬────────┴─────────────────┘
                              ▼
     eone-connector-api / -s4public / -sap / -fake
                              ▼
                  eone-org      eone-connect
```

- Un modulo non dipende mai da un altro modulo: si parlano con la **coda eventi** o con servizi esposti.
- Le approvazioni passano da eWF **via eventi** (R13), non con una dipendenza Maven.

# 3. Cosa produce la build

| Area | Artefatti |
| --- | --- |
| platform | JAR `eone-connect`, `eone-org`, `eone-connector-*`; WAR `eone-shell` |
| ewf | WAR `ewfserver` (con dentro i JAR della piattaforma che usa) |
| vendite, contestazioni, … | un WAR per modulo |

Comando unico dalla radice: `mvn clean install`. Rilascio per area con un tag Git (`platform-1.0.0`, `ewf-1.0.0`, `vendite-1.0.0`).

# 4. Pacchetto di consegna

Un pacchetto per area, generato dalla build:

```
eone-platform-1.0.0.zip
├─ webapps/eone-shell.war
├─ db/        eone_connect.sql, eone_org.sql, migrazioni/
├─ keycloak/  realm-eone.json
├─ sap-onpremise/   (oggetti ABAP comuni)
├─ s4public/        (configurazione del tenant)
├─ config/    setenv di esempio (nomi delle variabili, mai i valori)
└─ LEGGIMI.md       sequenza di installazione e prova finale

eone-ewf-1.0.0.zip
├─ webapps/ewfserver.war
├─ db/        ewf_core.sql, ewf_org→eone_org, migrazioni/
├─ sap-onpremise/   oggetti /EWF/
├─ s4public/        comunicazioni, BAdI, campi di estensione
├─ config/    setenv di esempio
└─ LEGGIMI.md
```

Al cliente: **piattaforma + i moduli acquistati**. Il deposito del codice (escrow) segue lo stesso taglio: `platform/` + le cartelle dei moduli comprati (R26).

# 5. Installazione presso il cliente

```
┌──────────────── Server applicativo ────────────────┐
│ Tomcat                                              │
│   eone-shell.war   ewfserver.war   venditeserver.war│
│   setenv: DB, IdP, sistemi di origine, SMTP         │  ← segreti solo qui (R16)
└───────────────┬───────────────────────┬────────────┘
                │                       │
   ┌────────────▼──────────┐   ┌────────▼────────────────────┐
   │ PostgreSQL (1 DB)     │   │ Identity provider            │
   │  eone_connect         │   │  Keycloak (realm eone)       │
   │  eone_org             │   │  o Entra ID / SAP IAS        │
   │  ewf_core             │   └──────────────────────────────┘
   │  vendite_core   …     │
   │  owner + app per schema│
   └───────────────────────┘
                │ connettori
   ┌────────────▼──────────────────────────────┐
   │ S/4HANA Public (OData)  ·  R/3 (JCo/RFC)  │
   └───────────────────────────────────────────┘
```

- Più WAR sullo stesso DB: lo scheduler esegue in ciascuno solo i job che ha registrato (✔ verificato il 1/12/2026).
- Alternativa: container o BTP con la stessa forma (un'immagine per WAR).

# 6. Dal punto di oggi alla meta

| # | Passo | Stato |
| --- | --- | --- |
| 1 | Repository unico, build aggregata | ✔ |
| 2 | Coda eventi in `eone-connect` | ○ |
| 3 | `eone-org` estratto da `ewf_org` (prima del modulo Vendite, C19) | ○ |
| 4 | `eone-connector-*` estratti da `ewf-sap` / `ewf-s4cloud` | ○ |
| 5 | `kit/` e pacchetto zip per eWF (primo modulo consegnabile) | ○ |
| 6 | `eone-shell` | ○ |
| 7 | Modulo Vendite ceramica (dopo gli spike sul tenant di test) | ○ |
| 8 | Modulo Contestazioni e resi | ○ |

# 7. Punti da decidere

- Dove sta il Connettore Vendite (vedi la nota al capitolo 1).
- Versione unica della piattaforma oppure una per ciascun JAR (proposta: unica).
- Pacchetti zip generati da Maven (assembly) oppure da uno script.
- Kit ABAP: abapGit nel repository oppure trasporti SAP a parte.
- Allineare la versione di `ewfserver` (0.0.1) con gli altri progetti eWF (0.1.0).
