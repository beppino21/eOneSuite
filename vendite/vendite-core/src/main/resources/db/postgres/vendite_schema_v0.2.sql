-- =====================================================================
-- Modulo Vendite - schema vendite_core v0.2 (01/01/2027)
-- ---------------------------------------------------------------------
-- Database nuovo: come vendite_owner, dopo vendite_roles.sql; POI vendite_grants_app.sql.
-- Database in v0.1: vendite_migrate_0.1_to_0.2.sql.
-- 0.2: stati ALLINEATA e PREZZO_DIVERSO della richiesta di invio (confronto del netto, S18); il job riprende
--      anche le INVIATA (netto da confrontare).
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo).
--
-- Prima pietra (Vendite - Impostazione, cap. 2 e 5; S16, S17):
--   carrello              l'ordine finche' la suite ne e' padrona; dopo la conferma ne resta la copia con il numero ERP
--   carrello_riga         quantita' inserita, richiesta (non cambia) e confezionata (quella ordinata nell'ERP)
--   carrello_riga_prezzo  derivazione del prezzo: componenti del motore in ordine di applicazione
--   richiesta_invio       scritture da fare nell'ERP, salvate con la conferma ed eseguite dal job VEN_INVIO_ERP
-- Quantita' a 3 decimali, nell'unita' di base del materiale; prezzi unitari a 4 decimali.
-- =====================================================================

BEGIN;

CREATE TABLE vendite_core.carrello (
    id             varchar(36)  PRIMARY KEY,                -- UUID: anche chiave di idempotenza verso l'ERP
    societa        varchar(10)  NOT NULL,
    cliente        varchar(20)  NOT NULL,
    valuta         varchar(5)   NOT NULL,
    stato          varchar(12)  NOT NULL CHECK (stato IN ('BOZZA', 'CONFERMATO')),
    creato_da      varchar(80),
    creato_il      timestamptz  NOT NULL,
    confermato_da  varchar(80),
    confermato_il  timestamptz,
    ordine_erp     varchar(20),                             -- numero dell'ordine nell'ERP, dopo l'invio
    modificato_il  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT carrello_conferma_ck CHECK ((stato = 'BOZZA') = (confermato_il IS NULL))
);
CREATE INDEX carrello_cliente_ix ON vendite_core.carrello (societa, cliente, creato_il DESC);
CREATE INDEX carrello_ordine_erp_ix ON vendite_core.carrello (ordine_erp) WHERE ordine_erp IS NOT NULL;

CREATE TABLE vendite_core.carrello_riga (
    carrello_id           varchar(36)   NOT NULL REFERENCES vendite_core.carrello (id) ON DELETE CASCADE,
    numero                integer       NOT NULL CHECK (numero > 0),
    materiale             varchar(40)   NOT NULL,
    descrizione           varchar(80),
    unita_base            varchar(6)    NOT NULL,
    unita_inserita        varchar(10)   NOT NULL CHECK (unita_inserita IN ('BASE', 'COLLO', 'SUPPORTO')),
    quantita_inserita     numeric(15,3) NOT NULL CHECK (quantita_inserita > 0),
    quantita_richiesta    numeric(15,3) NOT NULL CHECK (quantita_richiesta > 0),
    vincolo               varchar(16)   NOT NULL CHECK (vincolo IN ('COLLI_INTERI', 'SUPPORTI_INTERI', 'LIBERO')),
    quantita_per_collo    numeric(15,3) CHECK (quantita_per_collo > 0),   -- confezione usata; NULL = non nota
    colli_per_supporto    integer       CHECK (colli_per_supporto > 0),   -- NULL = colli sfusi
    quantita_confezionata numeric(15,3) NOT NULL,
    colli                 numeric(15,3),
    supporti              numeric(15,3),
    peso_netto_kg         numeric(15,3),
    netto_unitario        numeric(15,4) NOT NULL,
    PRIMARY KEY (carrello_id, numero),
    CONSTRAINT carrello_riga_non_sotto_ck CHECK (quantita_confezionata >= quantita_richiesta),
    CONSTRAINT carrello_riga_confezione_ck CHECK (quantita_per_collo IS NOT NULL OR vincolo = 'LIBERO')
);

CREATE TABLE vendite_core.carrello_riga_prezzo (
    carrello_id       varchar(36)   NOT NULL,
    numero            integer       NOT NULL,
    posizione         integer       NOT NULL CHECK (posizione > 0),      -- ordine di applicazione (cascata)
    codice            varchar(20)   NOT NULL,                            -- codice del motore, non dell'ERP (S18)
    tipo              varchar(12)   NOT NULL CHECK (tipo IN ('PREZZO', 'PERCENTUALE', 'IMPORTO')),
    valore            numeric(15,4) NOT NULL,
    effetto_unitario  numeric(15,4) NOT NULL,
    descrizione       varchar(80),
    PRIMARY KEY (carrello_id, numero, posizione),
    FOREIGN KEY (carrello_id, numero) REFERENCES vendite_core.carrello_riga (carrello_id, numero) ON DELETE CASCADE
);

CREATE TABLE vendite_core.richiesta_invio (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    carrello_id         varchar(36)  NOT NULL REFERENCES vendite_core.carrello (id),
    operazione          varchar(10)  NOT NULL CHECK (operazione IN ('CREA')),
    stato               varchar(14)  NOT NULL,
    tentativi           integer      NOT NULL DEFAULT 0 CHECK (tentativi >= 0),
    prossimo_tentativo  timestamptz  NOT NULL,
    ultimo_esito        text,
    numero_erp          varchar(20),
    creata_il           timestamptz  NOT NULL,
    aggiornata_il       timestamptz  NOT NULL,
    CONSTRAINT richiesta_invio_stato_ck CHECK (stato IN ('DA_INVIARE', 'INCERTA', 'INVIATA', 'ALLINEATA',
                                                         'PREZZO_DIVERSO', 'RESPINTA', 'DA_VERIFICARE'))
);
-- una sola creazione per carrello
CREATE UNIQUE INDEX richiesta_invio_crea_uk ON vendite_core.richiesta_invio (carrello_id) WHERE operazione = 'CREA';
-- da elaborare: il job legge solo queste
CREATE INDEX richiesta_invio_da_fare_ix ON vendite_core.richiesta_invio (prossimo_tentativo, id)
    WHERE stato IN ('DA_INVIARE', 'INCERTA', 'INVIATA');

COMMIT;
