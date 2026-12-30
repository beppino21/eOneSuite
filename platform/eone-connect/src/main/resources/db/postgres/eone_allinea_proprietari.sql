-- =====================================================================
-- Suite e-One - allineamento dei proprietari al proprietario dello schema (S21)
-- ---------------------------------------------------------------------
-- Come postgres (superutente). Senza \set: si esegue da psql, pgAdmin o DBeaver (con Auto-Commit attivo,
-- oppure Commit alla fine). Rieseguibile: tocca solo cio' che e' fuori regola. Transazione unica.
--
-- Cosa fa: in ogni schema della suite porta tabelle, viste, viste materializzate, sequenze autonome e funzioni al
-- proprietario dello SCHEMA (le sequenze delle colonne identity seguono la tabella da sole).
-- Cosa NON fa: non cambia il proprietario degli schemi. Uno schema di un superutente (es. postgres) va assegnato
-- a mano al ruolo giusto, PRIMA di questo script:
--
--     ALTER SCHEMA <schema> OWNER TO <modulo>_owner;      -- o eone_owner per gli schemi di piattaforma
--
-- Uno schema ancora di un superutente viene SALTATO, con un avviso: allineare i suoi oggetti a postgres
-- ripeterebbe proprio la situazione che ha bloccato lo scheduler il 29/12/2026.
--
-- Dopo: rieseguire gli script *_grants_app.sql degli schemi toccati e, per verifica,
-- eone_controllo_proprietari.sql (nessuna riga = tutto in regola).
-- =====================================================================

BEGIN;

DO $$
DECLARE
    s record;
    o record;
    n integer := 0;
BEGIN
    FOR s IN SELECT n.oid, n.nspname, pg_get_userbyid(n.nspowner) AS owner, r.rolsuper
               FROM pg_namespace n JOIN pg_roles r ON r.oid = n.nspowner
              WHERE n.nspname NOT LIKE 'pg\_%' AND n.nspname NOT IN ('information_schema', 'public')
              ORDER BY n.nspname
    LOOP
        IF s.rolsuper THEN
            RAISE WARNING 'Schema % di % (superutente): saltato. Prima: ALTER SCHEMA % OWNER TO <ruolo>_owner',
                s.nspname, s.owner, s.nspname;
            CONTINUE;
        END IF;

        FOR o IN SELECT c.relname, c.relkind, pg_get_userbyid(c.relowner) AS attuale
                   FROM pg_class c
                  WHERE c.relnamespace = s.oid AND c.relowner <> (SELECT nspowner FROM pg_namespace WHERE oid = s.oid)
                    AND (c.relkind IN ('r', 'p', 'v', 'm')
                         OR (c.relkind = 'S' AND NOT EXISTS (SELECT 1 FROM pg_depend d
                                                              WHERE d.objid = c.oid AND d.deptype IN ('a', 'i'))))
        LOOP
            EXECUTE format('ALTER %s %I.%I OWNER TO %I',
                CASE o.relkind WHEN 'v' THEN 'VIEW' WHEN 'm' THEN 'MATERIALIZED VIEW' WHEN 'S' THEN 'SEQUENCE'
                               ELSE 'TABLE' END,
                s.nspname, o.relname, s.owner);
            RAISE NOTICE '%.%: % -> %', s.nspname, o.relname, o.attuale, s.owner;
            n := n + 1;
        END LOOP;

        FOR o IN SELECT p.oid::regprocedure AS firma, pg_get_userbyid(p.proowner) AS attuale,
                        CASE p.prokind WHEN 'p' THEN 'PROCEDURE' WHEN 'a' THEN 'AGGREGATE' ELSE 'FUNCTION' END AS tipo
                   FROM pg_proc p
                  WHERE p.pronamespace = s.oid AND p.proowner <> (SELECT nspowner FROM pg_namespace WHERE oid = s.oid)
        LOOP
            EXECUTE format('ALTER %s %s OWNER TO %I', o.tipo, o.firma, s.owner);
            RAISE NOTICE '%: % -> %', o.firma, o.attuale, s.owner;
            n := n + 1;
        END LOOP;
    END LOOP;

    RAISE NOTICE 'Oggetti riallineati: %', n;
END $$;

COMMIT;
