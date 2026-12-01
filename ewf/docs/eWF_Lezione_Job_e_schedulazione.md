# eWF – Lezione: Job e schedulazione

**Stato:** bozza 0.1 – 25 novembre 2026.

Per chi entra nel progetto: come eWF esegue i lavori in background (lettura degli avvisi da SAP, polling di S/4 Public, mail, riepiloghi), dove sta il codice, come si installa, come si controlla e come si aggiunge un job nuovo.

**Documenti collegati:** Architettura e base dati; Registro delle decisioni (D23); Dal prototipo alla produzione.

# 1. L'idea in una pagina

eWF non usa cron, né il Task Scheduler di Windows, né i timer del server applicativo. I job li esegue uno **scheduler scritto da noi**, nella libreria comune **eone-connect**, che gira **dentro** l'applicazione web (ewfserver) e tiene **tutto nel database**: cosa eseguire, quando, con quali parametri, e lo storico delle esecuzioni.

- **Il codice** di un job è una classe Java che implementa l'interfaccia `Job`: riceve il contesto e restituisce un esito.
- **La pianificazione** è una riga della tabella `eone_connect.job`: codice, chiave dell'implementazione, orario, parametri, attivo sì/no.
- **Il collegamento** tra le due è una chiave testuale (es. `ewf.s4-po-poll`) registrata all'avvio: nel DB non si scrivono mai nomi di classe.
- **Lo scheduler** controlla ogni 2 secondi quali job sono scaduti e li esegue, uno alla volta per job anche con più server.

> Perché così: la pianificazione si cambia con una UPDATE, senza ricompilare né riavviare; lo storico è interrogabile in SQL; con due Tomcat (o due istanze su BTP) non serve configurare nulla per evitare doppie esecuzioni; la stessa libreria serve anche le altre applicazioni e-One (es. sincronizzazioni).

# 2. Dove sta il codice

Non in ewf-service: il servizio contiene la logica delle pagine e non esegue nulla in background. I pezzi sono distribuiti così:

| Modulo | Cosa contiene | Classi |
| --- | --- | --- |
| **eone-connect** | Il motore della schedulazione, generico, senza nulla di eWF; più il job di spedizione mail | `it.eone.connect.scheduler`: `Job`, `JobContext`, `JobResult`, `JobRegistry`, `JobStore`, `Schedule`, `Scheduler`. `it.eone.connect.sync.SyncState` (punti di ripresa). `it.eone.connect.mail.MailSendJob` |
| **ewf-sap** | Job che parlano con SAP on-premise (JCo) e, per ragioni storiche, gli avvisi | `it.eone.ewf.sap.StartQueueJob` (coda /EWF/START_Q); `it.eone.ewf.notify.NotifyJob`, `DigestJob` |
| **ewf-s4cloud** | Job per S/4HANA Cloud Public (OData) | `PurchaseOrderPollJob` (OdA modificati), `PurchaseOrderReconcileJob` (riconciliazione) |
| **ewfserver** | L'unico punto in cui tutto si collega: registra le implementazioni, avvia lo scheduler, crea le definizioni mancanti | `it.eone.ewf.ewfserver.app.JobHost` (listener in `web.xml`) |

> `NotifyJob` e `DigestJob` non usano SAP: stanno in ewf-sap solo perché sono nati lì. Andranno spostati in un modulo neutro (es. ewf-notify) quando si toglierà la dipendenza da JCo dalle installazioni solo S/4 Public.

# 3. I job di eWF oggi

| Codice (eone_connect.job) | Chiave | Orario | Cosa fa |
| --- | --- | --- | --- |
| `EWF_START_QUEUE` | `ewf.start-queue` | ogni 30 s | Legge la coda /EWF/START_Q del SAP on-premise e passa gli eventi al motore. Solo se è impostata `EWF_SAP_DEST`. |
| `EWF_S4_PO_POLL` | `ewf.s4-po-poll` | ogni minuto | Legge gli OdA di S/4 Public modificati dopo il punto di ripresa e traduce lo stato in evento (03 avvio, 05/08 decisione, cancellato). Solo con un `backend_system` S4_PUBLIC attivo. |
| `EWF_S4_PO_RECONCILE` | `ewf.s4-po-reconcile` | ogni 15 minuti | Fotografia: tutti gli OdA in 03 devono avere un processo eWF aperto; recupera gli avvii mancati e segnala le incoerenze. |
| `EWF_NOTIFY` | `ewf.notify` | ogni minuto | Avvisi immediati dei task nuovi (mail in coda). |
| `EWF_MAIL_DIGEST` | `ewf.mail-digest` | lun-ven 07:15 | Riepilogo periodico delle attività aperte. |
| `EONE_MAIL_SEND` | `eone.mail-send` | ogni minuto | Spedisce le mail in coda (SMTP). |
| `eone.connect.purge-runs` | idem | ogni giorno 03:17 | Cancella lo storico più vecchio di 30 giorni. Lo crea lo scheduler da solo. |

I codici e le chiavi esatti sono le costanti `CODE` e `KEY` di ogni classe; la tabella `eone_connect.job` è la fonte di verità per orari e parametri.

# 4. I concetti, uno per uno

## 4.1 Job

Un'interfaccia con un solo metodo: `JobResult run(JobContext ctx)`. Il job non si preoccupa di concorrenza né di storico: ci pensa lo scheduler. Un'eccezione non gestita diventa esito ERROR nello storico, senza fermare gli altri job.

## 4.2 JobContext

Quello che il job riceve: codice, id dell'esecuzione, nodo, **parametri** (letti dal DB a ogni esecuzione: si cambiano senza riavvio) e `stopRequested()`, da controllare nei cicli lunghi per fermarsi in modo pulito allo spegnimento di Tomcat.

## 4.3 JobResult

| Esito | Significato |
| --- | --- |
| `IDLE` | Niente da fare. **Non** entra nello storico (altrimenti un job ogni 30 secondi su una coda vuota scriverebbe migliaia di righe): si aggiorna solo `job.last_idle_at`. |
| `OK` | Lavoro fatto. Messaggio e conteggi (`with("elaborati", n)`) finiscono in `job_run`. |
| `WARNING` | Fatto, ma con qualcosa da guardare (es. decisione presa in SAP prima della fine dell'approvazione). |
| `ERROR` | Non riuscito. Il giro successivo riprova, secondo la logica del job. |

## 4.4 JobRegistry: chiave → implementazione

All'avvio ewfserver registra le implementazioni disponibili: `registry.register("ewf.s4-po-poll", () -> new PurchaseOrderPollJob(...))`. Nel DB c'è solo la chiave. Conseguenze: nessuna reflection, nessuna classe "sconosciuta" eseguibile da una riga del DB; un job il cui modulo non è installato (es. S/4 non configurato) semplicemente non è registrato.

## 4.5 Schedule: la pianificazione in chiaro

| Testo | Significato |
| --- | --- |
| `every 30s`, `every 5m`, `every 2h` | A intervallo fisso dall'ultima esecuzione |
| `daily 06:00` | Tutti i giorni alle 6 |
| `daily 06:00,18:30 mon-fri` | Più orari, giorni lavorativi |
| `daily 07:15 mon,wed,fri` | Giorni scelti |

Gli orari `daily` sono nel fuso del job (colonna `zone`, default Europe/Rome): il cambio dell'ora legale non li sposta.

## 4.6 Scheduler: esecuzione unica nel cluster

1. Ogni 2 secondi legge i job attivi con `next_run_at` scaduto.
1. Per ognuno prova a prendere un **lock di PostgreSQL** dedicato (`pg_try_advisory_lock`) su una connessione tenuta aperta per tutta l'esecuzione: se un'altra istanza ce l'ha, salta il giro.
1. Con il lock: rilegge il job, chiude come **ABORTED** le esecuzioni rimaste RUNNING (istanza morta a metà: PostgreSQL rilascia il lock con la connessione), registra l'esecuzione e calcola la prossima.
1. Esegue il job su un pool di 4 thread e ne registra l'esito.

Il nome del **nodo** (es. `PC-GLINI4/14816`, host/processo) finisce nello storico: con più server si vede chi ha eseguito cosa.

## 4.7 SyncState: il punto di ripresa

Per i job che leggono "le novità dall'ultima volta" (polling di S/4) il punto da cui ripartire sta in `eone_connect.sync_state` (scope = sistema, entity = es. PURCHASE_ORDER, watermark = es. timestamp UTC). Il job lo legge all'inizio e lo avanza solo su ciò che ha elaborato senza errori: un riavvio non perde né ripete nulla.

# 5. Ciclo di vita

| Momento | Cosa succede |
| --- | --- |
| Avvio di Tomcat | `JobHost.contextInitialized` (listener in `web.xml`): costruisce il registry, registrando solo i job dei sistemi collegati (JCo se c'è `EWF_SAP_DEST`, S/4 se c'è un `backend_system` S4_PUBLIC attivo). |
|  | Avvia lo scheduler, che **verifica lo schema** `eone_connect`: se manca o è vecchio lo dice nel log e i job non partono (l'applicazione resta su). |
|  | **ensure** delle definizioni: crea in `eone_connect.job` le righe mancanti con orario e parametri di default. Se la riga esiste già **non la tocca**: dopo la prima installazione comanda il DB, non il codice. |
| Funzionamento | Giri ogni 2 secondi; parametri riletti a ogni esecuzione; "Aggiorna" nella lista attività chiede l'esecuzione immediata del job degli avvii (`runNow`). |
| Spegnimento | `contextDestroyed`: lo scheduler smette di lanciare, segnala `stopRequested` ai job in corso e li aspetta fino a 30 secondi. |

# 6. Deployment

Non c'è niente da installare a parte: i job viaggiano dentro il WAR.

1. **Maven:** `ewfserver` dipende da `ewf-sap` ed `ewf-s4cloud`, che dipendono da `ewf-engine`, `ewf-service` ed `eone-connect`. Ordine di `mvn install`: eone-connect → ewf-engine → ewf-service → ewf-sap / ewf-s4cloud → package di ewfserver. I JAR finiscono in `WEB-INF/lib`.
1. **Database:** lo schema `eone_connect` (tabelle `job`, `job_run`, `sync_state`, coda mail) va creato una volta con gli script di eone-connect, come `ewf_owner`; `ewf_app` ha i permessi di lettura/scrittura.
1. **Attivazione:** nessun flag "job sì/no" nel codice: un job esiste se il suo sistema è configurato (variabili d'ambiente e `backend_system`) e gira se la riga in `eone_connect.job` è `enabled`.

> Sequenza consigliata per S/4 Public in produzione: prima tipi processo e regole di avvio, poi l'attivazione del `backend_system` S4_PUBLIC. Il polling parte da "adesso": un OdA salvato prima della regola non avvierebbe nulla (lo recupera la riconciliazione).

# 7. Operatività: le query che servono

### Quali job ci sono e quando girano

`SELECT code, enabled, schedule, next_run_at, last_idle_at, params FROM eone_connect.job ORDER BY code;`

### Storico di un job

`SELECT started_at, ended_at, node, status, message, counts FROM eone_connect.job_run WHERE job_code = 'EWF_S4_PO_POLL' ORDER BY started_at DESC LIMIT 20;`

### Eseguire subito

`UPDATE eone_connect.job SET next_run_at = now() WHERE code = 'EWF_S4_PO_RECONCILE';`

### Sospendere e riattivare

`UPDATE eone_connect.job SET enabled = false WHERE code = 'EWF_MAIL_DIGEST';` (e `true` per riattivare)

### Cambiare orario o parametri

`UPDATE eone_connect.job SET schedule = 'every 5m', next_run_at = now() WHERE code = 'EWF_S4_PO_RECONCILE';`

`UPDATE eone_connect.job SET params = params || '{"batch":"100"}' WHERE code = 'EWF_S4_PO_POLL';`

Lo schedule deve rispettare la sintassi del capitolo 4.5: se è sbagliato lo scheduler lo segnala nel log e il job non parte.

### Punto di ripresa del polling S/4

`SELECT scope, entity, watermark, status, message, finished_at FROM eone_connect.sync_state;`

Per rileggere da un certo momento: `UPDATE eone_connect.sync_state SET watermark = '2026-11-25T08:00:00Z' WHERE entity = 'PURCHASE_ORDER';` (UTC). Il motore tratta le riletture in modo idempotente.

### Log

Oltre allo storico, i job S/4 scrivono una riga per documento nella console di Tomcat, con prefisso `[EWF_S4_PO_POLL]` o `[EWF_S4_PO_RECONCILE]`.

# 8. Come si aggiunge un job

1. **Classe** che implementa `it.eone.connect.scheduler.Job`, nel modulo giusto (quello del sistema con cui parla), con due costanti: `KEY` (es. `ewf.xyz`) e `CODE` (es. `EWF_XYZ`).
1. **Logica:** leggere i parametri con `ctx.param("nome", "default")`; nei cicli controllare `ctx.stopRequested()`; restituire `JobResult.idle()` se non c'era niente, altrimenti `ok`/`warning`/`error` con un messaggio utile e i conteggi.
1. **Registrazione** in `JobHost`: `registry.register(XyzJob.KEY, () -> new XyzJob(...))`, eventualmente sotto la condizione che il sistema sia configurato.
1. **Definizione** in `JobHost`: `scheduler.store().ensure(XyzJob.CODE, XyzJob.KEY, "descrizione", "every 5m", "Europe/Rome", true, Map.of(...))`.
1. **Test** della logica senza scheduler: il job si istanzia e si chiama `run` con un `JobContext` di prova (vedi i test di ewf-s4cloud, che usano un finto S/4).

## Regole d'oro

- **Idempotente:** rieseguire lo stesso giro non deve fare danni (dopo un errore si rilegge).
- **Breve e a lotti:** meglio tanti giri da 50 elementi che uno da un'ora; niente transazioni lunghe.
- **Parametri nel DB,** non costanti nel codice: soglie, lotti, orari si cambiano senza rilasciare.
- **Messaggi leggibili:** lo storico è la prima cosa che si guarda quando qualcosa non va.
- **Mai password** nei parametri del job: solo variabili d'ambiente.

# 9. Limiti noti

- Non c'è ancora una pagina "Job e sincronizzazioni" in ewfserver: oggi si usa SQL.
- Il conteggio dei tentativi del polling S/4 è in memoria e si azzera al riavvio.
- `NotifyJob` e `DigestJob` andranno spostati fuori da ewf-sap (capitolo 2).