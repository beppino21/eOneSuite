-- =====================================================================
-- Modulo carico - ruoli e schema vuoto (regola R08)
-- ---------------------------------------------------------------------
-- Da eseguire UNA VOLTA per database, come superutente (postgres), con psql.
-- Le password non stanno nel file (R16): si passano come variabili psql
-- lette dalle variabili d'ambiente, ad esempio:
--
--   psql -d eone -v owner_pwd="$CARICO_OWNER_PASSWD" -v app_pwd="$CARICO_APP_PASSWD" -f carico_roles.sql
--
-- Rieseguibile: crea solo cio' che manca. Una password gia' impostata NON viene cambiata
-- (per cambiarla: ALTER ROLE ... PASSWORD, oppure \password in psql).
--
--   carico_owner  proprietario dello schema: esegue script e migrazioni; l'applicazione non lo usa
--   carico_app    utente applicativo: solo i permessi concessi da carico_grants_app.sql
-- =====================================================================

\set ON_ERROR_STOP on

SELECT format('CREATE ROLE carico_owner LOGIN PASSWORD %L', :'owner_pwd')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carico_owner') \gexec

SELECT format('CREATE ROLE carico_app LOGIN PASSWORD %L', :'app_pwd')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'carico_app') \gexec

CREATE SCHEMA IF NOT EXISTS carico_core AUTHORIZATION carico_owner;
ALTER SCHEMA carico_core OWNER TO carico_owner;
REVOKE ALL ON SCHEMA carico_core FROM PUBLIC;

-- L'applicazione trova le tabelle anche senza prefisso (il codice usa comunque carico_core.*)
ALTER ROLE carico_app SET search_path = carico_core;
