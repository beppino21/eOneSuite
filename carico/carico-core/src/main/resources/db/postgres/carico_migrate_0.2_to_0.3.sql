-- =====================================================================
-- Modulo carico - migrazione schema 0.2 -> 0.3  (12/12/2026)
-- ---------------------------------------------------------------------
-- Esecuzione: come carico_owner, su un database alla 0.2; poi carico_grants_app.sql (nuove tabelle e colonne).
-- Provare prima su un database di test (R10). Senza \set si puo' eseguire anche da pgAdmin.
--
--   bpm.sequenza              ordine delle tappe nel Viaggio (1 = prima tappa); i BPM esistenti in ordine di id
--   bpm_riga.imballo_esito    'E' = imballo di eccezione (parti in bpm_riga_imballo)
--   bpm_riga_imballo          parti dell'imballo di eccezione di una riga BPM (uno o piu' imballi)
--   imballo_eccezione         imballo cambiato dal cruscotto per una schedulazione, prima di ogni Viaggio
--   mezzo                     anagrafica dei mezzi con portata, posti pallet e volume
-- =====================================================================

BEGIN;

ALTER TABLE carico_core.bpm ADD COLUMN IF NOT EXISTS sequenza integer NOT NULL DEFAULT 0;
UPDATE carico_core.bpm b SET sequenza = s.n
  FROM (SELECT id_bpm, row_number() OVER (PARTITION BY id_viaggio ORDER BY id_bpm) AS n FROM carico_core.bpm) s
 WHERE b.id_bpm = s.id_bpm AND b.sequenza = 0;

ALTER TABLE carico_core.bpm_riga DROP CONSTRAINT IF EXISTS bpm_riga_esito_ck;
ALTER TABLE carico_core.bpm_riga
    ADD CONSTRAINT bpm_riga_esito_ck CHECK (imballo_esito IN ('R','M','E'));

CREATE TABLE IF NOT EXISTS carico_core.bpm_riga_imballo (
    id_bpm               bigint        NOT NULL,
    riga                 integer       NOT NULL,
    parte                integer       NOT NULL,
    collo                varchar(20)   NOT NULL,
    bancale              varchar(20)   NOT NULL,
    quantita_per_collo   numeric(15,3) NOT NULL,
    colli_per_bancale    integer       NOT NULL,
    tara_collo_kg        numeric(12,3),
    tara_bancale_kg      numeric(12,3),
    quantita             numeric(15,3) NOT NULL,
    PRIMARY KEY (id_bpm, riga, parte),
    FOREIGN KEY (id_bpm, riga) REFERENCES carico_core.bpm_riga (id_bpm, riga) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS carico_core.imballo_eccezione (
    societa                 varchar(10)   NOT NULL,
    ordine                  varchar(10)   NOT NULL,
    posizione               varchar(6)    NOT NULL,
    schedulazione           varchar(4)    NOT NULL,
    parte                   integer       NOT NULL,
    collo                   varchar(20)   NOT NULL,
    bancale                 varchar(20)   NOT NULL,
    quantita_per_collo      numeric(15,3) NOT NULL CONSTRAINT imballo_eccezione_qpc_ck CHECK (quantita_per_collo > 0),
    colli_per_bancale       integer       NOT NULL CONSTRAINT imballo_eccezione_cpb_ck CHECK (colli_per_bancale > 0),
    quantita                numeric(15,3) NOT NULL CONSTRAINT imballo_eccezione_qta_ck CHECK (quantita > 0),
    quantita_schedulazione  numeric(15,3) NOT NULL,  -- quantita' in SAP quando l'eccezione e' stata decisa
    utente                  varchar(40),
    modificato_il           timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (societa, ordine, posizione, schedulazione, parte)
);

CREATE TABLE IF NOT EXISTS carico_core.mezzo (
    societa              varchar(10)   NOT NULL,
    codice               varchar(20)   NOT NULL,
    descrizione          varchar(80),
    portata_kg           numeric(12,3) NOT NULL CONSTRAINT mezzo_portata_ck CHECK (portata_kg > 0),
    posti_pallet         integer       NOT NULL DEFAULT 0 CONSTRAINT mezzo_posti_ck CHECK (posti_pallet >= 0),
    volume_m3            numeric(9,3)  CONSTRAINT mezzo_volume_ck CHECK (volume_m3 IS NULL OR volume_m3 > 0),
    mezzo_tm             varchar(20),  -- mezzo di trasporto di SAP TM, per il Freight Order
    attivo               boolean       NOT NULL DEFAULT true,
    modificato_il        timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (societa, codice)
);

COMMIT;
