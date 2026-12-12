-- =====================================================================
-- Modulo carico - migrazione schema 0.3 -> 0.4  (12/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.3; poi carico_grants_app.sql (nuova tabella).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo).
--
--   vettore   fornitori di SAP abilitati come vettori del carico (l'anagrafica resta in SAP)
-- =====================================================================

BEGIN;

CREATE TABLE IF NOT EXISTS carico_core.vettore (
    societa              varchar(10)   NOT NULL,
    fornitore            varchar(10)   NOT NULL,   -- codice fornitore (business partner) di SAP
    nome                 varchar(80),              -- nome letto da SAP all'abilitazione, solo promemoria
    nota                 varchar(120),
    attivo               boolean       NOT NULL DEFAULT true,
    modificato_il        timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (societa, fornitore)
);

COMMIT;
