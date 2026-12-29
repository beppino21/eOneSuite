-- =====================================================================
-- Anagrafiche comuni della suite - permessi dei ruoli applicativi (S08, S20)
-- ---------------------------------------------------------------------
-- Come eone_owner, dopo ogni installazione o migrazione. Rieseguibile, transazione unica, REVOKE iniziale.
-- Senza \set: si esegue anche da pgAdmin (Query Tool con Auto commit attivo).
--
-- I ruoli applicativi dei moduli che usano le anagrafiche ricevono lettura e scrittura degli imballi: l'anagrafica
-- e' una sola e si mantiene dalle pagine di qualunque modulo (I5). Un ruolo che non esiste ancora si salta
-- (vendite_app arrivera' con il modulo Vendite): rieseguire lo script quando lo si crea.
-- =====================================================================

BEGIN;

DO $$
DECLARE
    r text;
BEGIN
    FOREACH r IN ARRAY ARRAY['carico_app', 'vendite_app'] LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('REVOKE ALL ON ALL TABLES IN SCHEMA eone_anagrafiche FROM %I', r);
            EXECUTE format('REVOKE ALL ON ALL SEQUENCES IN SCHEMA eone_anagrafiche FROM %I', r);
            EXECUTE format('GRANT USAGE ON SCHEMA eone_anagrafiche TO %I', r);
            EXECUTE format('GRANT SELECT ON ALL TABLES IN SCHEMA eone_anagrafiche TO %I', r);
            EXECUTE format('GRANT INSERT, DELETE ON eone_anagrafiche.imb_collo, eone_anagrafiche.imb_supporto, '
                || 'eone_anagrafiche.imb_regola TO %I', r);
            EXECUTE format('GRANT UPDATE (descrizione, tara_kg, attivo, modificato_il) ON eone_anagrafiche.imb_collo TO %I', r);
            EXECUTE format('GRANT UPDATE (descrizione, tara_kg, lunghezza_cm, larghezza_cm, altezza_max_cm, attivo, '
                || 'modificato_il) ON eone_anagrafiche.imb_supporto TO %I', r);
            EXECUTE format('GRANT UPDATE (cliente, materiale, gruppo_merci, collo, quantita_per_collo, supporto, '
                || 'colli_per_supporto, nota, attiva, modificato_il) ON eone_anagrafiche.imb_regola TO %I', r);
            EXECUTE format('GRANT USAGE ON ALL SEQUENCES IN SCHEMA eone_anagrafiche TO %I', r);
            RAISE NOTICE 'Permessi su eone_anagrafiche a %', r;
        ELSE
            RAISE NOTICE 'Ruolo % assente: saltato', r;
        END IF;
    END LOOP;
END $$;

COMMIT;
