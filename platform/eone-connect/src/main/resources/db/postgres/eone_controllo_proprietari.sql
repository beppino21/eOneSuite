-- =====================================================================
-- Suite e-One - controllo dei proprietari (S21)
-- ---------------------------------------------------------------------
-- Regola S21: ogni oggetto di uno schema (tabelle, viste, sequenze autonome, funzioni) ha lo STESSO proprietario
-- dello schema; gli schemi sono di un ruolo <modulo>_owner o di eone_owner, mai di un superutente.
-- Quando la regola non vale, i controlli delle chiavi esterne (eseguiti con i permessi del proprietario della
-- tabella referenziata) possono fallire anche se l'utente applicativo ha tutti i permessi: e' il blocco dello
-- scheduler del 29/12/2026.
--
-- Solo lettura: non cambia nulla. Si esegue da qualunque strumento (psql, pgAdmin, DBeaver), meglio come postgres.
-- Da eseguire dopo ogni installazione o migrazione, e per primo quando qualcosa si blocca per i permessi.
-- Per correggere: eone_allinea_proprietari.sql.
--
-- Esito: nessuna riga = tutto in regola.
-- =====================================================================

WITH schemi AS (
    SELECT n.oid, n.nspname, n.nspowner, r.rolsuper AS owner_super
      FROM pg_namespace n
      JOIN pg_roles r ON r.oid = n.nspowner
     WHERE n.nspname NOT LIKE 'pg\_%' AND n.nspname NOT IN ('information_schema', 'public')
),
oggetti AS (
    -- tabelle, tabelle partizionate, viste, viste materializzate, sequenze non legate a una colonna
    SELECT s.nspname, c.relname AS oggetto,
           CASE c.relkind WHEN 'r' THEN 'tabella' WHEN 'p' THEN 'tabella' WHEN 'v' THEN 'vista'
                          WHEN 'm' THEN 'vista materializzata' WHEN 'S' THEN 'sequenza' END AS tipo,
           c.relowner AS owner, s.nspowner
      FROM pg_class c JOIN schemi s ON s.oid = c.relnamespace
     WHERE c.relkind IN ('r', 'p', 'v', 'm')
        OR (c.relkind = 'S' AND NOT EXISTS (SELECT 1 FROM pg_depend d
                                             WHERE d.objid = c.oid AND d.deptype IN ('a', 'i')))
    UNION ALL
    SELECT s.nspname, p.oid::regprocedure::text, 'funzione', p.proowner, s.nspowner
      FROM pg_proc p JOIN schemi s ON s.oid = p.pronamespace
)
SELECT 'schema di un superutente' AS problema, nspname AS schema, '' AS oggetto, '' AS tipo,
       pg_get_userbyid(nspowner) AS proprietario_attuale,
       'un ruolo <modulo>_owner o eone_owner (a mano: ALTER SCHEMA ... OWNER TO ...)' AS proprietario_atteso
  FROM schemi WHERE owner_super
UNION ALL
SELECT 'proprietario diverso dallo schema', nspname, oggetto, tipo, pg_get_userbyid(owner), pg_get_userbyid(nspowner)
  FROM oggetti WHERE owner <> nspowner
ORDER BY 2, 1, 3;
