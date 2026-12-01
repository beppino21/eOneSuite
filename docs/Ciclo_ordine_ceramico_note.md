# Ciclo dell'ordine ceramico – note di analisi

**Stato:** bozza 0.6 – 1 dicembre 2026 (0.2: priorità tra scoperti, filtro partita e stock "adatto", distinzione approntamento/carico, trasporto su Public; 0.3: API del fido trovata, rimando al documento "Connettore Vendite"; 0.4: C10 da rivedere, impegno MM come alternativa al blocco fisico; 0.5: riuso di eWF, SSO e scheduler, agenti esterni, coda eventi comune; 0.6: relazione agente → clienti nella suite, criterio dei confini tra moduli, mappa dei moduli; scheduler con più applicazioni verificato e corretto). Raccoglie le decisioni emerse nel ragionamento iniziale sul ciclo dell'ordine di vendita (inserimento → fatturazione; resi e contestazioni da affrontare). Architettura di riferimento: **S/4HANA Public Cloud**; R/3 meno vincolante (le RFC mancanti si possono scrivere).

**Documenti collegati:** Connettore Vendite – inventario API; Suite e-One – Coda eventi tra moduli; Suite e-One – Regole della suite; eWF – Registro delle decisioni (D20, D21, D23, D24); Lezione Job e schedulazione; eWF – Identity provider e SSO; Whiteboard "Suite e-One – mappa dei moduli" (https://claude.ai/artifact/6tZcfXcvEEF43M8fZZbVgs).

**Convenzione:** i nomi dei documenti non contengono la versione; la versione sta solo in questa riga "Stato".

# 1. Principio

**SAP è il sistema dei documenti; la suite è il sistema del lavoro.** Ogni dato ha un solo proprietario.

- SAP registra i fatti con valore legale, contabile o di magazzino: ordine accettato (con il prezzo concordato), consegna, uscita merci, fattura, movimenti di magazzino. SAP può registrare un prezzo che non ha calcolato: conta che il calcolo sia in un posto solo.
- La suite possiede ciò che organizza il lavoro attorno ai documenti: carrello, prezzo proposto, fase, disponibilità per partita, prenotazioni, approntamenti, carichi, calendari di carico, cruscotti.
- Il confine è dove un fatto della suite diventa legale o di magazzino: lì la suite scrive in SAP (crea l'ordine, attribuisce la partita, protegge/libera la quantità prenotata, fissa la data, crea le consegne al carico).

# 2. Decisioni prese

| N. | Decisione | Note |
| --- | --- | --- |
| C01 | L'ordine nasce nel **carrello** della suite (prezzo dal motore di listino, discusso con il cliente) ed entra in SAP solo dopo l'accettazione del cliente. | Già deciso per eTile NEXT. |
| C02 | La **fase** è un dato della suite, **per posizione**, registrata come **quantità per fase** (storno + nuova riga, come MOVILO). Fase mostrata e fase di testata sono derivate con regole configurabili. | Una posizione divisa su più approntamenti è in più fasi insieme. |
| C03 | Le fasi sono **configurazione per cliente** (elenco, ordine, evento che le fa scattare, effetto sulla disponibilità). Le fasi di origine SAP (OR, TR, UM, FT…) si **leggono** da SAP con polling e `sync_state`, mai impostate a mano. | Copia della fase in un campo di estensione dell'ordine SAP ammessa solo come copia dichiarata, a senso unico. |
| C04 | Un ordine può generare **più approntamenti**; un approntamento può comprendere **posizioni di ordini diversi**. | L'approntamento è un'entità della suite, non una consegna SAP. |
| C05 | La **data di carico** si calcola all'inserimento: copertura (stock di partita o fine EVP + buffer) + primo slot del **calendario di carico a capacità finita** (m² e kg) dopo copertura e tempi di preparazione. Lo slot è dell'**ordine**. | Calendario interrogato in modo sincrono dal carrello. |
| C06 | **Consegna completa o parziale** si decide all'inserimento dell'ordine. | Completa: una sola quota di capacità alla data della copertura più tarda. Parziale: una quota per data di copertura. |
| C07 | Nel carrello **nessuna prenotazione trattenuta**: all'accettazione si **ricalcolano** copertura e data. | La data mostrata durante la trattativa è indicativa. |
| C08 | **Job notturno** di consistenza: verifica che le coperture promesse reggano e cerca stock nuovo per gli ordini scoperti; in base a regole può **confermare** ordini scoperti con stock "adatto". | Job dello scheduler di eone-connect (R15). |
| C09 | I **cruscotti operativi** (richiesta approntamento, preparazione, carico) sono code di lavoro del modulo ordini, **non processi eWF**. eWF resta per le decisioni: sconti fuori listino, fido, deroghe di partita, resi. | Evita di trasformare eWF in un gestore di code generico. |
| C10 | **ATP di SAP spento** (gruppo di verifica senza controllo) per i materiali gestiti dalla suite: SAP accetta data e quantità passate dalla suite. | **Da rivedere secondo l'esito dello spike 1** (Connettore Vendite, 3.3): se la protezione delle partite si fa con impegni MM, l'ATP va acceso almeno sulle consegne. Resta fermo il principio: la promessa al cliente la calcola solo la suite. |
| C11 | La **priorità tra ordini scoperti** è una **regola configurabile**: elenco ordinato di criteri con verso (es. cliente preferenziale, data richiesta, data inserimento, data di carico promessa). Alcuni clienti possono avere la precedenza indipendentemente dalle date. | La stessa funzione serve il job notturno e i cruscotti manuali, con un simulatore che usa lo stesso codice (come D20). |
| C12 | **Una sola partita copre una posizione.** La posizione porta un **filtro partita** impostato all'inserimento, prima che la partita esista (tipicamente la scelta; default di configurazione "1"). Una partita è **"adatta"** se rispetta il filtro e ha da sola disponibilità sufficiente per l'intera quantità della posizione. | Il filtro si esprime sugli **attributi della partita** (anagrafica partita della suite), non sui caratteri del codice: la composizione del codice è un dettaglio di installazione e di collegamento a SAP. |
| C13 | **Approntamento** = operazioni di preparazione della merce per l'evasione (es. trasferimento in area di carico). **Carico** = carico del camion: genera la/le **consegne SAP**. | Le consegne nascono al carico, quando contenuto e partite sono definitivi (coerente con 3.1). |
| C14 | Su Public il **documento di trasporto classico (VT01N) non esiste**; l'alternativa standard è TM (freight unit / freight order). Il **carico resta un'entità della suite**; l'eventuale ordine di trasporto TM è un'opzione da valutare, non un requisito. | Vedi la valutazione TM già fatta per il cliente del Buono Prelievo (pesi e pallet da imballi custom, freight unit create prima delle consegne). |
| C15 | Il controllo **"questa posizione si può caricare?"** sta nella suite, prima della chiamata a SAP: l'API delle consegne crea consegne anche con blocco di consegna sulla posizione. | Vedi Connettore Vendite, cap. 3. |
| C16 | Gli **agenti di commercio** possono inserire ordini **anche da fuori azienda** e vedono **solo i propri clienti**. | Stesso realm degli interni con gruppo "agenti" e **MFA obbligatoria**; HTTPS. Filtro agente → clienti **sempre nel servizio**, mai solo nella pagina (principio di R04). Pagine dedicate per tablet/telefono, stessi servizi (come D21). |
| C17 | Lo **sconto o le condizioni fuori listino si approvano nel carrello**, prima di inviare la conferma d'ordine al cliente: processo eWF su un documento della suite. | `releaseApprovalRequest` di SAP resta per casi secondari (modifiche a ordini già in SAP, ordini entrati da altri canali). |
| C18 | Il modulo ordini e eWF si scambiano richieste ed esiti attraverso la **coda eventi comune** in `eone_connect`. | Decisione di piattaforma: documento "Suite e-One – Coda eventi tra moduli". |
| C19 | **`eone_org` si estrae da `ewf_org` prima di scrivere il modulo ordini**: utenti e organizzazione comuni (R06). | Il commerciale del carrello è anche il richiedente del processo eWF: due tabelle utenti sarebbero la divergenza che le Regole vogliono evitare. |
| C20 | La **relazione agente → clienti** vive nella suite (estensione cliente), non più nei ruoli partner di SAP. | Se SAP ne ha ancora bisogno a valle (provvigioni, statistiche, stampe), la suite scrive l'agente come partner nell'ordine al momento della creazione: copia dichiarata, a senso unico. |
| C21 | **Criterio dei confini tra moduli:** ciò che deve salvarsi nella **stessa transazione** sta nello **stesso modulo**; tra moduli diversi solo eventi (coda comune) o letture tramite servizio. | Prenotazione della partita, posizione d'ordine e quota del calendario si salvano insieme (C05, concorrenza): stanno nello stesso modulo. |

# 3. Conseguenze di disegno

## 3.1 Approntamento, carico e consegne SAP

- Un approntamento può comprendere posizioni di ordini diversi; un carico raccoglie ciò che sale su un camion (anche groupage con destinatari diversi).
- Le consegne SAP si creano **al carico**. SAP le divide secondo i propri criteri (destinatario, punto di spedizione, itinerario…): un carico può produrre **più consegne**.
- L'approntamento può comportare movimenti di magazzino: se l'area di carico è un magazzino SAP diverso, il trasferimento è un movimento SAP (via API dei documenti materiale); se è solo una posizione fisica gestita dal WMS RFID, SAP non ne sa nulla. Da decidere per installazione.
- Il flag di consegna completa in SAP va tenuto coerente con C06 o lasciato spento, con la regola applicata dalla suite: un flag acceso in SAP impedirebbe le consegne parziali decise dalla suite.

## 3.2 Calendario di carico

- Prenotazione di capacità **per ordine, divisa in quote per data** (m² e kg per quota). Approntamenti e carichi consumano o ridistribuiscono le quote; il carico è la realizzazione concreta dello slot.
- Concorrenza sull'ultimo slot libero: blocco della riga dello slot nella stessa transazione della prenotazione (come `SELECT … FOR UPDATE` sui processi eWF).

## 3.3 Job notturno di consistenza

Due parti, entrambe idempotenti e a lotti, con parametri nel DB:

1. **Verifica delle promesse:** copertura ancora valida (storni, partite bloccate, EVP slittate, partita versata che non rispetta il filtro della posizione). Se non regge: la quantità torna nella fase "scoperto", la data si ricalcola, il commerciale riceve un avviso (coda mail di eone-connect).
2. **Copertura degli scoperti:** gli scoperti si ordinano con la regola di priorità (C11); per ciascuno si cerca una partita adatta (C12). Se la regola consente la conferma automatica, attribuisce la partita, prenota la capacità nel calendario e aggiorna la fase. Se serve un consenso apre un processo eWF.

Il job notturno è la rete di sicurezza; in seguito si può aggiungere una copertura immediata al versamento per gli ordini prioritari.

## 3.4 Protezione in SAP delle partite prenotate

SAP non deve poter usare per altro la quantità di partita prenotata dalla suite. Due strade, da confrontare con lo spike 1 (dettagli nel Connettore Vendite, 3.3):

- **A. Impegno MM per materiale-partita**, riutilizzato e aggiornato via API, come gli impegni della soluzione All-in-one su R/3. Protezione **logica**: vale per chi fa il controllo disponibilità con un ambito che include le prenotazioni, quindi richiede l'ATP acceso almeno sulle consegne (C10 da rivedere). Non protegge dai movimenti manuali di magazzino. Più leggero: nessun documento materiale per ogni variazione.
- **B. Stock bloccato (344/343)**, preferibilmente a livello di partita (versato non attribuito). Protezione **fisica**, valida per tutti; ATP degli ordini spento. Più pesante: un documento materiale per ogni blocco/sblocco e un 343 al carico.

Criterio: quanto il magazzino del cliente tipo movimenta a mano nelle app SAP. **È il primo spike da fare.**

## 3.5 Storico per le ricerche in inserimento

Ultime partite spedite e materiali acquistati: **copia locale dichiarata** (R07), alimentata da un job dalle consegne con uscita merci (e dalle fatture), con origine e data di aggiornamento. Interrogare SAP via OData su anni di storia a ogni ricerca non è praticabile.

# 4. Approvazioni

## 4.1 I processi eWF del ciclo

| Processo | Documento | Chi lo avvia | Azione finale |
| --- | --- | --- | --- |
| Sconto / condizioni fuori listino (C17) | Carrello (suite) | Modulo ordini | Il modulo sblocca l'invio della conferma |
| Deroga di partita (fuori filtro, tono diverso) | Posizione (suite) | Job notturno o Playmaker | Il modulo attribuisce la partita |
| Conferma automatica oltre soglia | Posizione (suite) | Job notturno | Il modulo conferma la copertura |
| Fido | Ordine (SAP) | Polling degli ordini con blocco credito | Rilascio o rifiuto in SAP (`API_SLS_DOC_WITH_CREDIT_BLOCK`) |
| Reso / contestazione | Pratica (suite) | Modulo contestazioni | Il modulo crea in SAP reso o richiesta di nota di credito |

Il fido segue lo schema di D23 ("SAP trattiene, eWF decide") ma chiude con un'API; gli altri hanno come documento un oggetto della suite (schema "senza blocco SAP" di D24).

## 4.2 API SAP

- `API_SALES_ORDER_SRV` (SAP_COM_0109) espone le azioni `releaseApprovalRequest` e `rejectApprovalRequest`; lo stesso per le offerte. Il motivo di approvazione si determina con la BAdI `SD_APM_SET_APPROVAL_REASON`. Con C17 serve per i casi secondari (modifiche a ordini già in SAP, ordini da altri canali), senza il passo finale nella My Inbox.
- **Fido:** `API_SLS_DOC_WITH_CREDIT_BLOCK` (Sales Document with Credit Block – Read, Check, Release, Reject; SAP_COM_0325). Rischio: decisioni di credito documentate (DCD) bloccate che impediscono il rilascio; il connettore deve gestire l'esito "rilascio non possibile".
- Richiesta nota di credito creata via API: blocco fatturazione predefinito Y8, rimovibile con PATCH. Blocco naturale per la chiusura di una contestazione.

# 5. Riuso della piattaforma

## 5.1 eWF

- **Sistema di origine "modulo della suite"** in `backend_system`, con i tipi documento nuovi (carrello, posizione d'ordine, pratica).
- **Avvio e decisione via coda eventi comune** (C18): il modulo pubblica la richiesta nella sua transazione; eWF la consuma; l'azione di fine processo pubblica l'esito verso il modulo.
- La **fotografia viaggia con l'evento**: eWF non rilegge il carrello per decidere. Adattatore solo per scheda PDF e link "apri nel modulo" (vocabolario neutro di R14).
- Lo **stato dell'approvazione** si vede nel modulo, ricavato dagli eventi ricevuti.

## 5.2 Utenti e SSO

- Login: Keycloak, realm `eone`, client `ordini` accanto a `ewf`; nessun codice nuovo (R01, R05).
- Utenti e organizzazione comuni in `eone_org` (C19).
- **Ruoli applicativi** del modulo (R03): commerciale, agente, ufficio spedizioni, Playmaker, magazzino, amministrazione; da gruppi dell'IdP o assegnati nel modulo, per cliente.
- **Agenti esterni** (C16, C20): gruppo "agenti" con MFA, relazione agente → clienti nella suite, filtro nel servizio.
- **Shell** (R19): con due moduli serve, per passare dal carrello all'approvazione senza rientrare.

## 5.3 Scheduler

| Job | Frequenza indicativa | Note |
| --- | --- | --- |
| Variazioni da SAP (ordini, consegne, fatture) → fasi | ogni minuto | `SyncState` per oggetto |
| Consistenza e copertura scoperti (C08) | notturno | Lungo: a lotti, con `stopRequested()` |
| Storico spedizioni e acquisti (copia R07) | notturno o orario | Incrementale |
| Consumo coda eventi (esiti da eWF) | ogni 30 s | Idempotente |
| Ordini con blocco credito → richiesta a eWF | ogni minuto | Oppure dentro il job delle variazioni |

Codici dei job con il prefisso del modulo (`EWF_`, `ORD_`). **Scheduler con più applicazioni sullo stesso DB: verificato e corretto (1/12/2026).** Prima della correzione uno scheduler prendeva anche i job di altre applicazioni (lock, prossima esecuzione spostata, ERROR nello storico); ora ognuno legge solo i job con chiave registrata nel proprio `JobRegistry`. Test con due applicazioni in `SchedulerPostgresTest`, da eseguire sul DB di test.

## 5.4 Interventi di piattaforma resi necessari dal modulo ordini

1. Estrazione di `eone_org` (C19).
2. Coda eventi comune (C18).
3. Sistema di origine "modulo della suite" in eWF.
4. ~~Verifica dello scheduler con più WAR~~ — fatta e corretta.
5. Shell minima.

# 6. Mappa dei moduli

Applicando C21 (stessa transazione = stesso modulo) e il principio "decisione = processo eWF, lavoro = modulo". La stessa mappa è disegnata sulla Whiteboard "Suite e-One – mappa dei moduli" (https://claude.ai/artifact/6tZcfXcvEEF43M8fZZbVgs).

## 6.1 Piattaforma (si installa con il primo modulo)

| Pezzo | Contenuto |
| --- | --- |
| Identità | Keycloak (o IdP del cliente), realm `eone`, un client per modulo, MFA per agenti ed esterni |
| Organizzazione `eone_org` | Utenti, team, aree, società, divisioni (C19) |
| eone-connect | Scheduler, punti di ripresa, coda mail, **coda eventi** (C18) |
| Connettori | **Connettore Vendite** (`OrdiniVendita`, `Stock`, `Spedizione`, `Decisioni`, `Variazioni`) per S/4 Public, R/3, finto; in seguito gli altri |
| Shell | Accesso unico ai moduli concessi |

## 6.2 Moduli

| Modulo | Contenuto | Stato |
| --- | --- | --- |
| **eWF** (trasversale) | Approvazioni: sconto fuori listino, deroga di partita, conferma oltre soglia, fido, decisione sulle contestazioni | Esistente; da adattare (sistema di origine "modulo", coda eventi) |
| **Vendite ceramica** | Componenti nello stesso schema e nella stessa applicazione: anagrafica partite ed estensione cliente (agenti, scatole/pallet, filtri, preferenze); EVP, movimenti, disponibilità e prenotazioni (Playmaker); carrello, listini, invio a SAP, fasi; approntamenti, carichi, calendari di carico; cruscotti; job notturno | Nuovo: è il modulo Vendite di eTile NEXT portato nella suite |
| **Contestazioni e resi** | Pratica, sopralluogo, allegati, comunicazioni con il cliente; decisione con eWF; crea in SAP reso, richiesta di nota di credito o ordine sostitutivo | Nuovo, separato: ciclo di vita proprio, legato agli ordini per riferimento ed eventi |
| **WMS RFID** (fcs) | Magazzino a pallet, uscite al carico | Esistente fuori dalla suite; convergenza da valutare (Regole, cap. 7) |
| **Portale B2B** | Clienti esterni (R04) | Futuro |

## 6.3 Da verificare

- **Conto lavoro e campioni** prenotano anch'essi partite: per C21 o entrano nel modulo Vendite ceramica, o diventano moduli che prenotano tramite un servizio sincrono del modulo, con transazione propria e compensazione. Da decidere quando si affrontano.
- **Vendite ceramica è grande:** se un giorno servirà vendere i calendari di carico da soli, si separano come modulo che espone un servizio di prenotazione della capacità; oggi non c'è il motivo.

# 7. Spike sul tenant di test

L'elenco completo è nel Connettore Vendite, cap. 6. In ordine di importanza per il disegno:

1. **Confronto delle protezioni delle partite:** impegno MM per materiale-partita (con consegna creata fuori dalla suite, ATP spento sugli ordini e acceso sulle consegne, uscita merci manuale) contro ciclo 344 → 343 → consegna → uscita merci (3.4). Decide la strada e la revisione di C10.
2. ATP spento per gruppo di verifica: creazione ordine e consegna via API con data e quantità imposte (C10).
3. Creazione delle consegne al carico via API, con più ordini e destinatari diversi (C13).
4. Rilascio e rifiuto del fido con `API_SLS_DOC_WITH_CREDIT_BLOCK`.
5. Ordine trattenuto con motivo di approvazione e chiuso con `releaseApprovalRequest` / `rejectApprovalRequest` (casi secondari).

# 8. Punti aperti

| Tema | Domanda |
| --- | --- |
| Protezione delle partite | Impegno MM (A) o stock bloccato (B)? Quanto il magazzino del cliente tipo movimenta a mano in SAP? Sentire i colleghi dell'installazione R/3. |
| Cosa vede l'agente | Prezzi, condizioni, fido (magari solo come semaforo), partite? SAP ha ancora bisogno dell'agente nell'ordine (provvigioni, statistiche)? |
| Conferma automatica o consenso | Con quali regole il job conferma da solo e quando serve un processo eWF (es. cliente, importo, scostamento della data)? |
| Filtro partita | Quali attributi oltre alla scelta (tono, calibro, imballo)? Default per installazione e per cliente (estensione cliente della suite)? |
| Codice partita | Verificare la composizione del codice: la scheda anagrafiche/partite v0001 prevedeva la scelta su due caratteri; qui è indicata come primo carattere. |
| Movimenti dell'approntamento | Il trasferimento in area di carico è un movimento SAP o solo WMS? |
| Trasporto | Serve un documento di trasporto in SAP (freight order TM) o basta il carico nella suite con le consegne SAP? |
| Contestazioni e resi | Analisi del modulo da fare. |
| Conto lavoro e campioni | Dentro Vendite ceramica o moduli separati con servizio di prenotazione (6.3)? |
