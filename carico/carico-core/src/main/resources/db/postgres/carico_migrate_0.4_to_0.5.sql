-- =====================================================================
-- Modulo carico - migrazione schema 0.4 -> 0.5  (15/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.4; POI carico_grants_app.sql (i permessi di modifica del
-- Viaggio sono per colonna: senza, l'applicazione non riesce a salvare nessun Viaggio).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo).
--
--   viaggio.fo_*   ordine di trasporto (freight order di SAP TM) del Viaggio: numero, UUID, esito, nota
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS fo_numero varchar(20);
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS fo_uuid   varchar(36);
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS fo_esito  varchar(15);
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS fo_nota   varchar(400);

ALTER TABLE carico_core.viaggio DROP CONSTRAINT IF EXISTS viaggio_fo_esito_ck;
ALTER TABLE carico_core.viaggio ADD CONSTRAINT viaggio_fo_esito_ck
    CHECK (fo_esito IN ('IN_CORSO', 'COMPLETO', 'PARZIALE', 'NON_PREVISTO'));

COMMIT;
