# eOneSuite – Preparazione carico

Prodotto per composizione dei viaggi, preparazione del prelievo (BPM) e carico camion con il magazzino
(RFID o altro), integrato con S/4HANA Cloud Public Edition e, in opzione, con SAP TM.
Primo cliente: Lamplast, che sostituisce il "Preparazione carico" R/3. Candidato al riuso: il verticale
ceramico (carico camion, percorsi, costi).

| Modulo | Contenuto | Dipende da |
|---|---|---|
| `carico-core` | modello (Viaggio → BPM → righe → partite/colli), macchina a stati, stima imballi, pallet e lordo, saturazione, servizi, persistenza JDBC, schema SQL | solo JDK |
| `carico-connector-s4public` | `ConnettoreSapPe` (schedulazioni, stock E, consegne, uscita merci) | core, `platform/eone-connector-s4public` |
| `carico-wms-rest` | servlet REST JSON per il magazzino (`/api/carico/*`) | core |
| `carico-ui` | logica degli schermi senza pagine (`*Modello`, provati senza server) e avvio comune delle webapp (`AvvioWebCarico`, configurazione, sessione) | core, `platform/eone-web`, CaptainCasa (provided) |
| `carico-web` | webapp STANDARD (war): pagine CaptainCasa e loro classi; qui si disegnano nel Toolset e si provano. Le webapp dei clienti si costruiscono sopra (overlay) | carico-ui, connettore |

**Regole**

- Il core non importa mai classi degli adattatori.
- Le schermate standard stanno nella webapp `carico-web`; la webapp del cliente si costruisce sopra (overlay
  Maven del war) e contiene solo i file che sostituisce (regola R27 della suite).
- Il codice di un cliente non entra qui. Il cliente ha un suo progetto, per esempio `lamplast-carico`, che
  implementa le interfacce di `it.eone.carico.core.porte`. Le principali sono `RisolutoreImballi` e
  `RegoleCompatibilita`.

Le convenzioni sono quelle di eonesuite: ogni modulo è autonomo, senza pom padre, `groupId` `it.eone.carico`,
`release 21`.

## Stato dello scheletro

- **Testato (20 test):**
  - macchina a stati 0–3 / 4–7;
  - stima;
  - servizi di preparazione;
  - client OData (parti pure);
  - contratto JSON verso il magazzino.
- **Scritto ma mai eseguito su database:** `JdbcViaggioRepository`.
- **Scheletri con `TODO`:**
  - `ConnettoreSapPe`: schedulazioni, consegne e spostamento data. Servizi e campi sono quelli previsti,
    da provare con Postman.
- **Ipotesi:** `TranspBaseDocumentItem = 100001` significa posizione 10 + schedulazione 0001.

## Database

Schema `carico_core`, utenti `carico_owner` (proprietario) e `carico_app` (applicazione), come eWF (R08, R10).
Gli script sono in `carico-core/src/main/resources/db/postgres` e si eseguono con `psql`:

```
# 1. una volta, da superutente (le password dalle variabili d'ambiente, mai nel file)
psql -d eone -U postgres -v owner_pwd="$CARICO_OWNER_PASSWD" -v app_pwd="$CARICO_APP_PASSWD" -f carico_roles.sql
# 2. schema completo, come proprietario
psql -d eone -U carico_owner -f carico_schema_v0.10.sql
# 3. permessi dell'applicazione (anche dopo ogni migrazione)
psql -d eone -U carico_owner -f carico_grants_app.sql
```

Dal 28/12 il carico usa anche l'anagrafica imballi comune (`platform/eone-anagrafiche`, schema
`eone_anagrafiche`, proprietario `eone_owner`). Gli script sono in
`platform/eone-anagrafiche/src/main/resources/db/postgres`:

```
# 1. una volta, da superutente
psql -d eone -U postgres -v owner_pwd="$EONE_OWNER_PASSWD" -f eone_anagrafiche_roles.sql
# 2. schema, come proprietario (pgAdmin va bene)
psql -d eone -U eone_owner -f eone_anagrafiche_schema_v0.1.sql
# 3. permessi alle applicazioni (carico_app e, quando ci sara', vendite_app; rieseguibile)
psql -d eone -U eone_owner -f eone_anagrafiche_grants_app.sql
```

Per Lamplast non servono: la webapp non usa queste tabelle (gli imballi restano ZIMBAL_3) e parte anche senza lo
schema; la libreria e' nel WAR solo perche' sta in carico-core.

Database esistenti, come `carico_owner` e in ordine (si possono rieseguire; non contengono `\set`, vanno bene
anche da pgAdmin), poi di nuovo `carico_grants_app.sql`:
- alla 0.1 (prima del 9/12): `carico_migrate_0.1_to_0.2.sql`, poi il successivo;
- alla 0.2 (prima del 12/12): `carico_migrate_0.2_to_0.3.sql`, poi il successivo;
- alla 0.3 (12/12 notte): `carico_migrate_0.3_to_0.4.sql`.

La prova su PostgreSQL (`JdbcViaggioRepositoryPostgresTest`) gira solo con le variabili
`EONE_CARICO_TEST_DB_URL`, `EONE_CARICO_TEST_DB_USER` (= `carico_app`) e `EONE_CARICO_TEST_DB_PASSWD`,
su un database di **test**; senza, Maven la salta.

## API per il magazzino

L'autenticazione avviene con l'header `X-Api-Key`.

| Metodo | Percorso | Effetto |
|---|---|---|
| GET | `/api/carico/viaggi` | Viaggi caricabili (stati 4 e 5) |
| GET | `/api/carico/viaggi/{id}` | dettaglio |
| POST | `/api/carico/viaggi/{id}/inizio` | 4 → 5 |
| POST | `/api/carico/viaggi/{id}/colli` | registra un pallet (idempotente su `idCollo`) |
| PUT | `/api/carico/viaggi/{id}/camion` | targa, rimorchio, container, sigilli, VGM |
| POST | `/api/carico/viaggi/{id}/chiusura` | 5 → 6 |
| POST | `/api/carico/viaggi/{id}/spedizione` | 6 → 7: una consegna per BPM in SAP e uscita merci; risponde `{consegne, viaggio}`. Ripetibile: riparte dal BPM non finito |

I Viaggi presi in mano dall'ufficio (carico manuale, `conduzione: MANUALE`) non compaiono nell'elenco e ogni
scrittura su di loro risponde 409.

Codici di errore:

- 409: transizione non ammessa (anche: Viaggio in carico manuale);
- 502: SAP ha rifiutato la consegna o l'uscita merci (il messaggio dice cosa controllare);
- 400: JSON non valido;
- 401: chiave errata.

## Piattaforma

- Il collegamento a S/4 passa dal connettore comune `platform/eone-connector-s4public` (R11): il carico non ha un
  suo client HTTP. Configurazione e segreti da variabili d'ambiente `EONE_S4_<NOME>_*` (R16).
- Le scritture verso SAP restituiscono un esito FATTO / RESPINTO / INCERTO: un INCERTO non si ripete senza prima
  verificare in SAP.
- I job schedulati del carico (aggiornamento dello stock E, ricalcolo costi) useranno lo scheduler di `eone-connect` (R15).
- Il carico è **il modulo dei carichi**: il futuro modulo Vendite non li reimplementa, gli parla con la coda eventi.
