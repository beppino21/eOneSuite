# vendite-web – webapp standard delle Vendite

Primo traguardo visibile (S24): **Nuovo ordine** da backoffice (cliente, righe, prezzo dal motore con la derivazione,
conferma) e **Ordini** (ordini recenti con lo stato dell'invio all'ERP). Logica delle pagine in `vendite-ui`
(provata senza server); qui le pagine CaptainCasa, le loro classi e l'assemblaggio (`AvvioVenditeWeb`,
`ModuloVenditeStandard`). `Outest` è l'unica pagina avviabile (system.xml). Stessa struttura di `carico-web` (S14).

La webapp avvia **un suo scheduler** con il job `VEN_INVIO_ERP` (lo registra da sé in `eone_connect.job` alla prima
partenza): alla conferma l'invio parte subito, poi il job riprova gli incerti e confronta il netto (S17, S18).

## Avvio sul PC di sviluppo

1. **Database**: `vendite_core` 0.2 e permessi (README di `vendite/`), più `eone_connect_grants_app.sql` ed
   `eone_anagrafiche_grants_app.sql` come `eone_owner` (danno a `vendite_app` scheduler e imballi).
2. **Configurazione**: copiare `vendite-web.properties.esempio` in `C:\eone\vendite\vendite-web.properties`. Per
   cominciare va bene così: ERP finto, dati di esempio, ingresso senza login.
3. **Segreti** in `<Tomcat>\bin\setenv.bat`: `set VENDITE_WEB_DB_PASSWORD=...` (con `erp=s4` anche `EONE_S4_TEST_*`).
4. **Build**: Maven install sulla radice, poi deploy come `carico-web` (stesso Tomcat): indirizzo
   `http://localhost:<porta>/vendite-web/Outest.risc`.

Se l'avvio non riesce, Tomcat non pubblica la webapp e il motivo è nel log (`localhost.<data>.log`).

## Prova con i dati di esempio

Nuovo ordine: cliente `CLIENTE-DEMO`, materiale `GRANULO-PE`, quantità `1234`, confezione *libera* → prezzo 12,50
con sconti del 10% e del 5% (netto 10,6875). Conferma → in **Ordini** lo stato passa a *Creato nell'ERP* (numero
dall'ERP finto) con il netto confrontato. Gli ordini dell'ERP finto si perdono al riavvio di Tomcat; quelli della
suite restano nel database.

## Da verificare alla prima esecuzione

- che CaptainCasa trovi le pagine (`/vendite/NuovoOrdine.xml`) e accetti le `t:combobox` con `t:comboboxitem`;
- la selezione della riga nella griglia (derivazione del prezzo) e il link "Rimuovi" nella riga;
- che lo scheduler parta con l'utente `vendite_app` (permessi su `eone_connect`).

## Debiti dichiarati (S24)

Società, valuta e utente da configurazione (poi `eone_org`); materiali e listino provvisori nel file (poi archivio
dei listini, S19, e lettura dei materiali dall'ERP); nessuna ricerca di clienti e materiali.
