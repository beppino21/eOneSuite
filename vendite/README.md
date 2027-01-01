# eOneSuite – Vendite

Modulo Vendite **standard** della suite (S13): carrello, prezzo dal motore, conferma e invio all'ERP. Il verticale
ceramico (`etile-vendite-*`) e i progetti dei clienti (`<cliente>-vendite-*`) stanno fuori da questo repository e
dipendono da qui (S11, S19). Documento di riferimento: **Vendite – Impostazione** (in `docs/` della suite e nel
progetto); decisioni nel Registro della suite (S12–S22).

| Progetto | Contenuto | Dipende da |
|---|---|---|
| `vendite-core` | modello (carrello, riga con quantità richiesta e confezionata), calcolo della confezione, motore prezzi a passi, porte verso l'ERP, servizi (carrello, invio all'ERP), job `VEN_INVIO_ERP`, persistenza JDBC, script del database | `platform/eone-connect`, `platform/eone-anagrafiche` |
| `vendite-connector-fake` | ERP finto (R24): ordini con esiti programmabili, materiali di esempio. Per test, demo e mockup | `vendite-core` |
| `vendite-connector-s4public` | porta `OrdiniVendita` su S/4HANA Cloud Public (`API_SALES_ORDER_SRV`): creazione con condizioni manuali (S18) e ricerca per id del carrello (S17); programma `ProvaSpike4` per lo spike sul tenant di test | `vendite-core`, `platform/eone-connector-s4public` |
| `vendite-ui` | modelli delle pagine in Java puro (nuovo ordine, ordini) e avvio comune delle webapp Vendite: configurazione, database, scheduler con il job di invio, login; materiali e listino provvisori da configurazione (S24) | `vendite-core`, `platform/eone-web` |
| `vendite-web` | webapp standard CaptainCasa (R28): pagine Nuovo ordine e Ordini, menu; ERP finto o S/4 da configurazione | `vendite-ui`, i due connettori |

Da fare, nell'ordine previsto: `eone_org` (S24, debito dichiarato), archivio e pagine dei listini (S19), lettura dei
materiali dall'ERP, ricerca di clienti e materiali, mockup di febbraio.

## La prima pietra (30/12/2026)

Un ordine percorre tutta la strada, senza pagine e senza ERP vero:

**carrello → prezzo dal motore → conferma → richiesta di invio → job → porta `OrdiniVendita` → ERP finto → esito**

- **Riga** (Impostazione, cap. 5): quantità inserita (in unità di base, colli o supporti), **richiesta** (convertita
  nell'unità di base, non cambia) e **confezionata** (arrotondata per eccesso a colli o supporti interi, ricalcolata
  sempre dalla richiesta). Vincoli: `COLLI_INTERI` (default), `SUPPORTI_INTERI`, `LIBERO`.
- **Confezione** standard dall'anagrafica imballi comune (S20); la quantità per collo è nell'unità di base del
  materiale (S22). Il verticale sostituisce la porta `Confezioni` (es. rapporti dalla partita).
- **Motore prezzi** a passi (`MotorePrezzi`, `PassoPrezzo`); lo standard ha i passi del listino di riferimento:
  prezzo base e sconti in cascata (`PassiListino`, `ListiniInMemoria`). Il verticale aggiunge i suoi passi.
- **Conferma** (S16, S17): carrello confermato e richiesta di invio salvati nella stessa transazione. Il servizio
  non chiama l'ERP.
- **Invio** (`InvioErpService`, job `InvioErpJob`): il tentativo si segna **prima** di chiamare l'ERP; dal secondo
  tentativo si cerca l'ordine per id del carrello prima di crearlo (nessun doppione anche se la risposta si perde o
  il processo si ferma a metà). Esiti: inviata, respinta (non si ritenta), incerta (si ritenta dopo 1, 2, 4… minuti,
  massimo un'ora), da verificare (oltre il numero massimo di tentativi, default 10).

- **Confronto del netto** (S17, S18, S19; dal 1/1/2027): creato o ritrovato l'ordine, il job lo rilegge (porta
  `OrdiniVendita.leggi`) e confronta il netto di ogni posizione con l'importo della riga della suite, calcolato come
  l'ERP (condizione per condizione, al centesimo). Uguale: **allineata**. Diverso: **prezzo diverso**, con le
  posizioni e gli importi nell'esito; il job va in errore e serve una persona (es. ricalcolo B in Fiori, che azzera
  il prezzo). Lettura senza risposta: resta **inviata** e si rilegge con la stessa attesa, senza ricreare nulla.

**Non ancora fatto, di proposito:**

- modifiche dell'ordine confermato (S16): dopo lo spike 5;
- tentativo immediato dopo la conferma (ammesso da S17): oggi l'invio lo fa solo il job;
- archivio dei listini: oggi solo in memoria.

## Database

Schema `vendite_core`, ruoli `vendite_owner` (proprietario di schema e tabelle, S21) e `vendite_app`
(applicazione). Script in `vendite-core/src/main/resources/db/postgres`, eseguiti con `psql`:

```
# 1. una volta, da superutente (password dalle variabili d'ambiente, mai nel file)
psql -d eone -U postgres -v owner_pwd="%VENDITE_OWNER_PASSWD%" -v app_pwd="%VENDITE_APP_PASSWD%" -f vendite_roles.sql
# 2. schema completo, come proprietario
psql -d eone -U vendite_owner -v ON_ERROR_STOP=1 -f vendite_schema_v0.2.sql
#    database gia' in v0.1: migrazione invece dello schema completo
psql -d eone -U vendite_owner -v ON_ERROR_STOP=1 -f vendite_migrate_0.1_to_0.2.sql
# 3. permessi dell'applicazione (anche dopo ogni migrazione)
psql -d eone -U vendite_owner -v ON_ERROR_STOP=1 -f vendite_grants_app.sql
```

Poi, perché `vendite_app` usi scheduler e imballi, rieseguire i permessi degli schemi di piattaforma (prevedono già
`vendite_app`): `eone_connect_grants_app.sql` ed `eone_anagrafiche_grants_app.sql`, come `eone_owner`.

**Job dello scheduler.** La riga in `eone_connect.job` (la registrerà la webapp; per ora a mano):

```sql
INSERT INTO eone_connect.job (code, job_key, description, schedule, params)
VALUES ('VEN_INVIO_ERP', 'vendite.invio-erp', 'Invio all''ERP degli ordini confermati', 'every 30s', '{"lotto":"20"}')
ON CONFLICT (code) DO NOTHING;
```

L'applicazione registra l'implementazione: `registry.register(InvioErpJob.KEY, new InvioErpJob(servizio))`.

## Connettore S/4 Public e spike 4

Configurazione dell'installazione con chiavi `vendite.s4.*` (nessun segreto; credenziali in `EONE_S4_<NOME>_*`, R16):
area vendite, campo di estensione con l'id del carrello (`campoIdEsterno`), strategia del prezzo (`COMPONENTI` con
`condizione.<codice>=<tipo SAP>`, oppure `NETTO_TESTO`). Dettagli in `ConfigurazioneS4Vendite`.

Lo spike 4 si fa con il connettore vero, non con uno script a parte:

1. copiare `vendite-connector-s4public/src/test/resources/spike4.properties.esempio` **fuori dal repository** e
   compilarlo con i dati del tenant di test (cliente, materiale, unità, campo di estensione, condizioni);
2. in Eclipse, `ProvaSpike4` → Run As → Java Application, con il percorso del file come argomento e
   `EONE_S4_TEST_URL`, `EONE_S4_TEST_USER`, `EONE_S4_TEST_PASSWD` nella scheda Environment;
3. l'uscita riporta i passi 4.1–4.3 (e 4.4–4.5 se abilitati): esito, condizioni lette da SAP, netto SAP da
   confrontare con l'importo atteso della suite;
4. 4.6–4.7 si fanno a mano in Fiori; poi si rilancia con `spike.ordine=<numero>` per rileggere le condizioni.

## Test

- In memoria: calcolo della confezione, motore prezzi, carrello, invio con l'ERP finto (fatto, respinto, incerto prima
  e dopo la creazione, ricerca senza risposta, troppi tentativi, interruzione a metà, job).
- Connettore S/4 Public con il trasporto finto (R24): corpo della richiesta nelle due strategie, componente senza
  condizione, rifiuto, rete caduta ed errore 5xx, risposta senza numero, ricerca (nessuno, uno, doppio, senza
  risposta), configurazione non valida.
- Su PostgreSQL (database `eone_test`, R10): `JdbcArchivioVenditePostgresTest`, con l'utente applicativo:
  `EONE_VENDITE_TEST_DB_URL`, `EONE_VENDITE_TEST_DB_USER` (`vendite_app`), `EONE_VENDITE_TEST_DB_PASSWD`. Senza le
  variabili il test si salta.
