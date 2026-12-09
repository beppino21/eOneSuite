-- =====================================================================
-- Modulo carico - migrazione schema 0.1 -> 0.2  (9/12/2026, continuita' operativa)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.1; poi carico_grants_app.sql (nuove colonne
-- aggiornabili). Provare prima su un database di test (R10). Senza \set si puo' eseguire anche da pgAdmin.
--
--   viaggio.conduzione      FCS (default, i Viaggi esistenti restano a FCS) o MANUALE
--   bpm.consegna            consegna SAP creata alla spedizione
--   bpm.uscita_merci        uscita merci registrata: la spedizione interrotta riparte senza doppioni
--   collo.peso_dichiarato   peso dichiarato a mano invece che pesato da FCS
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.viaggio
    ADD COLUMN IF NOT EXISTS conduzione varchar(10) NOT NULL DEFAULT 'FCS';
ALTER TABLE carico_core.viaggio DROP CONSTRAINT IF EXISTS viaggio_conduzione_ck;
ALTER TABLE carico_core.viaggio
    ADD CONSTRAINT viaggio_conduzione_ck CHECK (conduzione IN ('FCS', 'MANUALE'));

ALTER TABLE carico_core.bpm
    ADD COLUMN IF NOT EXISTS consegna     varchar(10),
    ADD COLUMN IF NOT EXISTS uscita_merci boolean NOT NULL DEFAULT false;

ALTER TABLE carico_core.collo
    ADD COLUMN IF NOT EXISTS peso_dichiarato boolean NOT NULL DEFAULT false;

COMMIT;
