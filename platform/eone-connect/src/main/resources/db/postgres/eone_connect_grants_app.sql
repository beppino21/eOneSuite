-- =====================================================================
-- eone_connect (piattaforma) - permessi dei ruoli applicativi (S08)
-- ---------------------------------------------------------------------
-- Come eone_owner, dopo eone_connect_roles.sql e dopo ogni migrazione di eone_connect.
-- Rieseguibile, transazione unica, REVOKE iniziale. Senza \set: si esegue anche da pgAdmin
-- (Query Tool con Auto commit attivo); con psql aggiungere -v ON_ERROR_STOP=1.
--
-- eone_connect e' di tutti i moduli: job e storico (scheduler), punti di ripresa (sync_state), coda delle mail.
-- Ogni ruolo applicativo dei moduli installati riceve uso dello schema, lettura e scrittura delle tabelle
-- e i numeratori. Un ruolo che non esiste ancora si salta: rieseguire lo script quando lo si crea.
-- =====================================================================

BEGIN;

DO $$
DECLARE
    r text;
BEGIN
    FOREACH r IN ARRAY ARRAY['ewf_app', 'carico_app', 'vendite_app'] LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('REVOKE ALL ON ALL TABLES IN SCHEMA eone_connect FROM %I', r);
            EXECUTE format('REVOKE ALL ON ALL SEQUENCES IN SCHEMA eone_connect FROM %I', r);
            EXECUTE format('GRANT USAGE ON SCHEMA eone_connect TO %I', r);
            EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA eone_connect TO %I', r);
            EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA eone_connect TO %I', r);
            RAISE NOTICE 'Permessi su eone_connect a %', r;
        ELSE
            RAISE NOTICE 'Ruolo % assente: saltato', r;
        END IF;
    END LOOP;
END $$;

COMMIT;
