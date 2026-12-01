# Suite e-One – Coda eventi tra moduli

**Stato:** bozza 0.1 – 1 dicembre 2026. Decisione di piattaforma emersa dall'analisi del ciclo dell'ordine ceramico (riuso di eWF dal modulo ordini). Da approvare con i colleghi come le Regole della suite.

**A chi serve:** a chi sviluppa un modulo che deve chiedere qualcosa a un altro modulo (tipicamente un'approvazione a eWF) o ricevere il suo esito.

**Documenti collegati:** Suite e-One – Regole della suite (R08, R09, R12, R13, R15); eWF – Lezione Job e schedulazione; Ciclo dell'ordine ceramico – note di analisi; README di eone-connect (coda mail); Whiteboard "Suite e-One – mappa dei moduli" (https://claude.ai/artifact/6tZcfXcvEEF43M8fZZbVgs).

# 1. La decisione

| Voce | Contenuto |
| --- | --- |
| **Decisione** | I moduli si scambiano eventi di documento attraverso una **coda comune nello schema `eone_connect`**. Chi pubblica scrive l'evento **nella propria transazione**; chi consuma lo legge con un job dello scheduler di eone-connect. Le decisioni tornano indietro per la stessa strada. |
| **Perché** | Atomicità: se il salvataggio del documento fallisce l'evento non esiste, e viceversa (la stessa proprietà della BAdI con `/EWF/START_Q` nella LUW SAP). Il consumatore può essere spento: gli eventi aspettano. Nessuna rete né autenticazione fra moduli. Ripete schemi già provati (coda degli avvii, coda mail, scheduler). Rispetta R09: nessun modulo legge o scrive le tabelle di un altro. |
| **Scartato** | **API HTTP di eWF** chiamata dal modulo: risposta immediata e moduli indipendenti nel deployment, ma doppia scrittura (documento salvato, chiamata fallita o in timeout = stato incoerente), consumatore obbligatoriamente acceso, autenticazione tra servizi. Per essere affidabile avrebbe comunque bisogno di una coda dal lato di chi chiama. |
| **Conseguenze** | I moduli sono legati allo stesso database PostgreSQL (già regola R08). Le risposte non sono immediate: gli errori di avvio tornano come eventi. Il formato dell'evento diventa un contratto comune da versionare. |
| **Via d'uscita** | I moduli usano solo le interfacce "pubblica" e "consuma" di eone-connect, mai la tabella. Se un modulo finirà su un altro server o database (BTP, cloud), si aggiunge un **trasportatore** che legge la coda locale e consegna via HTTP o broker, senza cambiare i moduli. |

# 2. Regole

1. **Consegna almeno una volta.** Ogni consumatore è idempotente sull'id dell'evento.
2. **Ordine per documento.** Per un consumatore, gli eventi dello stesso documento si elaborano in ordine; se uno fallisce, i successivi dello stesso documento aspettano. Gli altri documenti proseguono (come nella coda degli avvii di eWF).
3. **Contratto versionato.** Ogni evento ha tipo e versione; le modifiche a una versione sono solo aggiuntive; un cambiamento incompatibile è una versione nuova.
4. **Forma comune (R12).** Sistema di origine, tipo documento, chiave, tipo di evento, fotografia dei dati. La fotografia viaggia con l'evento: il consumatore non rilegge il documento per decidere.
5. **Nessuna domanda sincrona.** Lo stato di una richiesta (es. "in approvazione al passo…") il modulo lo ricava dagli eventi che riceve. Un'API di sola lettura si aggiunge solo se servirà davvero.
6. **Segreti mai negli eventi** (R16); dati personali solo quelli necessari.

# 3. Modello (prima ipotesi)

| Tabella | Contenuto |
| --- | --- |
| `eone_connect.event` | Un evento: id, tipo, versione, modulo che pubblica, sistema di origine, tipo documento, chiave, correlazione (es. id del processo eWF o del carrello), fotografia (jsonb), creato da, creato il. Solo aggiunte. |
| `eone_connect.event_subscription` | Quali consumatori ricevono quali tipi di evento. |
| `eone_connect.event_delivery` | Stato per (evento, consumatore): NEW, DONE, ERROR, tentativi, ultimo errore, elaborato il. |

- **Pubblicazione:** `EventOutbox.publish(connection, event)`, sulla connessione del chiamante, come `MailOutbox.enqueue`. Le consegne si creano per i consumatori iscritti nella stessa transazione.
- **Consumo:** un job per consumatore (es. `EWF_EVENTS`, `ORD_EVENTS`) registra un gestore per tipo di evento. Ritenti con attesa crescente, poi ERROR visibile in un controllo quotidiano.
- **Risveglio:** facoltativo con `LISTEN/NOTIFY` di PostgreSQL o `runNow`, per ridurre la latenza sotto il giro del job.
- **Pulizia:** gli eventi consegnati a tutti si cancellano dopo un numero di giorni (parametro del job, come `keepDays` della coda mail).
- **Permessi:** ogni ruolo applicativo inserisce eventi e aggiorna solo le consegne del proprio consumatore (permessi o regole per riga da definire).

# 4. Primi tipi di evento

| Tipo | Da → a | Uso |
| --- | --- | --- |
| `approval.requested` | modulo → eWF | Avvio di un processo (sconto fuori listino, deroga di partita, conferma oltre soglia, reso) con la fotografia del documento |
| `approval.started` | eWF → modulo | Processo avviato, con il suo numero; oppure non avviato e perché (nessuna regola di avvio) |
| `approval.progressed` | eWF → modulo | Passo corrente, per mostrare lo stato nel modulo |
| `approval.decided` | eWF → modulo | Esito finale (approvato, respinto, annullato) con chi e quando |
| `document.changed` | connettore → moduli | Variazione di un documento del sistema di origine (ordine, consegna, fattura) nella forma R12 |

Per eWF: il modulo della suite diventa un **sistema di origine** (`backend_system` di tipo modulo) con i suoi tipi documento; l'azione di fine processo verso un modulo è la pubblicazione di `approval.decided`.

# 5. Punti aperti

| Tema | Domanda |
| --- | --- |
| Granularità dei consumatori | Un consumatore per modulo o per funzione dentro il modulo? |
| Permessi | Permessi per colonna o regole per riga (row level security) sulle consegne? |
| Eventi dal SAP | La coda degli avvii SAP e il polling di S/4 restano dentro eWF o pubblicano anche `document.changed` per gli altri moduli? |
| Scheduler con più WAR | **Verificato e corretto (1/12/2026):** lo scheduler eseguiva anche i job di altre applicazioni (lock preso, prossima esecuzione spostata, ERROR nello storico). Ora ogni scheduler legge solo i job con chiave registrata nel proprio `JobRegistry`; test con due applicazioni sullo stesso DB in `SchedulerPostgresTest`. Da eseguire in Eclipse sul DB di test. |
