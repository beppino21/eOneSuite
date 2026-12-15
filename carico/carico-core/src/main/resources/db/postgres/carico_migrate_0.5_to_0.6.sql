-- =====================================================================
-- Modulo carico - migrazione schema 0.5 -> 0.6  (15/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.5; POI carico_grants_app.sql (i permessi di modifica del
-- Viaggio sono per colonna: senza, l'applicazione non riesce a salvare nessun Viaggio).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo). Rieseguibile.
--
--   viaggio.finestra_carico, note_trasporto   dati per il vettore, sulla richiesta di trasporto
--   viaggio.rt_revisione, rt_emessa_il, rt_impronta   ultima richiesta emessa (per la revisione successiva)
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS finestra_carico varchar(60);
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS note_trasporto  varchar(1000);
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS rt_revisione    integer;
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS rt_emessa_il    timestamp;
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS rt_impronta     varchar(64);

COMMIT;
