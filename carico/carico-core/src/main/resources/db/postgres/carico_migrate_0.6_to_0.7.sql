-- =====================================================================
-- Modulo carico - migrazione schema 0.6 -> 0.7  (16/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.6; POI carico_grants_app.sql (i permessi di modifica del
-- Viaggio sono per colonna: senza, l'applicazione non riesce a salvare nessun Viaggio).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo). Rieseguibile.
--
--   viaggio.paese_targa   paese di immatricolazione della targa del camion, per l'ordine di trasporto
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS paese_targa varchar(3);

COMMIT;
