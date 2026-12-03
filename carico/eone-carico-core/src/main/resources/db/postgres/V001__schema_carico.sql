-- eOneSuite - Preparazione carico
-- Schema PostgreSQL (sintassi PostgreSQL 13+; ambiente di riferimento PostgreSQL 18)
-- Regola: ogni tabella porta la colonna societa fin dal primo rilascio.

CREATE SCHEMA IF NOT EXISTS carico;
SET search_path TO carico;

-- Viaggio: il camion (introdotto per il groupage)
CREATE TABLE viaggio (
    societa             varchar(10)  NOT NULL,
    id_viaggio          bigint       GENERATED ALWAYS AS IDENTITY,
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
    stato               smallint     NOT NULL DEFAULT -1,   -- -1 in composizione, 4..7 come R/3
    freight_order_uuid  uuid,                               -- solo se TM attivo
    creato_il           timestamptz  NOT NULL DEFAULT now(),
    modificato_il       timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (id_viaggio),
    CONSTRAINT viaggio_stato_ck CHECK (stato IN (-1, 4, 5, 6, 7))
);
CREATE INDEX viaggio_soc_stato_ix ON viaggio (societa, stato);

-- BPM: parte del carico per un destinatario (ex ZFCS_BPMK)
CREATE TABLE bpm (
    societa              varchar(10)  NOT NULL,
    id_bpm               bigint       GENERATED ALWAYS AS IDENTITY,
    id_viaggio           bigint       NOT NULL REFERENCES viaggio (id_viaggio) ON DELETE CASCADE,
    committente          varchar(10)  NOT NULL,
    destinatario         varchar(10)  NOT NULL,
    stato_composizione   char(1)      NOT NULL DEFAULT 'A',
    stato_preparazione   smallint     NOT NULL DEFAULT 0,    -- 0..3 come R/3
    nota1                varchar(80),
    nota2                varchar(80),
    PRIMARY KEY (id_bpm),
    CONSTRAINT bpm_stato_ck CHECK (stato_preparazione BETWEEN 0 AND 3)
);
CREATE INDEX bpm_viaggio_ix ON bpm (id_viaggio);

-- Riga BPM: una schedulazione d'ordine (ex ZFCS_BPMP)
CREATE TABLE bpm_riga (
    id_bpm               bigint        NOT NULL REFERENCES bpm (id_bpm) ON DELETE CASCADE,
    riga                 integer       NOT NULL,
    ordine               varchar(10)   NOT NULL,   -- senza zeri iniziali
    posizione            varchar(6)    NOT NULL,
    schedulazione        varchar(4)    NOT NULL,
    materiale            varchar(40)   NOT NULL,
    descrizione          varchar(80),
    quantita             numeric(15,3) NOT NULL,
    unita_misura         varchar(3)    NOT NULL,
    -- imballo risolto (null = non ancora risolto)
    imballo_esito        char(1),                  -- R = risolto, M = mancante
    imballo_origine      char(1),                  -- S = specifico cliente+materiale, G = generale materiale
    imballo_codice       varchar(20),
    imballo_qta          numeric(15,3),
    imballo_per_pallet   integer,
    imballo_tipo_pallet  varchar(10),
    imballo_tara_kg      numeric(12,3),
    pallet_tara_kg       numeric(12,3),
    imballo_motivo       varchar(200),
    -- stima
    stima_imballi        integer,
    stima_pallet         integer,
    stima_netto_kg       numeric(15,3),
    stima_lordo_kg       numeric(15,3),            -- null se le tare non sono note
    freight_unit_uuid    uuid,                     -- solo se TM attivo
    PRIMARY KEY (id_bpm, riga)
);
CREATE INDEX bpm_riga_ordine_ix ON bpm_riga (ordine, posizione, schedulazione);

-- Partite per riga (ex ZFCS_BPMN)
CREATE TABLE bpm_partita (
    id_bpm               bigint        NOT NULL,
    riga                 integer       NOT NULL,
    partita              varchar(10)   NOT NULL,
    quantita             numeric(15,3) NOT NULL,
    disponibile_stock_e  boolean       NOT NULL DEFAULT false,
    PRIMARY KEY (id_bpm, riga, partita),
    FOREIGN KEY (id_bpm, riga) REFERENCES bpm_riga (id_bpm, riga) ON DELETE CASCADE
);

-- Colli caricati, comunicati dal magazzino (peso effettivo)
CREATE TABLE collo (
    id_viaggio           bigint        NOT NULL REFERENCES viaggio (id_viaggio) ON DELETE CASCADE,
    id_collo             varchar(40)   NOT NULL,   -- per FCS: tag RFID
    id_bpm               bigint        NOT NULL,
    riga                 integer       NOT NULL,
    partita              varchar(10),
    quantita             numeric(15,3) NOT NULL,
    peso_lordo_kg        numeric(12,3) NOT NULL,
    caricato_il          timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (id_viaggio, id_collo)
);

-- Registro delle operazioni (chi ha fatto cosa, anche dal magazzino)
CREATE TABLE registro (
    id                   bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    societa              varchar(10)   NOT NULL,
    id_viaggio           bigint,
    id_bpm               bigint,
    operazione           varchar(40)   NOT NULL,
    dettaglio            text,
    utente               varchar(40),
    origine              varchar(20)   NOT NULL,   -- UI, WMS, SISTEMA
    eseguito_il          timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX registro_viaggio_ix ON registro (id_viaggio);
