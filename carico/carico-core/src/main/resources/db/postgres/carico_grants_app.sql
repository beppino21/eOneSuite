-- carico: permessi dell'utente applicativo carico_app (schema 0.1).
--
-- Script UNICO e COMPLETO: si esegue come carico_owner (proprietario delle tabelle) in ogni ambiente,
-- dopo l'installazione o dopo una migrazione. Si puo' rieseguire quante volte si vuole.
-- Gli schemi comuni (eone_connect, eone_org) hanno i loro permessi: qui solo carico_core.
--
-- Principio (come eWF): carico_app legge tutto, scrive solo cio' che l'applicazione scrive davvero.
-- Il REVOKE iniziale fa si' che un permesso tolto da una versione sparisca anche dai database esistenti.

\set ON_ERROR_STOP on

BEGIN;

REVOKE ALL ON ALL TABLES IN SCHEMA carico_core FROM carico_app;

GRANT USAGE ON SCHEMA carico_core TO carico_app;

-- Lettura: tutto
GRANT SELECT ON ALL TABLES IN SCHEMA carico_core TO carico_app;

-- Viaggi: si creano e si aggiornano, non si cancellano (si chiudono con lo stato).
-- Societa' e data di creazione non cambiano dopo l'inserimento.
-- DELETE sul Viaggio (7/12): annullamento di un Viaggio in composizione; BPM, righe e colli cadono in cascata
GRANT INSERT, DELETE ON carico_core.viaggio TO carico_app;
GRANT UPDATE (data_carico, vettore, vettore2, mezzo, mezzo_portata_kg, mezzo_posti_pallet,
              targa, targa_rimorchio, container, sigilli, peso_vgm_kg, stato, modificato_il) ON carico_core.viaggio TO carico_app;

-- BPM: il salvataggio del Viaggio toglie quelli rimossi. Societa' e Viaggio di appartenenza non cambiano.
GRANT INSERT, DELETE ON carico_core.bpm TO carico_app;
GRANT UPDATE (committente, destinatario, stato_composizione, stato_preparazione, nota1, nota2)
    ON carico_core.bpm TO carico_app;

-- Righe e colli: il salvataggio li riscrive (cancella e reinserisce), non li modifica.
-- Le partite si cancellano in cascata con la riga: basta l'inserimento.
GRANT INSERT, DELETE ON carico_core.bpm_riga, carico_core.collo TO carico_app;
GRANT INSERT ON carico_core.bpm_partita TO carico_app;

-- Registro: solo aggiunte
GRANT INSERT ON carico_core.registro TO carico_app;

-- Numeratori (identity) delle tabelle in cui l'applicazione inserisce
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA carico_core TO carico_app;

COMMIT;
