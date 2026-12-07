# Suite e-One – Regole della suite

**Stato:** bozza 0.3 – 7 dicembre 2026. Proposta da discutere con i colleghi: ogni regola diventa valida quando è approvata (capitolo 8). Novità della 0.2: chiusa la decisione "un repository o tanti" (repository unico `eOneSuite`, regola R26, capitolo 7.1). Novità della 0.3: standard e personalizzazioni per cliente (R27, R28, capitolo 4.8) e modulo comune `eone-web` per login e sicurezza delle webapp.

**A chi serve:** a chi progetta o sviluppa un modulo della suite (eWF, WMS RFID, controllo disponibilità, portale OdV B2B, conto lavoro, produzione campioni, …) e a chi lo installa.

**Documenti collegati:** eWF – Registro delle decisioni (D23, D24); eWF – Lezione: Job e schedulazione; eWF – Processi vostri, core pulito; Suite e-One – Coda eventi.

# 1. Perché queste regole

La suite nasce come una serie di moduli sviluppati in momenti diversi, da persone diverse, per clienti diversi. Ogni modulo deve poter essere **venduto e installato da solo**, ma insieme devono comporre **una soluzione unitaria**: un solo accesso, gli stessi utenti, la stessa organizzazione, gli stessi collegamenti ai sistemi del cliente.

Unire dopo moduli nati ognuno per conto suo è costoso, e non per il "logon unico" in sé: il costo è nelle divergenze. Dieci tabelle utenti con dieci modelli di autorizzazione, dieci copie dell'anagrafica divisioni, dieci connettori SAP, dieci kit di installazione. Queste regole servono a evitarle **dal secondo modulo in poi**, finché costa poco.

> Le regole sono poche e volutamente concrete. Dove una regola costa più di quanto rende per un modulo specifico, si può derogare: la deroga si scrive nel registro delle decisioni del modulo, con il motivo.

# 2. Principi

1. **Moduli indipendenti su una piattaforma sottile.** Ogni modulo ha il suo codice, il suo schema dati e i suoi rilasci. In comune c'è solo ciò che serve a farli stare insieme.
1. **Un'identità sola, esterna.** Chi è l'utente lo decide un identity provider, non i moduli.
1. **Una sola fonte per ogni dato.** Organizzazione e anagrafiche non si duplicano: si leggono da chi le possiede.
1. **Il sistema del cliente si raggiunge solo tramite i connettori comuni.** Un modulo non apre mai da sé un collegamento a SAP.
1. **Indipendenza dal sistema di origine.** SAP di qualsiasi versione, S/4 Public o nessun SAP: cambia il connettore, non il modulo (il principio dimostrato con eWF, D24).
1. **Le dipendenze vanno solo verso il basso.** I moduli usano la piattaforma; la piattaforma non conosce i moduli; un modulo non dipende da un altro modulo.

# 3. La mappa

| Strato | Cosa contiene | Da dove parte |
| --- | --- | --- |
| **Identità** | Identity provider OIDC (Keycloak di riferimento, oppure quello del cliente: Microsoft Entra ID, SAP IAS). Login, MFA, politiche password, gruppi | In uso in eWF con Keycloak (vedi "eWF – Identity provider e SSO"); colonne `app_user.idp_issuer`, `idp_subject` |
| **Organizzazione** | Utenti applicativi, team, aree, società, divisioni: chi è chi nell'azienda del cliente | `ewf_org` di eWF, da promuovere a schema comune `eone_org` |
| **Servizi comuni** | Job e schedulazione, punti di ripresa, coda mail, coda eventi, accesso al DB, configurazione | **eone-connect**, già in uso (`platform/eone-connect` nel repository) |
| **Web comune** | Login tramite identity provider (servlet `/oidc/*`), intestazioni HTTP di sicurezza: i pezzi uguali in ogni webapp | **eone-web** (`platform/eone-web`), nato il 7/12/2026 dalle classi di eWF; primo utilizzatore la webapp standard del carico |
| **Connettori** | Un connettore per tipo di sistema: SAP on-premise (JCo), S/4 Public (OData), altri. Lettura documenti, allegati, schede, eventi | `ewf-sap` ed `ewf-s4cloud`, da generalizzare in `eone-connector-*` |
| **Approvazioni** | eWF come servizio: chi ha bisogno di un'approvazione avvia un processo eWF | eWF, già in grado (evento documento con il proprio tipo) |
| **Shell** | Pagina di accesso con i moduli concessi all'utente, stile comune, collegamenti diretti tra moduli | Da fare: piccola, una volta che c'è l'identità unica |
| **Moduli** | eWF, WMS RFID, disponibilità, portale OdV B2B, conto lavoro, campioni, … | Uno per uno |

# 4. Le regole

## 4.1 Identità e accesso

| N. | Regola | Perché / note |
| --- | --- | --- |
| R01 | Il login avviene **solo tramite l'identity provider** (OIDC). Un modulo nuovo non gestisce password. | Logon unico, MFA e politiche password gratis per tutti i moduli. Il login locale di eWF (hash PBKDF2) resta solo per demo e installazioni senza IdP, come modalità transitoria. |
| R02 | Un utente è identificato dalla coppia **(issuer, subject)** dell'IdP. Login ed e-mail non sono chiavi. | Login ed e-mail cambiano; il subject no. Colonne già presenti in `ewf_org.app_user`. |
| R03 | **Chi è** l'utente lo dice l'IdP; **cosa può fare** lo decide ogni modulo con i suoi ruoli applicativi. I ruoli si possono derivare dai gruppi dell'IdP o assegnare nel modulo: si sceglie per cliente. | I clienti con Entra ID vogliono gestire i gruppi lì; quelli piccoli preferiscono una pagina nel modulo. |
| R04 | Gli **utenti esterni** (portale B2B) stanno in un ambito separato dell'IdP (realm o tenant dedicato) e vedono solo i dati del proprio business partner, filtrati sempre lato server. | Un cliente non deve mai poter vedere i dati di un altro, nemmeno per un errore in una pagina. Progettazione dedicata nel modulo portale. |
| R05 | HTTPS sempre fuori dalla rete locale; sessione CaptainCasa con tracciamento via **cookie** quando c'è l'SSO. | Raccomandazione CaptainCasa per gli scenari SSO; HTTPS già obbligatorio per la versione mobile di eWF. |

## 4.2 Organizzazione e anagrafiche

| N. | Regola | Perché / note |
| --- | --- | --- |
| R06 | Utenti applicativi, team, aree, società e divisioni stanno nello schema comune `eone_org`. I moduli li leggono; li modificano solo le pagine di amministrazione comuni. | Un utente si crea una volta e vale per tutti i moduli. I dati specifici di un modulo (es. regole di assegnazione eWF) restano nello schema del modulo. |
| R07 | Le anagrafiche del sistema del cliente (materiali, clienti, fornitori, condizioni) **non si copiano**: si leggono tramite connettore. Una copia locale è ammessa solo se dichiarata, con origine, data di aggiornamento e job che la tiene allineata. | Evita dati che divergono in silenzio. La copia dichiarata serve per prestazioni o per lavorare con il sistema non raggiungibile (es. WMS in magazzino). |

## 4.3 Dati

| N. | Regola | Perché / note |
| --- | --- | --- |
| R08 | Un database PostgreSQL per installazione, **uno schema per modulo** (`ewf_core`, `wms_core`, …) più gli schemi comuni (`eone_org`, `eone_connect`). Per ogni schema un utente proprietario e un utente applicativo con i soli permessi necessari. | È lo schema già adottato da eWF (`ewf_owner` / `ewf_app`). |
| R09 | Un modulo **non legge né scrive le tabelle di un altro modulo**. Si parlano tramite servizi o eventi (R12). | Ogni modulo può cambiare il proprio schema senza rompere gli altri. |
| R10 | Schema versionato per modulo: script completo `vX.Y` più script di migrazione da una versione alla successiva, verificati su un database di test separato. | Come in eWF (0.1 … 0.17). Il database di test non è mai quello di lavoro. |

## 4.4 Integrazione con i sistemi del cliente

| N. | Regola | Perché / note |
| --- | --- | --- |
| R11 | I sistemi del cliente sono registrati come **sistemi di origine** (tabella comune, con il tipo: SAP on-premise, S4_PUBLIC, …). Ogni modulo usa il connettore del tipo giusto; non apre mai da sé un collegamento. | Una sola configurazione, un solo punto da mettere in sicurezza, un solo kit per tipo di sistema. Il meccanismo è quello di `backend_system.kind` in eWF. |
| R12 | Tra moduli e connettori si usa una **forma comune dell'evento documento**: tipo documento, chiave, sistema, tipo di evento, fotografia dei dati. | È la forma con cui eWF riceve già gli eventi dalla coda SAP e dal polling di S/4: va estratta e resa comune. |
| R13 | Chi ha bisogno di un'**approvazione la chiede a eWF** (avvio di un processo con il proprio tipo documento), non se ne costruisce una. | Una sola matrice di responsabilità, una sola lista attività per l'utente, un solo storico. |
| R14 | Nelle interfacce comuni si usa un **vocabolario neutro**: sistema di origine, documento, collegamento al sistema. Niente nomi legati a SAP (es. "SapGuiLink") fuori dai connettori SAP. | La suite deve poter servire anche processi senza SAP (D24). |

## 4.5 Esecuzione e operatività

| N. | Regola | Perché / note |
| --- | --- | --- |
| R15 | I lavori in background si fanno **solo con lo scheduler di eone-connect**: job registrati per chiave, pianificazione e storico nel DB. | Esecuzione unica anche con più server, storico interrogabile. Vedi la lezione "Job e schedulazione". Più applicazioni possono condividere lo stesso DB: ognuna esegue solo i job che ha registrato (verificato e corretto il 1/12/2026). |
| R16 | Configurazione da file e variabili d'ambiente; **segreti solo in variabili d'ambiente** (o in un vault, quando ci sarà). Mai in file, WAR, Git o chat. | Regola già applicata in eWF per database, SAP, SMTP e S/4. |
| R17 | Audit funzionale nel DB del modulo (chi, cosa, quando, su quale documento); log tecnici con il prefisso del modulo. | L'audit risponde al cliente e al revisore; il log risponde a chi fa assistenza. |
| R18 | Ogni modulo ha un **kit di installazione**: script DB, configurazione di esempio, sequenza di attivazione, prova finale. Ogni tipo di sistema di origine ha il suo kit (oggetti ABAP per on-premise, configurazione del tenant per S/4 Public). | Un modulo si installa da solo; insieme agli altri non richiede passi in più. |

## 4.6 Interfaccia

| N. | Regola | Perché / note |
| --- | --- | --- |
| R19 | **Shell comune**: dopo il login l'utente vede i moduli che gli sono concessi e passa dall'uno all'altro senza rientrare. Collegamenti diretti tra moduli (es. dall'OdV del portale al processo eWF che lo approva). | È ciò che il cliente percepisce come "soluzione unica". |
| R20 | Uno **stile CaptainCasa comune** (colori, caratteri, intestazioni, pulsanti) e le stesse convenzioni di pagina: lista, dettaglio, azioni, messaggi. | Chi conosce un modulo sa già usare gli altri. |
| R21 | Versione **mobile** dove l'uso lo richiede (approvazioni, magazzino), con le stesse regole di accesso. | Come la versione mobile di eWF. |
| R22 | Testi in italiano, ma già **separati dal codice** nei moduli che si vogliono esportare. | L'internazionalizzazione fatta dopo costa molto di più. |

## 4.7 Sviluppo

| N. | Regola | Perché / note |
| --- | --- | --- |
| R23 | Java 21, Jakarta, CaptainCasa, Maven, PostgreSQL; `groupId` `it.eone` per la piattaforma, `it.eone.<modulo>` per i moduli. | Stack già in uso; un solo modo di compilare e installare. |
| R24 | La logica si prova **senza server**: finti sistemi di origine e database di test separato. | Come in eWF (contratto del motore su memoria e Postgres, finto S/4 con risposte reali salvate). |
| R25 | Ogni modulo tiene la sua documentazione: analisi funzionale, architettura e dati, **registro delle decisioni**, lezioni per chi arriva. I documenti hanno il nome **senza versione**: la versione sta solo nella riga "Stato". | Le decisioni scritte non si ridiscutono a ogni riunione. Il nome fisso evita copie `_v0.x` che si accumulano; lo storico lo tiene Git. |
| R26 | **Un repository unico `eOneSuite`** con piattaforma e moduli, a tre condizioni: (1) **versioni indipendenti per area**: il `pom.xml` alla radice è solo un aggregatore che compila tutto insieme, non un parent da cui i progetti ereditano la versione; (2) **dipendenze solo verso il basso** (principio 6): i moduli dipendono da `platform/`, mai il contrario, mai da un altro modulo; (3) **consegna per cartelle**: il deposito del codice a un cliente (escrow) contiene `platform/` più le sole cartelle dei moduli acquistati. | Le modifiche trasversali (es. scheduler di eone-connect usato da eWF) si fanno e si provano in un solo passaggio; la vendita per moduli resta possibile grazie alle tre condizioni. Struttura: `docs/` (documenti della suite), `platform/` (eone-connect e, in futuro, `eone_org`, connettori), una cartella per modulo (`ewf/` con i suoi progetti `ewf-*` e la sua `docs/`). |

## 4.8 Standard e personalizzazioni per cliente

| N. | Regola | Perché / note |
| --- | --- | --- |
| R27 | Le schermate e la logica di un modulo sono **standard, uguali per tutti i clienti**, e stanno nei jar del modulo. Il cliente ha un suo progetto (es. `lamplast-carico`) con la sua webapp, che monta i jar standard e **sostituisce solo il pezzo che cambia**, dal meno al più invasivo: (1) regole del cliente tramite le interfacce del modulo (come una BAdI); (2) una singola pagina XML con lo stesso nome nella webapp del cliente, che ha la precedenza su quella del jar; (3) la classe della pagina, estendendo quella standard e registrandola al suo posto; (4) solo come ultima risorsa la copia completa, scritta nel registro decisioni del cliente con il motivo. | Una copia per cliente è una *modifica* dello standard: correzioni e funzioni nuove vanno riportate a mano in ogni copia. Con questa regola le pagine non sostituite ricevono gli aggiornamenti senza lavoro. La precedenza di `WEB-INF/classes` su `WEB-INF/lib` è il comportamento normale dei server Java: da verificare con CaptainCasa sulla prima pagina sostituita. |
| R28 | Ogni modulo con schermate ha una **webapp standard** (es. `carico/carico-web`), progetto CaptainCasa completo, dove si disegnano e si collaudano le pagine standard sul tenant di test e si fanno le demo. Non si installa dai clienti. | Le pagine standard hanno bisogno di una casa che non sia la webapp di un cliente, altrimenti la prima personalizzazione diventa di fatto lo standard. Il Layout Editor lavora solo su progetti webapp. |

# 5. Come si confeziona

- **Installazione di riferimento:** un Tomcat, un WAR per modulo, un PostgreSQL con uno schema per modulo, un identity provider. Si aggiunge un modulo installando il suo WAR, eseguendo i suoi script ed abilitandolo nella shell.
- **Alternative:** container o SAP BTP con le stesse regole: lo scheduler regge più istanze, la configurazione è già per variabili d'ambiente.
- **Offerta:** ogni modulo si vende da solo; la piattaforma (identità, organizzazione, connettori, shell) viene installata con il primo modulo e non si paga due volte.
- **Codice sorgente:** un solo repository (R26); al cliente si consegnano la piattaforma e le cartelle dei moduli acquistati.

# 6. Cosa cambia per eWF

eWF è il primo modulo e ha fatto da banco di prova: buona parte della piattaforma nasce da lì. Per allinearlo:

| Intervento | Note |
| --- | --- |
| Login tramite IdP | Collegare le colonne già presenti (`idp_issuer`, `idp_subject`); il login locale resta come modalità senza IdP. |
| `ewf_org` → `eone_org` | Spostare utenti, team e aree nello schema comune; restano in eWF le regole di assegnazione, le autorizzazioni per processo, le sostituzioni. |
| Connettori comuni | Estrarre da `ewf-sap` ed `ewf-s4cloud` la parte che non riguarda le approvazioni (lettura documenti, allegati, schede, eventi). |
| Avvisi | Spostare `NotifyJob` e `DigestJob` fuori da `ewf-sap`. |
| Vocabolario | Rinominare nelle interfacce comuni i termini legati a SAP (R14). |
| Shell | Rendere il menu di eWF una delle voci della shell comune. |
| Login e sicurezza web | `Sso`, `OidcServlet` e `SecurityHeadersFilter` di eWF hanno ora una versione comune in `platform/eone-web` (stessa logica, configurazione passata dalla webapp). eWF può passare a quella quando conviene; fino ad allora le due versioni vanno tenute allineate a mano. |
| Repository | **Fatto il 1/12/2026:** eWF ed eone-connect spostati nel repository `eOneSuite` (`ewf/`, `platform/eone-connect`), storico Git conservato, build dell'aggregatore riuscita su tutti i progetti. Da allineare: versione di `ewfserver` (0.0.1-SNAPSHOT) con gli altri progetti eWF (0.1.0-SNAPSHOT). |

Nessuno di questi interventi è urgente per eWF da solo: diventano necessari quando parte il secondo modulo.

# 7. Decisioni aperte

| Domanda | Opzioni |
| --- | --- |
| Identity provider di default | Keycloak installato da e-One in ogni installazione, oppure sempre quello del cliente quando c'è. |
| Organizzazione: schema o servizio? | Schema comune letto direttamente (più semplice) oppure servizio con API (più isolato, utile se i moduli finiscono su server diversi). |
| Moduli esistenti | Il bridge WMS in produzione (fcs) resta com'è: la convergenza verso la suite si valuta quando nasce il modulo WMS RFID. |
| Licenze | Come si attivano i moduli per cliente (chiave di licenza, configurazione, contratto). |

## 7.1 Decisioni chiuse

| Data | Domanda | Decisione | Perché |
| --- | --- | --- | --- |
| 1/12/2026 | Un repository o tanti? | **Repository unico `eOneSuite`** (R26), con versioni per area, dipendenze verso il basso e consegna per cartelle. | Un repository per modulo rispecchiava meglio la vendita, ma rendeva lente le modifiche trasversali, che oggi sono la maggior parte (la piattaforma nasce da eWF e cambia insieme a lui). Le tre condizioni conservano i vantaggi della separazione: se un giorno servisse, una cartella si stacca in un repository suo con lo storico. |
| 1/12/2026 | Coda eventi tra moduli | Coda eventi comune in `eone_connect` (vedi "Suite e-One – Coda eventi"). | Un solo meccanismo affidabile per tutti i moduli invece di chiamate dirette. |
| 7/12/2026 | Pagine standard e pagine del cliente | **Standard nei jar, il cliente sostituisce solo il pezzo che cambia** (R27), con una webapp standard per modulo (R28). Primo caso: il cruscotto di approntamento del carico. | Proposta di Giuseppe: pagine standard che diventano "del cliente" su richiesta. Accolta con una differenza: invece di copiare, si sostituisce il singolo pezzo, così lo standard resta uno e gli aggiornamenti arrivano a tutti. |

# 8. Come si approvano le regole

1. Revisione di questa bozza con i colleghi: ogni regola si accetta, si modifica o si toglie.
1. Le regole accettate passano a versione 1.0; da lì una modifica è una nuova versione con la data.
1. Le decisioni aperte del capitolo 7 si chiudono nel registro delle decisioni della suite (per ora nel capitolo 7.1).

## Primi passi proposti

- ~~**Prova pratica di SSO:** Keycloak + eWF~~ fatta: vedi "eWF – Identity provider e SSO".
- **Estrazione dello schema comune** `eone_org` da `ewf_org`, prima che il secondo modulo crei la sua tabella utenti.
- **Scelta del secondo modulo** con cui mettere alla prova le regole: quello con più parti in comune con eWF rende di più come verifica.
