-- =====================================================================
-- Modulo carico - migrazione schema 0.8 -> 0.9  (26/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.8; POI carico_grants_app.sql (i permessi di modifica del
-- vettore sono per colonna: senza, l'applicazione non riesce a salvare i valori nuovi).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo). Rieseguibile.
--
--   vettore.ora_carico, ore_finestra   ora di carico e ampiezza della finestra proposte per i Viaggi del vettore.
--                                      Vuote = quelle del file di configurazione. Il Viaggio che le indica vince.
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.vettore ADD COLUMN IF NOT EXISTS ora_carico time;
ALTER TABLE carico_core.vettore ADD COLUMN IF NOT EXISTS ore_finestra smallint;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'vettore_ore_finestra_check') THEN
        ALTER TABLE carico_core.vettore ADD CONSTRAINT vettore_ore_finestra_check CHECK (ore_finestra BETWEEN 1 AND 24);
    END IF;
END $$;

COMMIT;
