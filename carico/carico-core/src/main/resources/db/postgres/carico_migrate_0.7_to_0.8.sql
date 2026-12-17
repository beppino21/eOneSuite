-- =====================================================================
-- Modulo carico - migrazione schema 0.7 -> 0.8  (17/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.7; POI carico_grants_app.sql (i permessi di modifica del
-- Viaggio sono per colonna: senza, l'applicazione non riesce a salvare nessun Viaggio).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo). Rieseguibile.
--
--   viaggio.ora_carico, ore_finestra   ora presunta di carico e ampiezza della finestra (es. 8:00 e 2 ore ->
--                                      "8:00-10:00" sulla richiesta di trasporto)
--   viaggio.finestra_carico            ELIMINATA: il testo libero non si usa piu' (deciso il 17/12, i valori si perdono)
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS ora_carico time;
ALTER TABLE carico_core.viaggio ADD COLUMN IF NOT EXISTS ore_finestra smallint;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'viaggio_ore_finestra_check') THEN
        ALTER TABLE carico_core.viaggio ADD CONSTRAINT viaggio_ore_finestra_check CHECK (ore_finestra BETWEEN 1 AND 24);
    END IF;
END $$;
ALTER TABLE carico_core.viaggio DROP COLUMN IF EXISTS finestra_carico;

COMMIT;
