# Suite e-One – Database e topologia di installazione

**Stato:** valutazione 0.1 – 29 dicembre 2026. Non è ancora una decisione: le parti che verranno decise passano nel Registro decisioni.

**A chi serve:** a chi deve decidere come si installa la suite quando i moduli diventano molti (eWF, carico, vendite, conto lavoro, campioni, piccoli raccoglitori di transazioni, forse un pianificatore della produzione o un trasporto semplificato).

**Documenti collegati:** Registro decisioni (S02, S07, S08, S17, S21); Struttura distribuibile (cap. 5); Regole della suite (R09, R13, R16).

---

## 1. Un database con tanti schemi, o tanti database?

**Valutazione: resta giusto un database `eone` per installazione, con uno schema per modulo (S07).**

L'argomento decisivo è la **transazione**. Scheduler, coda eventi (S02) e richieste di invio all'ERP (S17) funzionano perché un modulo scrive il proprio dato e l'evento, o la richiesta, nella **stessa transazione**. PostgreSQL non ha transazioni tra database diversi: con più database servirebbe una coda per database e un meccanismo che le collega, con molta complessità in più.

| Database unico, più schemi | Più database |
| --- | --- |
| Transazione unica tra dato del modulo ed evento | Nessuna transazione tra database |
| Un backup coerente a un istante, una sola configurazione | Backup e ripristino indipendenti per modulo |
| Report trasversali senza strumenti esterni | Isolamento dei carichi e dei guasti |
| **Permessi da tenere con disciplina** (S21: tabelle con lo stesso proprietario dello schema) | Permessi più semplici: ogni database è di un modulo |
| Un problema del database ferma tutti i moduli | Un modulo pesante si sposta su un altro server |
| Ripristino di un solo modulo più laborioso (`pg_dump -n` per schema) | |

Il blocco dello scheduler del 29/12 è il costo tipico della prima colonna: con database separati non sarebbe successo, perché ogni modulo avrebbe avuto il suo `eone_connect`. La regola S21 è il prezzo dello schema condiviso.

**Eccezione da valutare quando nasce il modulo:** un modulo con calcoli lunghi e molti dati (es. pianificatore della produzione) può meritare un database o un'istanza PostgreSQL a parte. È possibile senza toccare gli altri, perché un modulo parla con gli altri solo tramite coda e servizi (R09).

---

## 2. Quanti WAR su un Tomcat?

Tomcat **non ha un limite** al numero di WAR. I limiti reali:

1. **Memoria.** Ogni WAR carica le proprie copie delle librerie (CaptainCasa, driver, piattaforma): la memoria della JVM cresce con il numero di WAR. Da misurare su eWF e carico prima di fare previsioni.
2. **Connessioni al database.** ewfserver ha un pool di 15 connessioni; PostgreSQL ne accetta 100 di serie. Con 6–7 WAR dimensionati così si arriva al limite. Servono pool più piccoli per modulo (5 bastano ai più) e un `max_connections` dimensionato.
3. **Destino condiviso.** Una JVM: se un modulo esaurisce la memoria o si blocca, cadono tutti; Java e Tomcat si aggiornano per tutti insieme; i ridispieghi ripetuti senza riavvio consumano memoria. JCo carica la libreria nativa una sola volta per JVM: `sapjco3.jar` sta in `tomcat\lib`, non nei WAR.
4. **Segreti condivisi.** Le variabili di `setenv.bat` sono visibili a tutti i WAR: ogni modulo vede le password degli altri. Accettabile in sviluppo, meno presso un cliente (minimo privilegio).

**Vantaggi del Tomcat unico:** un processo da installare, controllare e aggiornare; una porta, un certificato, una configurazione. Per un cliente piccolo con 3–4 moduli è la scelta più economica.

---

## 3. Proposta: la topologia è una scelta di installazione

Il codice non deve sapere dove gira un modulo.

1. **Ogni modulo è un WAR autosufficiente**, come oggi: configurazione propria, pool proprio, nessuna dipendenza da altri WAR.
2. **Un reverse proxy davanti, da subito** (nginx, Apache o IIS): un solo indirizzo, percorsi `/ewfserver`, `/carico`, `/vendite`. Spostare un modulo su un altro Tomcat o server diventa invisibile a utenti, link nelle mail e Keycloak.
3. **Tre profili di installazione:**

| Profilo | Forma | Per chi |
| --- | --- | --- |
| Piccolo | Un Tomcat con tutti i WAR | Clienti con pochi moduli e pochi utenti |
| Medio | Un Tomcat per i moduli leggeri, uno a parte per quelli pesanti o critici (pianificatore; carico, se il magazzino ne dipende in tempo reale) | Più moduli, esigenze di continuità |
| Grande / cloud | Un container per WAR (Struttura distribuibile, cap. 5) | BTP, Kubernetes, molti utenti |

4. **Segreti per modulo:** ogni modulo legge solo le proprie variabili (prefisso del modulo); nei profili medio e grande ogni Tomcat ha solo quelle dei suoi moduli.
5. **Piccoli raccoglitori di transazioni:** non un WAR ciascuno. Se sono una pagina e poche tabelle, un WAR "contenitore" che li ospita come pagine, ognuno con il suo schema, costa molto meno. Da decidere al secondo caso concreto.

---

## 4. eWF dentro la suite

Il costo della scelta si è visto il 29/12 (piattaforma e permessi comuni). I benefici sono strutturali: accesso unico, scheduler, connettori e soprattutto **eWF come servizio di approvazione** per gli altri moduli (R13: fido, sconti, resi, trasporti).

**Valutazione: la scelta è giusta, a una condizione da verificare davvero:** eWF deve restare **installabile da solo** (piattaforma + eWF, pacchetti `eone-platform` ed `eone-ewf`). Rischio da sorvegliare: rilasci legati tra loro attraverso la piattaforma; rimedio: versioni della piattaforma numerate, rilasciate con il loro tag, e ogni rilascio di modulo che dichiara con quale versione è stato provato.

---

## 5. Da decidere

| # | Punto | Proposta |
| --- | --- | --- |
| T1 | Dimensione dei pool per modulo e `max_connections` | 5 connessioni di default per modulo, 15 per eWF; `max_connections` dimensionato sui WAR installati |
| T2 | Reverse proxy | Da subito, anche nelle installazioni piccole |
| T3 | Profili di installazione | I tre del cap. 3, scritti nella Struttura distribuibile |
| T4 | Segreti per modulo | Prefisso per modulo, un Tomcat con solo le sue variabili nei profili medio e grande |
| T5 | WAR contenitore per i piccoli raccoglitori | Al secondo caso concreto |
| T6 | Database separato per moduli pesanti | Alla nascita del modulo (primo candidato: pianificatore) |
| T7 | eWF installabile da solo | Prova reale: installazione pulita con solo piattaforma + eWF |
