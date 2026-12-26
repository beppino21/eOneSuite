-- carico: permessi dell'utente applicativo carico_app (schema 0.4).
--
-- Script UNICO e COMPLETO: si esegue come carico_owner (proprietario delle tabelle) in ogni ambiente,
-- dopo l'installazione o dopo una migrazione. Si puo' rieseguire quante volte si vuole.
-- Gli schemi comuni (eone_connect, eone_org) hanno i loro permessi: qui solo carico_core.
--
-- Principio (come eWF): carico_app legge tutto, scrive solo cio' che l'applicazione scrive davvero.
-- Il REVOKE iniziale fa si' che un permesso tolto da una versione sparisca anche dai database esistenti.
-- Senza \set: si esegue anche da pgAdmin (con psql aggiungere -v ON_ERROR_STOP=1). E' tutto in una transazione.

BEGIN;

REVOKE ALL ON ALL TABLES IN SCHEMA carico_core FROM carico_app;

GRANT USAGE ON SCHEMA carico_core TO carico_app;

-- Lettura: tutto
GRANT SELECT ON ALL TABLES IN SCHEMA carico_core TO carico_app;

-- Viaggi: si creano, si aggiornano e si chiudono con lo stato. Si cancellano solo per annullare un Viaggio
-- ancora in composizione (dal 7/12; il servizio lo vieta negli altri stati): BPM, righe, partite e colli cadono
-- in cascata. Societa' e data di creazione non cambiano dopo l'inserimento.
GRANT INSERT, DELETE ON carico_core.viaggio TO carico_app;
GRANT UPDATE (data_carico, vettore, vettore2, mezzo, mezzo_portata_kg, mezzo_posti_pallet,
              targa, targa_rimorchio, container, sigilli, peso_vgm_kg, stato, conduzione, modificato_il,
              fo_numero, fo_uuid, fo_esito, fo_nota,
              ora_carico, ore_finestra, note_trasporto, rt_revisione, rt_emessa_il, rt_impronta, paese_targa)
    ON carico_core.viaggio TO carico_app;

-- BPM: il salvataggio del Viaggio toglie quelli rimossi. Societa' e Viaggio di appartenenza non cambiano.
GRANT INSERT, DELETE ON carico_core.bpm TO carico_app;
-- Consegna e uscita merci si annotano alla spedizione (0.2).
GRANT UPDATE (committente, destinatario, stato_composizione, stato_preparazione, nota1, nota2,
              consegna, uscita_merci, sequenza)
    ON carico_core.bpm TO carico_app;

-- Righe e colli: il salvataggio li riscrive (cancella e reinserisce), non li modifica.
-- Le partite si cancellano in cascata con la riga: basta l'inserimento.
GRANT INSERT, DELETE ON carico_core.bpm_riga, carico_core.collo TO carico_app;
GRANT INSERT ON carico_core.bpm_partita, carico_core.bpm_riga_imballo TO carico_app;

-- Imballo di eccezione per schedulazione (0.3): si riscrive (cancella e reinserisce) a ogni modifica.
GRANT INSERT, DELETE ON carico_core.imballo_eccezione TO carico_app;

-- Anagrafica mezzi (0.3): gestita dall'applicazione.
GRANT INSERT, DELETE ON carico_core.mezzo TO carico_app;
GRANT UPDATE (descrizione, portata_kg, posti_pallet, volume_m3, mezzo_tm, attivo, modificato_il)
    ON carico_core.mezzo TO carico_app;

-- Vettori (0.4): fornitori di SAP abilitati dall'applicazione.
GRANT INSERT, DELETE ON carico_core.vettore TO carico_app;
GRANT UPDATE (nome, nota, attivo, ora_carico, ore_finestra, modificato_il) ON carico_core.vettore TO carico_app;

-- Registro: solo aggiunte
GRANT INSERT ON carico_core.registro TO carico_app;

-- Numeratori (identity) delle tabelle in cui l'applicazione inserisce
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA carico_core TO carico_app;

COMMIT;
