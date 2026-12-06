# Peso lordo e pallet da imballo cliente in SAP TM – stato verificato

**Stato:** 0.3 – 4 dicembre 2026 (sera: strada della consegna verificata). Release S/4HANA Cloud Public Edition **2608**, tenant di sviluppo F46.
Da ricontrollare a ogni nuova release (vedi "Come ripetere la verifica").

## La domanda

Lamplast calcola peso lordo e numero di pallet dall'**imballo** in tabella custom (cliente + materiale, oppure
solo materiale). SAP TM, invece, costruisce le Freight Unit (FU) con i dati del materiale (MARM e pesi in
anagrafica). Si può far arrivare in FU e Freight Order (FO) il peso e il numero di pallet calcolati dall'imballo,
restando dentro SAP?

## Esito in breve

**No, alla release 2608.** Il peso della posizione d'ordine non si può modificare né con la key-user
extensibility né con ABAP Cloud, la costruzione delle FU non ha punti di estensione, e sul Freight Order le
righe prodotto non si possono modificare. Il calcolo dall'imballo è pronto e verificato, ma il risultato non si
può scrivere né sull'ordine né sul Freight Order.

**Decisione e verifica (4 dicembre 2026):** il peso giusto entra in SAP **sulla consegna**, creata a carico concluso
dall'app di preparazione carico. La FU nasce dalla consegna e ne riprende il peso; il Freight Order del camion lo
crea l'app e gli assegna le FU. Verificato sul tenant di test: vedi verifiche 5–7 e "Strada scelta".

## Verifiche eseguite

| # | Cosa | Come | Risultato |
|---|---|---|---|
| 1 | BAdI key-user dell'ordine di vendita | Parametri Changing di `SD_SLS_MODIFY_ITEM`, `SD_SLS_MODIFY_ITEM_BUSINESS`, `SD_SLS_FINALIZE` | Nessun campo peso o volume. `SD_SLS_MODIFY_ITEM` gestisce solo campi custom |
| 2 | ABAP Cloud (developer extensibility) | EML su `I_SalesOrderTP`, `GET PERMISSIONS` su `ItemGrossWeight` / `ItemNetWeight`, ordine 625 pos. 10, mandante 100 (classe `ZCL_TEST_EPL_WEIGHT`) | **Entrambi in sola lettura** |
| 3 | Costruzione delle FU | Prove con Postman su `api_freightunit` (ordine 625, 2.000 kg) | La FUBR divide per pallet EPL secondo le unità di misura del materiale (FU da 750 + 750 + 500). Nessuna BAdI per la costruzione delle FU |
| 4 | PATCH del peso sulla riga prodotto (PRD) del Freight Order | Postman su `api_freightorder` (scenario SAP_COM_0905), 4 dicembre 2026 | **Rifiutata:** `RAP_TM_TOR/008 – CRUD operations allowed only for local items`. Sul FO si modificano solo le righe locali; il dato delle righe prodotto appartiene alla FU |
| 5 | PATCH del peso lordo sulla posizione di consegna | Postman su `API_OUTBOUND_DELIVERY_SRV;v=0002`, `A_OutbDeliveryItem`, con CSRF e `If-Match` (consegne 80000299 e 80000304) | **Accettata** (204) e mantenuta. Senza ETag aggiornato: 412. La posizione è la sottoposizione della partita (`900001`) |
| 6 | La FU nata dalla consegna riprende il peso | `api_freightunit`, filtro `TranspBaseDocument eq '<consegna>'` (tipo documento base `73`) | **Sì**, subito dopo la PATCH. Con la FUBR iniziale: 2 FU con il peso ripartito a metà (102.030 → 51.015 + 51.015). Con la FUBR delle consegne senza divisione: **una FU con il peso intero** (1.375 kg) |
| 7 | Freight Order creato dall'app con la FU della consegna | `api_freightorder`: `CreateFreightOrder` (numero vuoto → assegnato da SAP), PATCH di `CarrierUUID` e `TranspOrdPartnerReference`, `AssignFreightUnit` | **Riuscito:** FO 6600000305 (origine `AE`), vettore e riferimento impostati, riga prodotto con base 80000304/900001 e **1.375 kg**, riga veicolo (TRUC, locale) con il totale. `CalculateTransportationCharges` eseguita senza errori, costo 0: mancano accordo e tariffe del vettore di test |

**Facoltativo per la verifica 2** (non più bloccante dopo la decisione del 4 dicembre): controllare nella behavior definition di `I_SalesOrderTP` se `ItemGrossWeight`
è `field ( readonly )` (blocco fisso, strada chiusa) oppure con controllo per istanza. In quel caso va ripetuta la
prova su un ordine senza documenti successivi.

## Cosa resta comunque valido

- **Tare in anagrafica imballi:** `tara_kg` in ZIMBAL_1 (collo) e ZIMBAL_2 (bancale allestito), con i servizi
  RAP aggiornati.
- **Webapp conditionsSD:**
  - gestione delle tare;
  - nella manutenzione ZIMBAL_3: codice imballo composto, tara collo, tara bancale e lordo del bancale pieno;
  - "mancante" quando un dato manca, invece di uno zero;
  - applicazione a tutti i materiali del cliente con riepilogo e conferma esplicita.
- **Calcolo ABAP `ZCL_PESO_IMBALLO`** (con `ZIF_IMBALLI_DAO` / `ZCL_IMBALLI_DAO`), 7 test ABAP Unit superati:
  - colli = ⌈quantità / quantità per collo⌉;
  - bancali = ⌈colli / numerosità⌉;
  - lordo = netto + colli × tara collo + bancali × tara bancale;
  - nessun ripiego su MARM: senza imballo o con una tara mancante il risultato è un errore, non un numero.

## Strade valutate

| Strada | Cosa corregge | Esito |
|---|---|---|
| PATCH del peso sulle righe prodotto del Freight Order (`api_freightorder`) | Peso e costo in TM | **Chiusa** (verifica 4) |
| Righe locali nel Freight Order con la tara degli imballi | Peso totale del FO | Non perseguita: superata dalla strada scelta |
| Richiesta a SAP (Customer Influence): peso della posizione d'ordine modificabile, o estensione della costruzione delle FU | Tutto alla fonte | Facoltativa, non più bloccante |

## Strada scelta: peso sulla consegna, FO creato dall'app

L'app di preparazione carico crea la consegna a carico concluso, con quantità, partite e pesi effettivi dei
colli, e scrive il peso lordo sulle posizioni. La rilevanza al trasporto è sulla consegna; la FU nasce dalla
consegna e ne riprende il peso; l'app crea il Freight Order del camion e gli assegna le FU; TM calcola costi e
tragitto sui pesi giusti.

- [x] La FU da consegna prende il peso della consegna; FUBR delle consegne senza divisione (verifica 6)
- [x] Il peso si scrive sulla consegna con una PATCH della posizione via API (verifica 5)
- [x] FO creato dall'app, con vettore, riferimento del Viaggio e FU assegnate (verifica 7)
- [ ] Creazione della consegna via API con partite e quantità effettive (le consegne di prova sono state create a mano)
- [ ] Nessuna FU dall'ordine sui nuovi ordini (rilevanza al trasporto spostata sulla consegna)
- [ ] Quantità a 0 e unità vuota nelle righe delle FU: causa e peso per le tariffe a pallet
- [ ] Pallet (numero colli) in TM: imballaggio della consegna in HU con materiale d'imballo del bancale
- [ ] Targa e tipo di mezzo sulla riga veicolo del FO (riga locale, PATCH da provare)
- [ ] Costi: accordo e tariffe del vettore nel tenant di test

## Problema di dati emerso

Per il materiale **A62915** la posizione d'ordine da 2.000 KG riporta un peso **netto di 4.000.000 kg** e un
lordo di 4.080.000 kg; la FU della consegna 80000304 (200 kg) riporta un **volume di 352 m³**. In anagrafica il peso netto per KG è 2.000 invece di 1 (e il lordo 2.040). Va corretto, e va
verificato se lo stesso errore, cioè numeri inseriti all'italiana e letti come migliaia, riguarda altri materiali
caricati in migrazione, per il peso **e per il volume**: falsa qualsiasi calcolo di peso, compreso quello dall'imballo, e
le tariffe o i controlli di capienza a volume.

## Come ripetere la verifica a una nuova release

1. Controllare nelle note di rilascio novità sui pesi della posizione d'ordine (BAdI SD o behavior `I_SalesOrderTP`)
   e sulla costruzione delle FU in TM.
2. In ADT, mandante 080, impostare in `ZCL_TEST_EPL_WEIGHT` un ordine esistente nel mandante 100 e attivare.
3. Eseguire con F9 dal mandante 100. Se `ItemGrossWeight` risulta **MODIFICABILE**, la strada ABAP si riapre: scrittura
   di prova con rollback, poi il trigger dopo il salvataggio dell'ordine.
