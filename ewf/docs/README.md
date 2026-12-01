# Documentazione eWF

Ogni documento esiste in due forme, con lo stesso contenuto:

- **`.md`** (Markdown): da leggere direttamente su GitHub e da confrontare tra una versione e l'altra;
- **`.docx`** (Word): da distribuire o stampare.

La versione sta nella riga "Stato" di ogni documento, non nel nome del file: le versioni precedenti restano nella storia di Git.

| Documento | Contenuto |
| --- | --- |
| [Analisi funzionale](eWF_Analisi_funzionale.md) | Cosa fa eWF: concetti, regole, ciclo di vita, applicazione web, amministrazione, designer, assegnazioni e avvio, scenario OdA |
| [Architettura e base dati](eWF_Architettura_base_dati.md) | Come è costruito: moduli, tabelle una per una, permessi, motore, giro di una richiesta, collegamento a SAP, pagine, rilascio, sicurezza |
| [Dal prototipo alla produzione](eWF_Dal_prototipo_alla_produzione.md) | Cosa manca per andare in produzione, con priorità e lista di controllo; accesso da fuori rete |
| [Registro delle decisioni](eWF_Registro_decisioni.md) | Le scelte di progetto, con il motivo e le alternative scartate |
| [Identity provider e SSO](eWF_Identity_provider_e_SSO.md) | Keycloak e IdP del cliente, flusso OIDC, configurazione, problemi incontrati |
| [Lezione: Job e schedulazione](eWF_Lezione_Job_e_schedulazione.md) | Come eWF esegue i lavori in background con lo scheduler di eone-connect |
| [Processi vostri, core pulito](eWF%20–%20Processi%20vostri,%20core%20pulito.md) | Argomenti per commerciali e clienti |

Da scrivere: Guida al riuso (eTile NEXT), Guida di esercizio, Piano per il gruppo di sviluppo.

Nota: all'apertura dei `.docx` Word chiede di aggiornare i campi; rispondere sì per compilare l'indice.

I documenti della suite (Regole, Coda eventi, …) sono in [`../../docs`](../../docs/README.md).
