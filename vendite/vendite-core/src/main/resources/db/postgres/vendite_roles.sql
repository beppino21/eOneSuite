-- =====================================================================
-- Modulo Vendite - ruoli e schema vuoto (R08, S08)
-- ---------------------------------------------------------------------
-- Da eseguire UNA VOLTA per database, come superutente (postgres), con psql.
-- Le password non stanno nel file (R16): si passano come variabili psql lette dalle variabili d'ambiente:
--
--   psql -d eone -U postgres -v owner_pwd="%VENDITE_OWNER_PASSWD%" -v app_pwd="%VENDITE_APP_PASSWD%" -f vendite_roles.sql
--
-- Rieseguibile: crea solo cio' che manca. Una password gia' impostata NON viene cambiata.
--
--   vendite_owner  proprietario dello schema e delle sue tabelle (S21): esegue script e migrazioni
--   vendite_app    utente applicativo: solo i permessi di vendite_grants_app.sql
--
-- Dopo aver creato vendite_app rieseguire anche i permessi degli schemi di piattaforma, che lo prevedono gia':
-- eone_connect_grants_app.sql (scheduler) ed eone_anagrafiche_grants_app.sql (imballi).
-- =====================================================================

\set ON_ERROR_STOP on

SELECT format('CREATE ROLE vendite_owner LOGIN PASSWORD %L', :'owner_pwd')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'vendite_owner') \gexec

SELECT format('CREATE ROLE vendite_app LOGIN PASSWORD %L', :'app_pwd')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'vendite_app') \gexec

CREATE SCHEMA IF NOT EXISTS vendite_core AUTHORIZATION vendite_owner;
ALTER SCHEMA vendite_core OWNER TO vendite_owner;
REVOKE ALL ON SCHEMA vendite_core FROM PUBLIC;

-- L'applicazione trova le tabelle anche senza prefisso (il codice usa comunque vendite_core.*)
ALTER ROLE vendite_app SET search_path = vendite_core;
