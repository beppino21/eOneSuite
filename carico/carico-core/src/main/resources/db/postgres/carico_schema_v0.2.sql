-- =====================================================================
-- Modulo carico - Modello dati PostgreSQL  v0.2
-- ---------------------------------------------------------------------
-- Schema:
--   carico_core   viaggi, BPM, righe, partite, colli caricati, registro operazioni
--
-- Esecuzione (R08/R10):
--   1. carico_roles.sql      una volta, da superutente (ruoli + schema vuoto)
--   2. questo script         come carico_owner, su database nuovo
--   3. carico_grants_app.sql come carico_owner (rieseguibile)
--   Le versioni successive: script completo carico_schema_vX.Y.sql per i database nuovi,
--   carico_migrate_A_to_B.sql per quelli esistenti. Sempre provati prima su un database di test.
--
-- Convenzioni:
--   - id interni bigint identity
--   - le tabelle di testata (viaggio, bpm, registro) portano la societa; le righe la ereditano dal padre
--   - ordine, posizione e schedulazione senza zeri iniziali (li toglie RiferimentoSchedulazione)
--   - nessun dato anagrafico copiato da SAP oltre a quello che fotografa il carico (R07)
--   - ambiente di riferimento PostgreSQL 18; sintassi compatibile dalla 13
--
-- Novita' 0.2 (9/12/2026, continuita' operativa): viaggio.conduzione (FCS/MANUALE),
-- bpm.consegna e bpm.uscita_merci (spedizione ripetibile), collo.peso_dichiarato.
-- Database esistenti: carico_migrate_0.1_to_0.2.sql
-- =====================================================================

\set ON_ERROR_STOP on

-- Lo schema (vuoto, di proprieta' di carico_owner) lo crea carico_roles.sql: carico_owner non ha
-- il permesso CREATE sul database, e CREATE SCHEMA IF NOT EXISTS lo pretende anche se lo schema esiste.

-- Viaggio: il camion (introdotto per il groupage)
CREATE TABLE carico_core.viaggio (
    id_viaggio          bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    societa             varchar(10)  NOT NULL,
    data_carico         date,
    vettore             varchar(20),
    vettore2            varchar(20),
    mezzo               varchar(20),
    mezzo_portata_kg    numeric(12,3),
    mezzo_posti_pallet  integer,
    targa               varchar(20),
    targa_rimorchio     varchar(20),
    container           varchar(20),
    sigilli             varchar(40)[] NOT NULL DEFAULT '{}',
    peso_vgm_kg         numeric(12,3),
    stato               smallint     NOT NULL DEFAULT -1   -- -1 in composizione, 4..7 come R/3
                        CONSTRAINT viaggio_stato_ck CHECK (stato IN (-1, 4, 5, 6, 7)),
    conduzione          varchar(10)  NOT NULL DEFAULT 'FCS'  -- chi conduce il carico: FCS (API) o MANUALE (ufficio)
                        CONSTRAINT viaggio_conduzione_ck CHECK (conduzione IN ('FCS', 'MANUALE')),
    creato_il           timestamptz  NOT NULL DEFAULT now(),
    modificato_il       timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX viaggio_soc_stato_ix ON carico_core.viaggio (societa, stato);

-- BPM: parte del carico per un destinatario (ex ZFCS_BPMK)
CREATE TABLE carico_core.bpm (
    id_bpm               bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    societa              varchar(10)  NOT NULL,
    id_viaggio           bigint       NOT NULL REFERENCES carico_core.viaggio (id_viaggio) ON DELETE CASCADE,
    committente          varchar(10)  NOT NULL,
    destinatario         varchar(10)  NOT NULL,
    stato_composizione   char(1)      NOT NULL DEFAULT 'A'
                         CONSTRAINT bpm_composizione_ck CHECK (stato_composizione IN ('A','B','C')),
    stato_preparazione   smallint     NOT NULL DEFAULT 0    -- 0..3 come R/3
                         CONSTRAINT bpm_stato_ck CHECK (stato_preparazione BETWEEN 0 AND 3),
    nota1                varchar(80),
    nota2                varchar(80),
    consegna             varchar(10),                       -- consegna SAP creata alla spedizione
    uscita_merci         boolean      NOT NULL DEFAULT false -- uscita merci registrata in SAP
);
CREATE INDEX bpm_viaggio_ix ON carico_core.bpm (id_viaggio);

-- Riga BPM: una schedulazione d'ordine (ex ZFCS_BPMP)
CREATE TABLE carico_core.bpm_riga (
    id_bpm               bigint        NOT NULL REFERENCES carico_core.bpm (id_bpm) ON DELETE CASCADE,
    riga                 integer       NOT NULL,
    ordine               varchar(10)   NOT NULL,
    posizione            varchar(6)    NOT NULL,
    schedulazione        varchar(4)    NOT NULL,
    materiale            varchar(40)   NOT NULL,
    descrizione          varchar(80),
    quantita             numeric(15,3) NOT NULL,
    unita_misura         varchar(3)    NOT NULL,
    -- imballo risolto al momento della composizione (NULL = non ancora risolto)
    imballo_esito        char(1)       CONSTRAINT bpm_riga_esito_ck CHECK (imballo_esito IN ('R','M')),   -- Risolto / Mancante
    imballo_origine      char(1)       CONSTRAINT bpm_riga_origine_ck CHECK (imballo_origine IN ('S','G')), -- Specifico cliente+materiale / Generale
    imballo_codice       varchar(20),
    imballo_qta          numeric(15,3),
    imballo_per_pallet   integer,
    imballo_tipo_pallet  varchar(10),
    imballo_tara_kg      numeric(12,3),
    pallet_tara_kg       numeric(12,3),
    imballo_motivo       varchar(200),                 -- solo se Mancante: perche'
    -- stima
    stima_imballi        integer,
    stima_pallet         integer,
    stima_netto_kg       numeric(15,3),
    stima_lordo_kg       numeric(15,3),                -- NULL se le tare non sono note
    PRIMARY KEY (id_bpm, riga),
    CONSTRAINT bpm_riga_mancante_ck CHECK (imballo_esito IS DISTINCT FROM 'M' OR imballo_motivo IS NOT NULL)
);
CREATE INDEX bpm_riga_ordine_ix ON carico_core.bpm_riga (ordine, posizione, schedulazione);

-- Partite per riga (ex ZFCS_BPMN)
CREATE TABLE carico_core.bpm_partita (
    id_bpm               bigint        NOT NULL,
    riga                 integer       NOT NULL,
    partita              varchar(10)   NOT NULL,
    quantita             numeric(15,3) NOT NULL,
    disponibile_stock_e  boolean       NOT NULL DEFAULT false,
    PRIMARY KEY (id_bpm, riga, partita),
    FOREIGN KEY (id_bpm, riga) REFERENCES carico_core.bpm_riga (id_bpm, riga) ON DELETE CASCADE
);

-- Colli caricati, comunicati dal magazzino (peso effettivo).
-- Nessuna FK verso bpm_riga: il salvataggio del Viaggio riscrive le righe, e un collo gia' caricato
-- deve restare anche se la riga viene ricomposta. La coerenza la controlla il servizio.
CREATE TABLE carico_core.collo (
    id_viaggio           bigint        NOT NULL REFERENCES carico_core.viaggio (id_viaggio) ON DELETE CASCADE,
    id_collo             varchar(40)   NOT NULL,       -- per FCS: tag RFID
    id_bpm               bigint        NOT NULL,
    riga                 integer       NOT NULL,
    partita              varchar(10),
    quantita             numeric(15,3) NOT NULL,
    peso_lordo_kg        numeric(12,3) NOT NULL,
    caricato_il          timestamptz   NOT NULL DEFAULT now(),
    peso_dichiarato      boolean       NOT NULL DEFAULT false, -- true: peso dichiarato a mano (carico manuale)
    PRIMARY KEY (id_viaggio, id_collo)
);

-- Registro delle operazioni (chi ha fatto cosa, anche dal magazzino). Per carico_app: solo inserimento.
CREATE TABLE carico_core.registro (
    id                   bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    societa              varchar(10)   NOT NULL,
    id_viaggio           bigint,
    id_bpm               bigint,
    operazione           varchar(40)   NOT NULL,
    dettaglio            text,
    utente               varchar(40),
    origine              varchar(20)   NOT NULL
                         CONSTRAINT registro_origine_ck CHECK (origine IN ('UI','WMS','SISTEMA')),
    eseguito_il          timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX registro_viaggio_ix ON carico_core.registro (id_viaggio);
