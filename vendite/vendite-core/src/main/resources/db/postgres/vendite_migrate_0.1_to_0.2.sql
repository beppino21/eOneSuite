-- =====================================================================
-- Modulo Vendite - migrazione vendite_core 0.1 -> 0.2 (01/01/2027)
-- ---------------------------------------------------------------------
-- Come vendite_owner, su un database in v0.1; POI vendite_grants_app.sql.
-- Rieseguibile. Prima su eone_test, poi su eone (S07).
--
-- Confronto del netto dopo la creazione dell'ordine (S18): nuovi stati della richiesta di invio
-- ALLINEATA e PREZZO_DIVERSO; il job riprende anche le INVIATA (netto ancora da confrontare).
-- Le richieste gia' INVIATA restano tali: al primo giro il job ne confronta il netto.
-- =====================================================================

BEGIN;

-- il vincolo della v0.1 aveva il nome generato da PostgreSQL
ALTER TABLE vendite_core.richiesta_invio DROP CONSTRAINT IF EXISTS richiesta_invio_stato_check;
ALTER TABLE vendite_core.richiesta_invio DROP CONSTRAINT IF EXISTS richiesta_invio_stato_ck;
ALTER TABLE vendite_core.richiesta_invio ADD CONSTRAINT richiesta_invio_stato_ck
    CHECK (stato IN ('DA_INVIARE', 'INCERTA', 'INVIATA', 'ALLINEATA', 'PREZZO_DIVERSO', 'RESPINTA', 'DA_VERIFICARE'));

DROP INDEX IF EXISTS vendite_core.richiesta_invio_da_fare_ix;
CREATE INDEX richiesta_invio_da_fare_ix ON vendite_core.richiesta_invio (prossimo_tentativo, id)
    WHERE stato IN ('DA_INVIARE', 'INCERTA', 'INVIATA');

COMMIT;
