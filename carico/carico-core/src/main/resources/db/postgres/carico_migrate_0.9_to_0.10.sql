-- =====================================================================
-- Modulo carico - migrazione schema 0.9 -> 0.10  (28/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.9; POI carico_grants_app.sql.
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo). Rieseguibile.
--
--   bpm_riga.imballo_origine  da S/G a S/G/C/F: le regole dell'anagrafica imballi comune (eone_anagrafiche) si
--                             cercano anche per cliente + gruppo merci (C) e per gruppo merci (F).
--   Colli sfusi: imballo_per_pallet = 0 era gia' ammesso dalla colonna; ora lo produce l'applicazione.
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.bpm_riga DROP CONSTRAINT IF EXISTS bpm_riga_origine_ck;
ALTER TABLE carico_core.bpm_riga ADD CONSTRAINT bpm_riga_origine_ck CHECK (imballo_origine IN ('S','G','C','F'));

COMMIT;
