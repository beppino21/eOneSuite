# carico-web – webapp standard del carico

Qui si disegnano, si provano e si mostrano le schermate standard del carico (`carico-ui`) sul **tenant di test**.
Non si installa dai clienti: ogni cliente ha la sua webapp che monta gli stessi jar (regole R27 e R28 della suite).

Contiene **le pagine standard e le loro classi** (`Outest`, `Menu`, cruscotto, Viaggi) e la configurazione
CaptainCasa: si aprono normalmente nel Toolset. L'avvio comune (configurazione, database, login) sta nel jar
`carico-ui`; qui ci sono solo il nome e l'assemblaggio neutro (`AvvioCaricoWeb`, `ModuloCaricoStandard`).
`Outest` è l'unica pagina avviabile (system.xml).

Le webapp dei clienti si costruiscono **sopra** questa (overlay Maven del war, regola R27): ereditano tutto e
contengono solo i file che sostituiscono. Ogni modifica qui arriva ai clienti alla loro build successiva, tranne
le pagine che hanno sostituito.

## Avvio sul PC di sviluppo

1. **Database** (una volta): con psql, come superutente, gli script di
   `carico/carico-core/src/main/resources/db/postgres`, in ordine `carico_roles.sql`, `carico_schema_v0.10.sql`,
   `carico_grants_app.sql` (istruzioni in testa a ogni file; le password come variabili psql, mai nel file).
   Poi l'anagrafica imballi comune, da `platform/eone-anagrafiche/src/main/resources/db/postgres`:
   `eone_anagrafiche_roles.sql` (superutente), `eone_anagrafiche_schema_v0.1.sql`, `eone_anagrafiche_grants_app.sql`
   (come `eone_owner`). La comunicazione SAP deve consentire `API_PRODUCT_SRV` (scenario SAP_COM_0009): il gruppo
   merci del materiale si legge da li'. Nel menu compare "Imballi" per mantenere colli, supporti e regole.
2. **Configurazione**: copiare `carico-web.properties.esempio` in `C:\eone\carico\carico-web.properties`
   (come `C:\eone\ewf\config.properties` di eWF) e adattarlo. Per cominciare basta l'ingresso senza login (`accesso.sviluppo=...`).
3. **Segreti**, in `<Tomcat>\bin\setenv.bat` (mai nel file properties):
   ```
   set CARICO_WEB_DB_PASSWORD=...
   set EONE_S4_S4DEV_URL=https://...-api.s4hana.cloud.sap
   set EONE_S4_S4DEV_USER=...
   set EONE_S4_S4DEV_PASSWD=...
   ```
   (`S4DEV` = valore di `sap.sistema`; con Keycloak anche `CARICO_WEB_OIDC_CLIENT_SECRET`.)
4. **Build**: Run As → Maven install sulla radice `eonesuite`, poi deploy come per `ewfserver`
   (stesso Tomcat, stessa porta: indirizzo `http://localhost:<porta>/carico-web/Outest.risc`).

Se l'avvio non riesce, Tomcat non pubblica la webapp e il motivo è nel log (`localhost.<data>.log`):
configurazione mancante, password del database, variabili S/4.

## Login con Keycloak

Nel file: `oidc.issuer`, `oidc.client`. In Keycloak, nel client: "Valid redirect URIs"
`http://localhost:<porta>/carico-web/oidc/callback`, "Valid post logout redirect URIs"
`http://localhost:<porta>/carico-web/*`. Il segreto del client nella variabile `CARICO_WEB_OIDC_CLIENT_SECRET`.
Con `oidc.issuer` impostato l'ingresso senza login è ignorato.

## Da verificare alla prima esecuzione

- che CaptainCasa trovi le pagine del jar (`/carico/Cruscotto.xml` dentro `carico-ui`);
- gli attributi della pagina del cruscotto, in particolare `selected` della spunta;
- che una pagina con lo stesso nome messa in questa webapp prenda il posto di quella del jar (R27).

## Stampe (12/12)

Pagina Viaggio: "Buono di preparazione" ed "Etichette" in testata, "Etichette" sulla riga di ogni BPM (ristampa del
solo BPM). Anteprima in popup (`AnteprimaPdf.xml`, `t:pdfrenderer` con dialogo di stampa).

Testi fissi e logo: `src/main/resources/carico/stampe/stampe.properties` (versione neutra). Il cliente mette nella
sua webapp lo stesso file (e il logo indicato dalla chiave `logo`): l'overlay lo sostituisce. Nessuna impostazione
nel `.properties` dell'applicazione, nessuno script DB.
