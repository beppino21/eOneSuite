-- =====================================================================================================================
-- Carico: azzeramento dei dati di lavoro (23/12, passaggio alla gestione per posizione d'ordine)
--
-- Da eseguire UNA volta, da pgAdmin come carico_owner, sul database del carico del tenant di TEST, prima di avviare la
-- versione che lavora per posizione. Le righe dei Viaggi salvate finora puntano alle schedulazioni (645/10/1, ...),
-- la nuova versione alle posizioni (645/10, schedulazione '0' nel database): senza azzeramento il cruscotto non
-- riconoscerebbe come "in coda" le posizioni gia' nei Viaggi e gli imballi di eccezione non verrebbero ritrovati.
--
-- Si svuotano: Viaggi, BPM, righe, partite, imballi delle righe, colli, registro, imballi di eccezione.
-- Restano:     mezzi, vettori, configurazione dello schema, tutto lo schema eone_connect (scheduler, sync, mail).
-- In SAP non si tocca niente: consegne e ordini di trasporto gia' creati restano dove sono.
--
-- Nessuna modifica di schema: resta la 0.8.
-- =====================================================================================================================

BEGIN;

TRUNCATE TABLE
    carico_core.collo,
    carico_core.bpm_riga_imballo,
    carico_core.bpm_partita,
    carico_core.bpm_riga,
    carico_core.bpm,
    carico_core.registro,
    carico_core.viaggio,
    carico_core.imballo_eccezione
RESTART IDENTITY;

-- Numerazione dei Viaggi (23/12): RESTART IDENTITY riporta il primo Viaggio a 1. Per partire da una base, togliere
-- il commento e mettere base + 1 (base 850 -> primo Viaggio 851). Il numero del Viaggio e' la chiave della tabella,
-- lo stesso per pagine, stampe e API del magazzino; il valore deve stare sopra i Viaggi presenti (qui sono zero).
-- ALTER TABLE carico_core.viaggio ALTER COLUMN id_viaggio RESTART WITH 851;

COMMIT;

-- Controllo: tutte a zero
SELECT 'viaggio' AS tabella, count(*) FROM carico_core.viaggio
UNION ALL SELECT 'bpm', count(*) FROM carico_core.bpm
UNION ALL SELECT 'bpm_riga', count(*) FROM carico_core.bpm_riga
UNION ALL SELECT 'collo', count(*) FROM carico_core.collo
UNION ALL SELECT 'registro', count(*) FROM carico_core.registro
UNION ALL SELECT 'imballo_eccezione', count(*) FROM carico_core.imballo_eccezione
UNION ALL SELECT 'mezzo (resta)', count(*) FROM carico_core.mezzo
UNION ALL SELECT 'vettore (resta)', count(*) FROM carico_core.vettore;
