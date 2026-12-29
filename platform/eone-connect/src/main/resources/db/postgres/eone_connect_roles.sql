-- =====================================================================
-- eone_connect (piattaforma) - proprietario dello schema e delle tabelle (S08)
-- ---------------------------------------------------------------------
-- Da eseguire UNA VOLTA per database, come superutente (postgres), con psql:
--
--   psql -d eone -U postgres -f eone_connect_roles.sql
--
-- Se eone_owner non esiste ancora (database nuovo, prima delle anagrafiche), passare anche la password,
-- letta da una variabile d'ambiente (R16: mai nel file):
--
--   psql -d eone -U postgres -v owner_pwd="%EONE_OWNER_PASSWD%" -f eone_connect_roles.sql
--
-- Rieseguibile. Cosa fa:
--   - eone_owner diventa proprietario dello schema eone_connect e di TUTTE le sue tabelle
--     (le colonne identity seguono la tabella). Fino al 29/12/2026 lo schema era di postgres e le tabelle
--     di ewf_owner: un REVOKE sullo schema aveva tolto a ewf_owner l'accesso e i controlli delle chiavi
--     esterne (eseguiti con i permessi del proprietario) fallivano con "permesso negato per lo schema".
--   - lo schema non e' piu' accessibile a PUBLIC: l'accesso lo danno eone_connect_grants_app.sql
--     (ruoli applicativi) e la proprieta' (eone_owner).
-- Da qui in poi le migrazioni di eone_connect (ConnectSchemaTool) si eseguono come eone_owner.
-- =====================================================================

\set ON_ERROR_STOP on

\if :{?owner_pwd}
SELECT format('CREATE ROLE eone_owner LOGIN PASSWORD %L', :'owner_pwd')
 WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'eone_owner') \gexec
\endif

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'eone_owner') THEN
        RAISE EXCEPTION 'Il ruolo eone_owner non esiste: rieseguire passando -v owner_pwd="%%EONE_OWNER_PASSWD%%"';
    END IF;
END $$;

BEGIN;

CREATE SCHEMA IF NOT EXISTS eone_connect AUTHORIZATION eone_owner;
ALTER SCHEMA eone_connect OWNER TO eone_owner;

DO $$
DECLARE
    t record;
BEGIN
    FOR t IN SELECT c.relname, pg_get_userbyid(c.relowner) AS owner
               FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
              WHERE n.nspname = 'eone_connect' AND c.relkind IN ('r', 'p')
    LOOP
        IF t.owner <> 'eone_owner' THEN
            EXECUTE format('ALTER TABLE eone_connect.%I OWNER TO eone_owner', t.relname);
            RAISE NOTICE 'eone_connect.%: proprietario % -> eone_owner', t.relname, t.owner;
        END IF;
    END LOOP;
END $$;

REVOKE ALL ON SCHEMA eone_connect FROM PUBLIC;

COMMIT;

-- Controllo: ogni riga deve avere eone_owner e usage_ok = true
SELECT c.relname AS tabella, pg_get_userbyid(c.relowner) AS proprietario,
       has_schema_privilege(c.relowner, 'eone_connect', 'USAGE') AS usage_ok
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
 WHERE n.nspname = 'eone_connect' AND c.relkind = 'r'
 ORDER BY 1;
