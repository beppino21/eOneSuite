-- =====================================================================
-- Anagrafiche comuni della suite - ruolo di piattaforma e schema vuoto (S08, S20)
-- ---------------------------------------------------------------------
-- Da eseguire UNA VOLTA per database, come superutente (postgres), con psql.
-- La password non sta nel file (R16): si passa come variabile psql letta da una variabile d'ambiente:
--
--   psql -d eone -U postgres -v owner_pwd="%EONE_OWNER_PASSWD%" -f eone_anagrafiche_roles.sql
--
-- Rieseguibile: crea solo cio' che manca. Una password gia' impostata NON viene cambiata.
--
--   eone_owner  proprietario degli schemi comuni della suite: esegue script e migrazioni, l'applicazione non lo usa.
--               Non c'e' un utente applicativo proprio: i permessi vanno ai ruoli applicativi dei moduli
--               (carico_app, domani vendite_app) con eone_anagrafiche_grants_app.sql.
-- =====================================================================

\set ON_ERROR_STOP on

SELECT format('CREATE ROLE eone_owner LOGIN PASSWORD %L', :'owner_pwd')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'eone_owner') \gexec

CREATE SCHEMA IF NOT EXISTS eone_anagrafiche AUTHORIZATION eone_owner;
ALTER SCHEMA eone_anagrafiche OWNER TO eone_owner;
REVOKE ALL ON SCHEMA eone_anagrafiche FROM PUBLIC;
