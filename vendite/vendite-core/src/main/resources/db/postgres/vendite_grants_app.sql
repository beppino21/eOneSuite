-- =====================================================================
-- Modulo Vendite - permessi dell'utente applicativo vendite_app (schema 0.1, S08)
-- ---------------------------------------------------------------------
-- Script UNICO e COMPLETO: come vendite_owner, dopo l'installazione e dopo ogni migrazione. Rieseguibile,
-- transazione unica, REVOKE iniziale. Senza \set: si esegue anche da pgAdmin (con psql: -v ON_ERROR_STOP=1).
-- Gli schemi comuni hanno i loro script: eone_connect_grants_app.sql, eone_anagrafiche_grants_app.sql.
--
-- Principio: vendite_app legge tutto, scrive solo cio' che l'applicazione scrive davvero.
-- =====================================================================

BEGIN;

REVOKE ALL ON ALL TABLES IN SCHEMA vendite_core FROM vendite_app;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA vendite_core FROM vendite_app;

GRANT USAGE ON SCHEMA vendite_core TO vendite_app;

-- Lettura: tutto
GRANT SELECT ON ALL TABLES IN SCHEMA vendite_core TO vendite_app;

-- Carrello: si crea; poi cambiano solo conferma, numero ERP e data di modifica. Non si cancella.
GRANT INSERT ON vendite_core.carrello TO vendite_app;
GRANT UPDATE (stato, confermato_da, confermato_il, ordine_erp, modificato_il) ON vendite_core.carrello TO vendite_app;

-- Righe e componenti di prezzo: in bozza il salvataggio li riscrive (cancella e reinserisce).
GRANT INSERT, DELETE ON vendite_core.carrello_riga, vendite_core.carrello_riga_prezzo TO vendite_app;

-- Richieste di invio: si creano con la conferma, poi le aggiorna il job. Non si cancellano.
GRANT INSERT ON vendite_core.richiesta_invio TO vendite_app;
GRANT UPDATE (stato, tentativi, prossimo_tentativo, ultimo_esito, numero_erp, aggiornata_il)
    ON vendite_core.richiesta_invio TO vendite_app;

-- Numeratori (identity)
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA vendite_core TO vendite_app;

COMMIT;
