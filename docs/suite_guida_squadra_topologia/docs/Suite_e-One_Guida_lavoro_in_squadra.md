# Suite e-One – Guida al lavoro in squadra sul repository

**Stato:** bozza 0.1 – 29 dicembre 2026. Prima stesura, per il passaggio della manutenzione e dello sviluppo di eWF a una collega.

**A chi serve:** a chi entra nello sviluppo della suite (per prima la collega che prende in carico eWF), e a Giuseppe per i passi da fare prima che arrivi.

**Documenti collegati:** README del repository; Suite e-One – Regole della suite; Suite e-One – Registro decisioni (S01, S07, S08, S21); Suite e-One – Struttura distribuibile; `ewf/ewfserver/README.md`; eWF – Identity provider e SSO.

---

## 1. Il quadro in breve

- **Un solo repository:** `https://github.com/beppino21/eOneSuite` (S01). Dentro: `platform/` (piattaforma comune: `eone-connect`, `eone-anagrafiche`, `eone-connector-s4public`, `eone-web`), `ewf/` (eWF: `ewf-engine`, `ewf-service`, `ewf-sap`, `ewf-s4cloud`, `ewfserver`), `carico/` (Preparazione carico), `docs/` (documenti della suite).
- **I progetti dei clienti stanno fuori**, in repository propri (S05): per esempio `lamplast-carico`.
- **Il `pom.xml` alla radice è solo un aggregatore:** compila tutto con un comando, ma nessun progetto eredita da lui; ogni area ha la sua versione.
- **Dipendenze solo verso il basso:** i moduli usano la piattaforma, la piattaforma non conosce i moduli, un modulo non dipende da un altro. È la regola che più conta quando si lavora in due: una modifica in `platform/` può rompere eWF **e** il carico.
- **Da leggere prima di toccare il codice:** Regole della suite, Registro decisioni, README di `ewfserver`.

---

## 2. Prima che la collega inizi (a cura di Giuseppe)

| # | Attività | Perché |
| --- | --- | --- |
| 1 | **Un ramo principale unico.** Oggi esistono `master` e `eonesuite`, e il lavoro sta su `eonesuite`. Portare `eonesuite` su `master` (merge) e da lì lavorare solo con `master` come tronco. | Due persone devono partire dallo stesso punto. |
| 2 | **Spostare il repository in un'organizzazione GitHub di e-One** (consigliato), oppure almeno invitare la collega come collaboratrice (Settings → Collaborators, ruolo *Write*). | Il codice di prodotto non dovrebbe dipendere da un account personale. |
| 3 | **Proteggere `master`** (Settings → Branches → regola su `master`): nessun push diretto, modifiche solo con pull request approvata. | Il tronco resta sempre compilabile. |
| 4 | **Completare il `.gitignore`** (vedi 6.6) e aggiungere un `.gitattributes` per i fine riga. | Evita file locali e differenze fantasma nei commit. |
| 5 | **Preparare il database di partenza**: un dump del database di sviluppo `eone` (vedi 5.1). | È il modo più rapido e sicuro di avere un ambiente uguale. |
| 6 | **Passare le credenziali** di sviluppo (utente di comunicazione del tenant S/4 Public di test, utente RFC di `EWF_DEV`, VPN) con un canale sicuro, mai in chiaro per mail o chat (R16). | Segreti solo nelle variabili d'ambiente. |
| 7 | **Decidere chi legge le code SAP** in sviluppo (vedi 6.3). | Due installazioni che leggono la stessa coda si rubano i documenti. |

---

## 3. Accessi da avere

| Cosa | A cosa serve | Note |
| --- | --- | --- |
| Account GitHub con verifica in due passaggi | Accesso al repository | Invito di Giuseppe (2.2) |
| Token di accesso personale GitHub | Push e pull da Eclipse | Si usa al posto della password in EGit; scadenza e permessi limitati al repository |
| VPN verso il sistema S/4 Private / R/3 di sviluppo | Coda degli avvii `/EWF/START_Q`, schede, allegati | Senza VPN il job della coda segnala "SAP non raggiungibile" |
| Utente RFC per la destinazione `EWF_DEV` | Collegamento JCo | Password solo in `EWF_SAP_EWF_DEV_PASSWD` |
| Utente di comunicazione del tenant S/4 Public di test | OdA da S/4 Public (`S4DEV`) | Password solo in `EWF_S4_S4DEV_PASSWD`; si lavora **solo** sul tenant di test |
| Utente SAP GUI / Fiori | Prove funzionali | |

---

## 4. Il PC di sviluppo

Conviene **replicare gli stessi percorsi di Giuseppe**: alcuni script li contengono, e percorsi uguali evitano modifiche locali da non committare.

| Componente | Dove | Note |
| --- | --- | --- |
| Toolset CaptainCasa **20261019** | `C:\CC_20261019_eOneSuite` | Contiene il JDK (`server\jdk`, Java 25) e Tomcat 11 (`server\tomcat`), porta 50000 |
| Eclipse con **EGit** e **m2e** | a scelta | Maven si usa da Eclipse: non serve installarlo in Windows |
| Repository | `C:\cc_eone\eOneSuite` | Tutti i repository e-One sotto `C:\cc_eone\` |
| PostgreSQL **18** | locale, porta 5432 | Con `psql` nel PATH (serve per gli script dei ruoli); DBeaver o pgAdmin per il resto |
| SAP JCo | `C:\eone\SAPJCo` | `sapjco3.jar` (nome originale) **in `tomcat\lib`**, `sapjco3.dll` raggiungibile dal `java.library.path` (cartella nel PATH di Tomcat) |
| Configurazione di eWF | `C:\eone\ewf\config.properties` | Da `ewf/ewfserver/config.properties.esempio.txt`; **niente password** nel file |
| Segreti | `C:\CC_20261019_eOneSuite\server\tomcat\bin\setenv.bat` | Mai nel repository |
| Keycloak (facoltativo) | `C:\keycloak-…` | Solo per provare l'accesso unico; senza `EWF_OIDC_ISSUER` eWF usa il proprio login |

**Variabili di `setenv.bat`** (solo i nomi; i valori li fornisce Giuseppe): `EWF_DB_PASSWORD`, `EWF_SAP_EWF_DEV_PASSWD`, `EWF_S4_S4DEV_PASSWD`, `EWF_OIDC_CLIENT_SECRET` (se si usa Keycloak), `EONE_SMTP_PASSWORD` (se si provano le mail). Ricordare che il file di configurazione **vince** sulle variabili d'ambiente per tutto ciò che non è un segreto.

---

## 5. Primo avvio

### 5.1 Database

Ognuno ha **il proprio** database `eone` per lavorare e un `eone_test` per le prove automatiche (S07). Il database condiviso su un PC in rete verrà dopo.

**Consigliato per il primo giorno: il dump di Giuseppe.**

1. Creare i ruoli (sono dell'istanza, non del database), ciascuno con la propria password locale: `eone_owner`, `ewf_owner`, `ewf_app`, `carico_owner`, `carico_app`. Gli script `*_roles.sql` dei moduli lo fanno (con psql); per eWF lo script dei ruoli manca ancora (punto aperto di S08) e i due ruoli si creano a mano con `CREATE ROLE … LOGIN PASSWORD …`.
2. Creare il database vuoto `eone` e ripristinare il dump di Giuseppe (`pg_restore` o pgAdmin → Restore).
3. Controllare i proprietari con la query di S21: ogni schema e le sue tabelle devono avere lo stesso proprietario, con `USAGE`.

**Installazione pulita (dagli script)**, quando servirà: per ogni area l'ordine di S08 — ruoli (superutente), schema completo o migrazioni (proprietario), permessi (`*_grants_app.sql`, proprietario). Per `eone_connect`: `eone_connect_roles.sql` e `eone_connect_grants_app.sql` (S21).

### 5.2 Clone e import in Eclipse

1. Vista **Git Repositories** → *Clone a Git repository* → URL `https://github.com/beppino21/eOneSuite.git`, utente GitHub e token come password, ramo `master`, destinazione `C:\cc_eone\eOneSuite`.
2. **File → Import → Maven → Existing Maven Projects**, cartella `C:\cc_eone\eOneSuite`: si selezionano tutti i progetti.
3. Su tutti i progetti: **Maven → Update Project**.
4. Sul `pom.xml` della radice: **Run As → Maven install**. Deve finire con *BUILD SUCCESS* per tutti i progetti.

### 5.3 eWF in Tomcat

1. Copiare `config.properties.esempio.txt` in `C:\eone\ewf\config.properties` e adattarlo: database `jdbc:postgresql://localhost:5432/eone`, utente `ewf_app`, destinazione SAP, `EWF_APP_BASE_URL=http://localhost:50000/ewfserver`.
2. Mettere i segreti in `setenv.bat` (4).
3. Dopo la build: `ewf\deploy_ewfserver.bat` copia la webapp in Tomcat. Il Deploy del Toolset CaptainCasa **non** porta le classi e i jar costruiti da Maven: si usa sempre lo script.
4. Avviare Tomcat e aprire `http://localhost:50000/ewfserver/Outest.risc`.
5. Nella console di Tomcat devono comparire `[EwfApp] Avviato: …`, `Scheduler avviato…` e `[JobHost] Job avviati…`. Una riga `[Scheduler] Job … non eseguito` indica un problema del database o dei permessi: va letta subito.

**Solo le pagine** (package `it.eone.ewf.ewfserver.view`) vanno in hot deploy dal designer. Per tutto il resto: build Maven, script di deploy, riavvio.

---

## 6. Regole per lavorare in due

### 6.1 Chi fa cosa

| Area | Responsabile | Regola |
| --- | --- | --- |
| `ewf/` (codice, pagine, script del DB, documenti di eWF in `ewf/docs`) | la collega | Decide e approva lei; Giuseppe rivede quando la modifica tocca contratti usati da altri moduli (eventi, approvazioni per conto di altri moduli) |
| `platform/` | in comune | **Ogni modifica con pull request rivista dall'altro**: tocca eWF, il carico e i moduli futuri |
| `carico/`, `vendite/` e moduli nuovi | Giuseppe (per ora) | |
| `docs/` della suite e Registro decisioni (voci S..) | Giuseppe | La collega propone, una decisione di suite si registra insieme |

### 6.2 Il flusso di ogni modifica

1. **Prima di iniziare:** `master` aggiornato (*Pull*), poi un ramo nuovo: `ewf/<breve-descrizione>` (es. `ewf/sostituzioni-scadute`), `platform/<…>`, `vendite/<…>`.
2. **Commit piccoli e frequenti**, ciascuno che compila. Messaggio in italiano con l'area davanti: `ewf: chiusura automatica delle sostituzioni scadute`.
3. **Push del ramo** e **pull request** verso `master` su GitHub, con una descrizione breve: cosa cambia, come si prova, script del DB da eseguire, chiavi di configurazione nuove (scritte a parte, con le righe da aggiungere).
4. **Revisione** dell'altro quando la regola 6.1 lo prevede; poi *merge* su GitHub e cancellazione del ramo.
5. **Dopo il merge:** chi ha altri rami aperti li aggiorna con `master`.

I commit e i push li fa sempre una persona dal proprio Eclipse: nessun automatismo pubblica sul repository.

### 6.3 Le code SAP: una sola installazione per sistema

La coda degli avvii `/EWF/START_Q` e il polling degli OdA S/4 sono **consumati da chi li legge per primo**. Se due installazioni di eWF (quella di Giuseppe e quella della collega, ciascuna con il proprio database) leggono la stessa coda di `EWF_DEV`, i documenti si dividono a caso tra i due database e nessuno vede tutto.

- In sviluppo **una sola installazione legge** ogni sistema SAP: quella concordata (2.7).
- Le altre impostano `EWF_JOBS_ENABLED=false` (attenzione: spegne **tutti** i job di eWF su quell'istanza) oppure non configurano la destinazione (`EWF_SAP_DEST` vuoto: eWF parte senza SAP).
- Chi non legge la coda prova gli avvii con il simulatore o con documenti creati apposta, coordinandosi.

### 6.4 Database: numeri di versione e migrazioni

- Lo schema di eWF ha una versione (oggi **0.18**). Una modifica allo schema = uno script `ewf_migrate_0.18_to_0.19.sql` + lo schema completo nuovo + `ewf_grants_app.sql` aggiornato.
- **Il numero si prenota** prima di scrivere lo script (nella pull request o in una issue): due persone che creano entrambe la 0.19 producono due migrazioni incompatibili.
- Le migrazioni si provano su `eone_test` prima che sul proprio `eone`. Sul futuro database condiviso le esegue una sola persona (S07).
- Le tabelle hanno **lo stesso proprietario dello schema** (S21); dopo ogni migrazione si rieseguono i permessi.

### 6.5 Pagine CaptainCasa

Le pagine XML del layout si fondono male nei conflitti: **non lavorare in due sulla stessa pagina** nello stesso periodo. Se capita, una persona chiude e fa il merge, l'altra riparte dal risultato.

### 6.6 Cosa non entra mai nel repository

- Segreti di qualsiasi tipo, `setenv.bat`, `config.properties` reali (solo gli `.esempio`).
- Cartelle `target/`, file `.class`, log, dump del database.
- Copie di backup (`*_old`, `*.bak`) e file personali dell'IDE fuori dai progetti.

`.gitignore` proposto per la radice (oggi contiene solo `target/` e `*.class`):

```
target/
*.class
*.log
*.bak
*_old/
config.properties
setenv.bat
*.dump
*.backup
```

`.gitattributes` proposto, per evitare commit che cambiano solo i fine riga:

```
* text=auto
*.bat text eol=crlf
*.sql text
*.jar binary
*.png binary
*.pdf binary
*.docx binary
```

### 6.7 Rilasci

- I rilasci si fanno da `master` e si marcano **per area** con un tag: `ewf-1.0.0`, `platform-1.0.0`.
- Un rilascio di eWF dichiara con quale versione della piattaforma è stato provato.
- Prima di un rilascio: `mvn clean install` dalla radice, prove automatiche su `eone_test`, avvio pulito in Tomcat.

---

## 7. Lista di controllo della prima settimana

- [ ] Clone, import e `Maven install` dalla radice senza errori.
- [ ] Prove automatiche in memoria verdi; prove su PostgreSQL verdi con le variabili di `eone_test`.
- [ ] eWF avviato in Tomcat: accesso, lista attività, dettaglio di un task, schede PDF, allegati.
- [ ] Console senza righe `[Scheduler] Job … non eseguito`.
- [ ] Se l'installazione è quella che legge SAP: un OdA di prova da `EWF_DEV` arriva in lista; un OdA S/4 Public di test parte e si chiude.
- [ ] Prima modifica piccola fatta con il flusso completo: ramo, pull request, revisione, merge.
- [ ] Letti: Regole della suite, Registro decisioni (almeno S01, S05, S07, S08, S21), registro di eWF.

---

## 8. Punti aperti

- Script dei ruoli di eWF (`ewf_roles.sql`), per completare la forma di S08.
- Controllo dei proprietari sugli altri schemi (`ewf_core`, `ewf_org`, `carico_core`, `eone_anagrafiche`), come da S21.
- Database di sviluppo condiviso su un PC in rete: quando ci sarà, chi esegue le migrazioni e chi legge le code SAP.
- Test automatico che verifichi che un errore nella presa in carico di un job si veda in console (S21).
