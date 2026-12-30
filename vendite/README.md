# eOneSuite – Vendite

Modulo Vendite **standard** della suite (S13): carrello, prezzo dal motore, conferma e invio all'ERP. Il verticale
ceramico (`etile-vendite-*`) e i progetti dei clienti (`<cliente>-vendite-*`) stanno fuori da questo repository e
dipendono da qui (S11, S19). Documento di riferimento: **Vendite – Impostazione** (in `docs/` della suite e nel
progetto); decisioni nel Registro della suite (S12–S22).

| Progetto | Contenuto | Dipende da |
|---|---|---|
| `vendite-core` | modello (carrello, riga con quantità richiesta e confezionata), calcolo della confezione, motore prezzi a passi, porte verso l'ERP, servizi (carrello, invio all'ERP), job `VEN_INVIO_ERP`, persistenza JDBC, script del database | `platform/eone-connect`, `platform/eone-anagrafiche` |
| `vendite-connector-fake` | ERP finto (R24): ordini con esiti programmabili, materiali di esempio. Per test, demo e mockup | `vendite-core` |

Da fare, nell'ordine previsto: `vendite-connector-s4public` (dallo spike 4), `vendite-ui` e `vendite-web` (mockup di
febbraio; prima `eone_org`), gestione dei listini con archivio e pagine.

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

**Non ancora fatto, di proposito:**

- confronto del netto dopo la creazione (S18): arriva con la lettura dell'ordine nel connettore S/4 Public;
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
psql -d eone -U vendite_owner -v ON_ERROR_STOP=1 -f vendite_schema_v0.1.sql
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

## Test

- In memoria: calcolo della confezione, motore prezzi, carrello, invio con l'ERP finto (fatto, respinto, incerto prima
  e dopo la creazione, ricerca senza risposta, troppi tentativi, interruzione a metà, job).
- Su PostgreSQL (database `eone_test`, R10): `JdbcArchivioVenditePostgresTest`, con l'utente applicativo:
  `EONE_VENDITE_TEST_DB_URL`, `EONE_VENDITE_TEST_DB_USER` (`vendite_app`), `EONE_VENDITE_TEST_DB_PASSWD`. Senza le
  variabili il test si salta.
