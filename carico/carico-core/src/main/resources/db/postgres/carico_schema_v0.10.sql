-- =====================================================================
-- Modulo carico - Modello dati PostgreSQL  v0.10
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
-- Novita' 0.3 (12/12/2026): bpm.sequenza (ordine delle tappe), imballo di eccezione per schedulazione
-- (imballo_eccezione) e sulle righe BPM (imballo_esito 'E', bpm_riga_imballo), anagrafica mezzi (mezzo).
-- Novita' 0.4 (12/12/2026): vettore (fornitori di SAP abilitati come vettori del carico).
-- Novita' 0.10 (28/12/2026): origine dell'imballo a quattro valori (bpm_riga.imballo_origine S, G, C = cliente +
--                 gruppo merci, F = gruppo merci) per l'anagrafica imballi comune (eone_anagrafiche, S20); colli sfusi
--                 (imballo_per_pallet = 0).
-- Novita' 0.9 (26/12/2026): ora di carico e ampiezza della finestra proposte per vettore (vettore.ora_carico,
--                 ore_finestra): il Viaggio senza valori propri prende quelli del vettore, poi quelli del file.
-- Novita' 0.8 (17/12/2026): ora presunta di carico e ampiezza della finestra (viaggio.ora_carico, ore_finestra) al
--                 posto del testo libero finestra_carico.
-- Novita' 0.7 (16/12/2026): paese della targa del camion (viaggio.paese_targa), per l'ordine di trasporto.
-- Novita' 0.6 (15/12/2026): richiesta di trasporto (viaggio.finestra_carico, note_trasporto, rt_revisione,
--                     rt_emessa_il, rt_impronta).
-- Novita' 0.5 (15/12/2026): ordine di trasporto sul Viaggio (viaggio.fo_numero, fo_uuid, fo_esito, fo_nota).
-- Database esistenti: carico_migrate_0.1_to_0.2.sql, carico_migrate_0.2_to_0.3.sql, carico_migrate_0.3_to_0.4.sql,
--                     carico_migrate_0.4_to_0.5.sql, carico_migrate_0.5_to_0.6.sql,
--                     carico_migrate_0.6_to_0.7.sql, carico_migrate_0.7_to_0.8.sql, carico_migrate_0.8_to_0.9.sql, carico_migrate_0.9_to_0.10.sql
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
    -- ordine di trasporto (freight order di SAP TM), dalla 0.5
    fo_numero           varchar(20),
    fo_uuid             varchar(36),
    fo_esito            varchar(15)
                        CONSTRAINT viaggio_fo_esito_ck CHECK (fo_esito IN ('IN_CORSO', 'COMPLETO', 'PARZIALE', 'NON_PREVISTO')),
    fo_nota             varchar(400),
    -- richiesta di trasporto al vettore, dalla 0.6
    ora_carico          time,          -- ora presunta di carico (vuota = quella del file), dalla 0.8
    ore_finestra        smallint CHECK (ore_finestra BETWEEN 1 AND 24),   -- ampiezza della finestra, dalla 0.8
    note_trasporto      varchar(1000),
    rt_revisione        integer,
    rt_emessa_il        timestamp,
    rt_impronta         varchar(64),
    paese_targa         varchar(3),    -- paese di immatricolazione della targa (ISO), dalla 0.7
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
    uscita_merci         boolean      NOT NULL DEFAULT false, -- uscita merci registrata in SAP
    sequenza             integer      NOT NULL DEFAULT 0      -- ordine delle tappe nel Viaggio (1 = prima tappa)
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
    imballo_esito        char(1)       CONSTRAINT bpm_riga_esito_ck CHECK (imballo_esito IN ('R','M','E')),   -- Risolto / Mancante / Eccezione
    imballo_origine      char(1)       CONSTRAINT bpm_riga_origine_ck CHECK (imballo_origine IN ('S','G','C','F')), -- cliente+materiale / materiale / cliente+gruppo merci / gruppo merci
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

-- Parti dell'imballo di eccezione di una riga BPM (imballo_esito 'E'): uno o piu' imballi
CREATE TABLE carico_core.bpm_riga_imballo (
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

-- Imballo cambiato dal cruscotto per una schedulazione (una o piu' parti): vale prima di ogni Viaggio e passa
-- alla riga BPM quando la schedulazione viene composta. Se in SAP la quantita' cambia l'eccezione va rivista.
CREATE TABLE carico_core.imballo_eccezione (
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

-- Anagrafica dei mezzi: il Viaggio ne copia codice, portata e posti pallet (resta com'era anche se l'anagrafica cambia)
CREATE TABLE carico_core.mezzo (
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

-- Vettori: fornitori di SAP abilitati come vettori del carico. L'anagrafica resta in SAP; il nome e' un promemoria.
CREATE TABLE carico_core.vettore (
    societa              varchar(10)   NOT NULL,
    fornitore            varchar(10)   NOT NULL,   -- codice fornitore (business partner) di SAP
    nome                 varchar(80),              -- nome letto da SAP all'abilitazione, solo promemoria
    nota                 varchar(120),
    attivo               boolean       NOT NULL DEFAULT true,
    ora_carico           time,                     -- ora di carico proposta per i Viaggi del vettore, dalla 0.9
    ore_finestra         smallint CHECK (ore_finestra BETWEEN 1 AND 24),   -- ampiezza proposta, dalla 0.9
    modificato_il        timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (societa, fornitore)
);
