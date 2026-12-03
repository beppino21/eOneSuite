# eOneSuite – Preparazione carico

Prodotto per composizione dei viaggi, preparazione del prelievo (BPM) e carico camion con il magazzino
(RFID o altro), integrato con S/4HANA Cloud Public Edition e, in opzione, con SAP TM.
Primo cliente: Lamplast, che sostituisce il "Preparazione carico" R/3. Candidato al riuso: il verticale
ceramico (carico camion, percorsi, costi).

| Modulo | Contenuto | Dipende da |
|---|---|---|
| `carico-core` | modello (Viaggio → BPM → righe → partite/colli), macchina a stati, stima imballi, pallet e lordo, saturazione, servizi, persistenza JDBC, schema SQL | solo JDK |
| `carico-connector-s4public` | `ConnettoreSapPe` (schedulazioni, stock E, consegne, uscita merci), `FreightUnitLookup` | core, `platform/eone-connector-s4public` |
| `carico-tm` | `TmTrasporti`: Freight Order, FU, pesi, costi (opzionale) | core, carico-connector-s4public |
| `carico-wms-rest` | servlet REST JSON per il magazzino (`/api/carico/*`) | core |

**Regole**

- Il core non importa mai classi degli adattatori.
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
  - `TmTrasporti`: i payload delle azioni; la PATCH del peso corrisponde al test aperto n. 1.
  - `FreightUnitLookup`: il filtro è verificato; nomi dell'entità e dei campi da allineare al `$metadata`.
- **Ipotesi:** `TranspBaseDocumentItem = 100001` significa posizione 10 + schedulazione 0001.

## Database

Lo script `carico-core/src/main/resources/db/postgres/V001__schema_carico.sql` crea lo schema `carico`.
È separato da `eone_connect` e dagli schemi di eWF.

## API per il magazzino

L'autenticazione avviene con l'header `X-Api-Key`.

| Metodo | Percorso | Effetto |
|---|---|---|
| GET | `/api/carico/viaggi` | Viaggi caricabili (stati 4 e 5) |
| GET | `/api/carico/viaggi/{id}` | dettaglio |
| POST | `/api/carico/viaggi/{id}/inizio` | 4 → 5 |
| POST | `/api/carico/viaggi/{id}/colli` | registra un pallet (idempotente su `idCollo`) |
| PUT | `/api/carico/viaggi/{id}/camion` | targa, rimorchio, container, sigilli, VGM |
| POST | `/api/carico/viaggi/{id}/chiusura` | 5 → 6, con pesi effettivi verso TM se attivo |

Codici di errore:

- 409: transizione non ammessa;
- 400: JSON non valido;
- 401: chiave errata.

## Piattaforma

- Il collegamento a S/4 passa dal connettore comune `platform/eone-connector-s4public` (R11): il carico non ha un
  suo client HTTP. Configurazione e segreti da variabili d'ambiente `EONE_S4_<NOME>_*` (R16).
- Le scritture verso SAP restituiscono un esito FATTO / RESPINTO / INCERTO: un INCERTO non si ripete senza prima
  verificare in SAP.
- I job schedulati del carico (aggiornamento dello stock E, ricalcolo costi) useranno lo scheduler di `eone-connect` (R15).
- Il carico è **il modulo dei carichi**: il futuro modulo Vendite non li reimplementa, gli parla con la coda eventi.
