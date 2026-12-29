-- =====================================================================
-- Anagrafiche comuni della suite - schema eone_anagrafiche v0.1 (28/12/2026, S20)
-- ---------------------------------------------------------------------
-- Database nuovo: come eone_owner, dopo eone_anagrafiche_roles.sql; POI eone_anagrafiche_grants_app.sql.
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo).
--
-- Imballi = collo (contenitore) + supporto (bancale, facoltativo) + regola che dice quale coppia usare e quanto
-- ci sta. La regola si cerca dal piu' specifico: cliente + materiale -> materiale -> cliente + gruppo merci ->
-- gruppo merci. Codici come nell'ERP, senza zeri iniziali se numerici (li toglie il servizio).
-- =====================================================================

BEGIN;

CREATE TABLE eone_anagrafiche.imb_collo (
    societa        varchar(10)   NOT NULL,
    codice         varchar(20)   NOT NULL,
    descrizione    varchar(80),
    tara_kg        numeric(12,3) CHECK (tara_kg >= 0),          -- NULL = non nota: le regole che lo usano danno "Mancante"
    attivo         boolean       NOT NULL DEFAULT true,
    modificato_il  timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (societa, codice)
);

CREATE TABLE eone_anagrafiche.imb_supporto (
    societa        varchar(10)   NOT NULL,
    codice         varchar(20)   NOT NULL,
    descrizione    varchar(80),
    tara_kg        numeric(12,3) CHECK (tara_kg >= 0),
    lunghezza_cm   integer       CHECK (lunghezza_cm > 0),      -- facoltative: servono per i metri lineari
    larghezza_cm   integer       CHECK (larghezza_cm > 0),
    altezza_max_cm integer       CHECK (altezza_max_cm > 0),
    attivo         boolean       NOT NULL DEFAULT true,
    modificato_il  timestamptz   NOT NULL DEFAULT now(),
    PRIMARY KEY (societa, codice)
);

CREATE TABLE eone_anagrafiche.imb_regola (
    id                  bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    societa             varchar(10)   NOT NULL,
    cliente             varchar(20),                           -- NULL = per tutti i clienti
    materiale           varchar(40),                           -- materiale OPPURE gruppo merci, mai entrambi
    gruppo_merci        varchar(20),
    collo               varchar(20)   NOT NULL,
    quantita_per_collo  numeric(15,3) NOT NULL CHECK (quantita_per_collo > 0),
    supporto            varchar(20),                           -- NULL = colli sfusi, senza bancale
    colli_per_supporto  integer       CHECK (colli_per_supporto > 0),
    nota                varchar(120),
    attiva              boolean       NOT NULL DEFAULT true,
    modificato_il       timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT imb_regola_chi_ck CHECK ((materiale IS NULL) <> (gruppo_merci IS NULL)),
    CONSTRAINT imb_regola_supporto_ck CHECK ((supporto IS NULL) = (colli_per_supporto IS NULL)),
    FOREIGN KEY (societa, collo) REFERENCES eone_anagrafiche.imb_collo (societa, codice),
    FOREIGN KEY (societa, supporto) REFERENCES eone_anagrafiche.imb_supporto (societa, codice)
);

-- una sola regola per "chi"
CREATE UNIQUE INDEX imb_regola_chi_uk ON eone_anagrafiche.imb_regola
    (societa, coalesce(cliente, ''), coalesce(materiale, ''), coalesce(gruppo_merci, ''));
CREATE INDEX imb_regola_materiale_ix ON eone_anagrafiche.imb_regola (societa, materiale) WHERE materiale IS NOT NULL;
CREATE INDEX imb_regola_gruppo_ix ON eone_anagrafiche.imb_regola (societa, gruppo_merci) WHERE gruppo_merci IS NOT NULL;

COMMIT;
