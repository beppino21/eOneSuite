# eone-connector-s4public

Parte comune della suite verso **S/4HANA Cloud Public** (regola R11): un modulo non apre mai da sé un collegamento
a SAP, usa questo connettore. Qui stanno collegamento, autenticazione, letture, scritture ed errori. Le operazioni di
dominio (ordini, consegne, Freight Order, OdA…) stanno nei connettori dei moduli (`<modulo>-connector-s4public`).

Java 21. Nessuna dipendenza oltre a `eone-connect` (per `Json` e `JsonWriter`).

## Configurazione (R16)

Per ogni sistema, con il suo nome al posto di `NOME`, servono queste variabili d'ambiente del Tomcat:

| Variabile | Esempio |
|---|---|
| `EONE_S4_NOME_URL` | `https://my434383-api.s4hana.cloud.sap` |
| `EONE_S4_NOME_USER` | utente di comunicazione |
| `EONE_S4_NOME_PASSWD` | password: solo qui, mai in file, WAR o Git |
| `EONE_S4_NOME_LANGUAGE` | facoltativa: lingua di collegamento (`sap-language`), es. `IT` |

Fino alla migrazione di eWF sono accettate anche le vecchie `EWF_S4_NOME_*`, quando le nuove mancano.

```java
S4System s4 = S4System.fromEnv("LAMPLAST", System::getenv);
```

**Lingua di collegamento.** Senza `EONE_S4_NOME_LANGUAGE` si usa quella dell'utente di comunicazione (di solito EN).
Con la lingua impostata, ogni chiamata (letture, token, scritture) porta `sap-language=<lingua>`. Serve quando la
configurazione ha testi solo in italiano: l'API degli ordini di vendita rifiuta una condizione senza descrizione nella
lingua di collegamento (`CX_SD_SLS_INTEGRATION`, T685T; spike 4 di Vendite, 1/1/2027). I messaggi di errore di SAP
arrivano nella stessa lingua. La soluzione di fondo resta completare le traduzioni EN nella configurazione.

**Attenzione: la lingua cambia anche i codici.** Tipo documento di vendita, funzioni partner e altri codici con
conversione dipendente dalla lingua si scrivono e si leggono **nella lingua di collegamento** (tipo ordine standard:
`OR` in EN, `O` in IT; verificato il 1/1/2027). La variabile vale per il sistema, quindi per **tutti i moduli** che lo
usano nello stesso Tomcat: impostarla cambia i codici che vedono anche il carico (filtri per tipo ordine, funzione
partner dello spedizioniere). Va decisa una volta per installazione, prima dell'avvio, con la configurazione di tutti i
moduli espressa nella stessa lingua; non si cambia dopo. Finché possibile, meglio non impostarla e completare le
traduzioni EN.

## Letture

```java
Map<String, Object> po = s4.getJson(SERVICE + "PurchaseOrder('4500000190')");       // V2 o V4
List<Map<String, Object>> righe = s4.getCollection(SERVICE + "A_X?$filter=...");     // value / d.results
S4System.Entity e = s4.read(path);                                                    // dati + ETag
```

I numeri sono sempre `BigDecimal`: `S4System.decimal(v)`, oppure `decimal(v, 3)` per arrotondare.

Gli errori arrivano come `S4Exception`, con un `kind()`: `NOT_FOUND` (il documento non esiste, non è un guasto),
`UNAUTHORIZED`, `FORBIDDEN`, `BAD_REQUEST`, `SERVER_ERROR`, `UNREACHABLE`, `INVALID_RESPONSE`. Il messaggio OData è
leggibile, sia in V2 sia in V4.

## Scritture

```java
WriteResult r = s4.patch(path, e.etag(), Map.of("Campo", valore));
WriteResult r = s4.post(path, corpo);
WriteResult r = s4.action(path + "/ns.Azione", etag, parametri);
```

- Il token CSRF si chiede alla radice del servizio, si riusa e si rinnova una volta se scaduto. I cookie di
  sessione sono gestiti dal trasporto.
- La PATCH richiede l'ETag dell'ultima lettura (`If-Match`): senza, le API RAP rispondono 428.
- Le scritture **non lanciano eccezioni**: restituiscono l'esito, nella stessa forma degli handler eWF.

| Esito | Quando | Cosa fare |
|---|---|---|
| `DONE` | 2xx | proseguire |
| `REJECTED` | 4xx: SAP ha detto no, niente è cambiato | mostrare `message()`; con `conflict()` (412) rileggere e riprovare |
| `UNCERTAIN` | nessuna risposta (rete, timeout) o 5xx | **mai trattarlo come "non fatto"**: verificare in SAP prima di ripetere |

## Test senza SAP (R24)

```java
RecordedTransport t = new RecordedTransport()
        .csrf("tok")
        .on("GET", "PurchaseOrder('4500000190')", 200, RecordedTransport.resource("/po_4500000190_03.json"))
        .networkErrorOn("POST", "A_OutbDeliveryHeader");
S4System s4 = new S4System("TEST", "https://x", t);
...
t.received();   // richieste inviate, per verificare intestazioni e corpo
```

## Migrazione di eWF (passo pianificato, non ancora fatto)

`ewf-s4cloud` usa ancora la sua `S4Connection`, che fa solo letture. Per migrare:

1. sostituire `S4Connection` con `S4System`: stessi concetti, stesso `Json`, trasporto finto più ricco;
2. rinominare le variabili `EWF_S4_*` in `EONE_S4_*` nei Tomcat (nel frattempo valgono entrambe);
3. eliminare il `Json.java` locale di `ewf-s4cloud`, che non usa nessuno.
