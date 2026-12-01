# eWF – Identity provider e accesso unico (SSO)

**Stato:** bozza 0.1 – 30 novembre 2026, dopo la prima prova riuscita (Keycloak sul PC di sviluppo, utenti glini ed emortari).

**A chi serve:** a chi deve capire come eWF (e domani gli altri moduli della suite) riconosce gli utenti tramite un identity provider; a chi installa eWF da un cliente, con Keycloak o con l'identity provider che il cliente ha già.

**Documenti collegati:** Suite e-One – Regole della suite (R01–R05); eWF – Lezione: Job e schedulazione.

# 1. L'identity provider, da conservare

## 1.1 Due domande diverse

- **Autenticazione** – chi sei? Utente, password, secondo fattore.
- **Autorizzazione** – cosa puoi fare? Ruoli, permessi, ambiti.

Con l'SSO la prima domanda si delega a un sistema esterno, l'**identity provider** (IdP); la seconda resta in ogni modulo (regola R03 della suite). eWF continua a decidere chi approva cosa; smette di gestire password.

## 1.2 Cos'è un identity provider

È il "portiere" unico: conosce gli utenti, mostra la pagina di login, chiede il secondo fattore (MFA), applica le regole sulle password. Le applicazioni non vedono mai una password: ricevono una dichiarazione firmata ("questo è Mario Rossi, l'ho verificato io").

| Identity provider | Dove si incontra |
| --- | --- |
| **Keycloak** | Open source (Red Hat). Quello usato nella prova e il riferimento quando il cliente non ha un IdP. |
| **SAP Cloud Identity Services (IAS)** | Login di Fiori su S/4HANA Cloud Public e BTP. |
| **Microsoft Entra ID** | Clienti con Microsoft 365 (ex Azure AD). |
| **Altri** | Google Workspace, Okta, ADFS (dalla versione 2016), … |

## 1.3 Le parole di Keycloak

| Termine | Significato |
| --- | --- |
| Realm | Un "mandante": utenti e applicazioni isolati dagli altri realm. `master` serve solo ad amministrare Keycloak; noi usiamo `eone`. |
| Utente / gruppo | Vivono nel realm. |
| Client | Un'applicazione registrata presso l'IdP: eWF è il client `ewf`, il WMS sarà `wms`. Ha un identificativo, un segreto e gli indirizzi a cui l'IdP può rimandare il browser. |
| Issuer | L'identificativo dell'IdP, scritto in ogni token: per noi `http://localhost:8080/realms/eone`. |

## 1.4 Il protocollo: OpenID Connect

Gli standard sono due: **SAML 2.0** (XML, più vecchio, molto usato nel mondo SAP) e **OpenID Connect** (OIDC, JSON, costruito su OAuth 2.0). eWF usa OIDC: lo parlano Keycloak, Entra ID, IAS e quasi tutti gli altri. Quando un IdP parla solo SAML, si mette Keycloak in mezzo (capitolo 5).

## 1.5 I token

- **ID token** – chi è l'utente: `sub` (identificativo stabile, non cambia mai), nome, e-mail, nome utente.
- **Access token** – per chiamare API per conto dell'utente (eWF oggi non lo usa).
- **Refresh token** – per rinnovare gli altri senza rifare il login.

I token sono **JWT firmati** dall'IdP: eWF verifica la firma con la chiave pubblica dell'IdP (pubblicata all'indirizzo `jwks_uri`) e non deve interrogarlo a ogni richiesta.

## 1.6 Il flusso di login (authorization code)

1. L'utente apre eWF.
1. eWF manda il browser all'IdP (con state, nonce e la "sfida" PKCE).
1. L'IdP chiede utente, password ed eventuale MFA.
1. L'IdP rimanda il browser a eWF con un **codice monouso**.
1. Il browser consegna il codice a eWF.
1. eWF scambia il codice con i token **direttamente con l'IdP**, server con server, usando il segreto del client: il browser non vede mai il segreto.
1. eWF verifica la firma del token e fa entrare l'utente.

**Single sign-on:** al passo 3 l'IdP lascia nel browser un proprio cookie di sessione. Quando l'utente apre un secondo modulo, l'IdP lo riconosce e lo rimanda indietro subito, senza chiedere nulla.

## 1.7 Le protezioni del flusso

| Protezione | Contro cosa |
| --- | --- |
| state | Un altro sito che prova a far completare al browser un login non avviato da eWF. |
| nonce | Il riuso di un ID token vecchio. |
| PKCE (S256) | Il furto del codice monouso durante il ritorno: senza il "verificatore" tenuto da eWF il codice non vale. |
| Segreto del client | Un'altra applicazione che si spaccia per eWF. Sta solo in una variabile d'ambiente. |
| Firma RS256 + issuer + audience + scadenza | Token falsi, di un altro IdP, destinati a un'altra applicazione, scaduti. |
| Nuovo id di sessione dopo il login | Il "fissaggio" di una sessione preparata da un attaccante. |

# 2. Come abbiamo attivato Keycloak (prova del 30/11/2026)

## 2.1 Installazione sul PC di sviluppo

1. Scaricato `keycloak-26.7.5.zip` ed estratto in `C:\keycloak-26.7.5`. La versione 26.7 richiede **OpenJDK 25**: si usa quello del server CaptainCasa.
1. Avvio in modalità sviluppo, da Prompt dei comandi: `set JAVA_HOME=C:\CC_20261019_eWF\server\jdk`, poi `cd C:\keycloak-26.7.5` e `bin\kc.bat start-dev`. Porta 8080 (Tomcat di eWF: 50000). La finestra va lasciata aperta.
1. Primo accesso a http://localhost:8080: creazione dell'amministratore (Keycloak non ne ha uno predefinito).

> La modalità sviluppo tiene i dati in un database interno (cartella `data`) e non usa HTTPS: va bene per la prova, non per un cliente (capitolo 6).

## 2.2 Configurazione

| Oggetto | Impostazioni |
| --- | --- |
| Realm | `eone` |
| Utenti | `glini`, `emortari`: **stesso nome utente del login eWF**, e-mail verificata, password non temporanea |
| Client | `ewf`, OpenID Connect; Client authentication **On**; Authorization Off; solo **Standard flow**; PKCE **S256** |
| Indirizzi del client | Root URL `http://localhost:50000/ewfserver`; Valid redirect URIs `http://localhost:50000/ewfserver/oidc/callback`; Valid post logout redirect URIs `http://localhost:50000/ewfserver/*`; Web origins `http://localhost:50000` |
| Segreto | Scheda Credentials del client → in `setenv.bat` come `EWF_OIDC_CLIENT_SECRET` |

## 2.3 Verifiche senza eWF

- http://localhost:8080/realms/eone/.well-known/openid-configuration – il "biglietto da visita" del realm (issuer, indirizzi, chiavi).
- http://localhost:8080/realms/eone/account – login di prova di un utente.

# 3. Come eWF usa l'identity provider

## 3.1 I pezzi

| Dove | Cosa fa |
| --- | --- |
| eone-connect `oidc/OidcClient` | Client OIDC della piattaforma, riusabile da tutti i moduli, senza librerie esterne: discovery, PKCE/state/nonce, scambio del codice (HTTP/1.1), verifica dell'ID token, indirizzo di logout. |
| ewfserver `web/OidcServlet` (`/oidc/*`) | `/oidc/login` manda all'IdP; `/oidc/callback` riceve il codice, verifica, mette l'identità in sessione; `/oidc/logout` chiude la sessione eWF e quella dell'IdP. Freno ai cicli: dopo 3 rinvii in 30 secondi si ferma con un messaggio. |
| ewfserver `app/Sso` | Legge la configurazione; SSO attivo solo se c'è l'issuer. |
| ewfserver `view/OutestUI` | All'apertura: identità in sessione → entra; altrimenti rinvio all'IdP. Conserva task, mobile, ccstyle e ccnowelcome nel giro. |
| ewf-service `AuthService.loginWithIdentity` | Aggancia l'identità all'utente eWF (3.3). |
| Database 0.18 | `ewf_app` può scrivere `idp_issuer` e `idp_subject` di `ewf_org.app_user` (colonne già presenti dal disegno iniziale). |

## 3.2 Configurazione

| Variabile | Dove | Valore |
| --- | --- | --- |
| `EWF_OIDC_ISSUER` | file o ambiente | Issuer dell'IdP. **Se manca, SSO spento**: resta il login con password. |
| `EWF_OIDC_CLIENT_ID` | file o ambiente | Default `ewf`. |
| `EWF_OIDC_CLIENT_SECRET` | **solo ambiente** | Segreto del client. |
| `EWF_OIDC_LOCAL_LOGIN` | file o ambiente | Default true: `Outest.risc?local=1` apre il login con password (porta di servizio). In produzione valutare false. |
| `EWF_APP_BASE_URL` | file o ambiente | Indirizzo pubblico di eWF: base degli indirizzi di ritorno e dei link nelle mail. Deve coincidere con i redirect URI del client. |

> Il file di configurazione vince sulle variabili d'ambiente (tranne i segreti, solo ambiente): un valore nel file non si corregge da `setenv.bat`.

## 3.3 Aggancio degli utenti

1. Utente già agganciato a (issuer, `sub`): entra. Da lì conta solo questo: se il nome utente cambia nell'IdP, resta la stessa persona.
1. Primo accesso: si cerca l'utente eWF con **lo stesso login** del nome utente dell'IdP, non ancora agganciato; lo si aggancia.
1. Nessuno dei due: "Utente non abilitato a eWF". **Gli utenti non si creano al login**: li crea l'amministratore (regola R06).

Utente disattivato in eWF: non entra, anche se l'IdP lo riconosce. Un account dell'IdP non può prendersi un utente già agganciato a un altro account.

## 3.4 Logout

Esci da eWF → `/oidc/logout` → chiusura della sessione eWF e di quella dell'IdP → ritorno a eWF, che manda di nuovo al login. Gli altri moduli aperti restano attivi finché non scade la loro sessione: il logout unico tra moduli va progettato con la shell della suite.

# 4. Problemi incontrati nella prova (e soluzioni)

| Sintomo | Causa | Soluzione |
| --- | --- | --- |
| Si apre sempre il login di CaptainCasa | `EWF_OIDC_ISSUER` / segreto non impostati | Variabili in `setenv.bat`, riavvio di Tomcat. Riga di conferma `[Sso] Login tramite identity provider …` alla prima apertura. |
| 404 su `/ewfserver/ewfserver/oidc/login` | CaptainCasa aggiunge il contesto ai percorsi che iniziano con "/" | eWF passa l'indirizzo completo (corretto nel codice). |
| Rinvio a `server.dominio.it` | `EWF_APP_BASE_URL` con il valore d'esempio nel file di configurazione | Valore reale nel file (il file vince sull'ambiente). |
| Errore all'avvio "no password was provided" | `setenv.bat` spostato per errore | Rimesso in `tomcat\bin`. |
| "request timed out" nello scambio del codice | Il client HTTP di Java tenta HTTP/2 (h2c) e la POST resta appesa | Client in HTTP/1.1 (corretto). Diagnosi: `curl` rispondeva in 0,2 s. |
| La correzione non ha effetto | Jar vecchio in `WEB-INF\lib` (deploy non rifatto) | Sequenza di build (6.3); controllo con `jar tvf … \| findstr Classe`. |
| Rinvii continui tra eWF e Keycloak | Identità consumata al primo uso, mentre CaptainCasa crea la pagina più volte | Identità valida per tutta la sessione (corretto) + freno ai cicli. |
| Pagina vuota dopo il login | Migrazione 0.18 non eseguita: permesso mancante sul DB | Migrazione; ora un errore tecnico mostra il logon con un messaggio. |

# 5. Se il cliente ha già un identity provider

eWF non dipende da Keycloak: parla OIDC con qualsiasi IdP che lo supporti. Le strade sono tre.

| Strada | Come | Quando |
| --- | --- | --- |
| **A. IdP del cliente, diretto** | eWF registrato come applicazione nell'IdP del cliente (Entra ID, IAS, …). Keycloak non c'è. | Il cliente ha un IdP OIDC e vuole governare lui accessi e MFA. È la più semplice da far accettare. |
| **B. Keycloak come intermediario** | Keycloak delega il login all'IdP del cliente (identity brokering) e i moduli parlano solo con Keycloak. | Più moduli della suite, IdP solo SAML, o esigenza di informazioni (claim) uniformi tra clienti diversi. |
| **C. Keycloak da solo** | Come nella prova, con installazione di produzione. | Il cliente non ha un IdP. |

## 5.1 Escludere Keycloak (strada A): cosa cambia

- **Nel codice: nulla.** Cambiano solo tre valori: `EWF_OIDC_ISSUER` (issuer dell'IdP del cliente), `EWF_OIDC_CLIENT_ID`, `EWF_OIDC_CLIENT_SECRET`.
- **Nell'IdP del cliente** (lo fa il loro amministratore): registrare l'applicazione "eWF" come client confidenziale, flusso authorization code, indirizzo di ritorno `<EWF_APP_BASE_URL>/oidc/callback`, indirizzo dopo il logout `<EWF_APP_BASE_URL>/Outest.risc`, scope `openid profile email`.
- **In eWF:** gli utenti esistono già (creati dall'amministratore) e si agganciano al primo accesso.

## 5.2 Requisiti da verificare sull'IdP del cliente

| Requisito | Perché |
| --- | --- |
| OpenID Connect con discovery (`/.well-known/openid-configuration`) | eWF legge da lì indirizzi e chiavi. |
| Authorization code flow, client con segreto | Il flusso usato da eWF. |
| Firma RS256 | L'unico algoritmo accettato da eWF. |
| PKCE S256 | eWF lo usa sempre; gli IdP moderni lo accettano. |
| `end_session_endpoint` | Senza, il logout chiude solo la sessione eWF. |
| HTTPS | Sempre, fuori dal PC di sviluppo. |

## 5.3 Il punto delicato: il nome utente

Il primo aggancio confronta il **nome utente dell'IdP** (`preferred_username`) con il login eWF. Con Keycloak li abbiamo fatti coincidere. Negli IdP aziendali spesso non coincidono: in Entra ID il nome utente è di solito l'indirizzo (es. `g.lini@cliente.it`), mentre il login eWF è `glini`.

**Da fare prima del primo cliente con IdP proprio:** rendere configurabile il criterio di aggancio (nome utente, e-mail, o un attributo dedicato) e, in alternativa, permettere all'amministratore di indicare per ogni utente eWF l'identificativo dell'IdP. Dopo il primo aggancio il problema non si pone più: conta il `sub`.

## 5.4 Note per IdP specifici

- **Microsoft Entra ID:** issuer del tipo `https://login.microsoftonline.com/<tenant>/v2.0`; applicazione registrata in "App registrations" con un client secret (scade: va rinnovato).
- **SAP IAS:** supporta OIDC; utile quando il cliente usa già IAS per Fiori: stesso login per S/4 e per la suite.
- **IdP solo SAML** (es. ADFS vecchi): strada B, Keycloak come intermediario.

> Questi dettagli vanno verificati sul campo con l'amministratore del cliente: gli IdP cambiano nomi di menu e opzioni tra una versione e l'altra.

# 6. Keycloak in produzione

- Avvio con `kc.bat start` (o servizio/container), non `start-dev`.
- Database **PostgreSQL** (può essere lo stesso server della suite, database separato) invece di quello interno.
- **HTTPS** e nome host pubblico configurati; amministrazione raggiungibile solo dalla rete interna.
- Amministratore personale, non condiviso; backup ed esportazione del realm; aggiornamenti di sicurezza pianificati.
- Pagina di login con lo stile e-One (tema Keycloak).

## 6.1 Sessioni

Allineare la durata della sessione eWF (oggi 60 minuti) con quella di Keycloak: se la sessione dell'IdP dura di più, alla scadenza di eWF l'utente rientra senza password; se dura di meno, l'utente resta in eWF fino alla scadenza della sessione eWF.

## 6.2 Login locale

`Outest.risc?local=1` resta utile come porta di servizio (IdP spento, amministrazione d'emergenza). In produzione: o la si spegne (`EWF_OIDC_LOCAL_LOGIN=false`), o la si riserva a utenti amministratori con password robusta.

## 6.3 Sequenza di build e deploy

1. `mvn clean install` delle librerie modificate (eone-connect, ewf-service, ewf-s4cloud, …).
1. ewfserver: Maven → Update Project, poi `mvn clean package`.
1. Deploy dal toolset CaptainCasa; controllo delle date dei jar in `WEB-INF\lib`.
1. Migrazioni del database come `ewf_owner`, prima del riavvio.

# 7. Prossimi passi

- **MFA** in Keycloak, senza toccare eWF.
- Verifica di SSO tra schede, logout, secondo utente.
- Criterio di aggancio configurabile (5.3).
- Ruoli dai gruppi dell'IdP, dove il cliente lo chiede (regola R03).
- Estrazione di `eone_org`: gli utenti della suite in un posto solo.