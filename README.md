# Suite e-One

Un repository per tutta la suite: piattaforma comune e moduli.

| Cartella | Contenuto |
| --- | --- |
| `docs/` | Documenti della suite: Regole, Coda eventi, Connettore Vendite, analisi trasversali |
| `platform/` | Piattaforma comune: `eone-connect` (scheduler, coda mail, sincronizzazione, client OIDC); in seguito `eone-org`, connettori |
| `carico/` | Modulo Preparazione carico; documentazione in `carico/docs` |
| `vendite/` | Modulo Vendite standard: `vendite-core`, `vendite-connector-fake` (vedi `vendite/README.md`) |
| `ewf/` | Modulo eWF (workflow approvativo): `ewf-engine`, `ewf-service`, `ewf-sap`, `ewf-s4cloud`, `ewfserver`; documentazione in `ewf/docs` |

## Regole del repository

1. **Versioni indipendenti per area.** `platform/`, `ewf/` (e i moduli futuri) hanno ciascuna la propria versione. Il `pom.xml` alla radice è solo un aggregatore: nessun modulo eredita da lui. I rilasci si marcano per area (`platform-1.2.0`, `ewf-1.0.0`).
2. **Dipendenze solo verso il basso.** I moduli dipendono dalla piattaforma; la piattaforma non dipende da nessun modulo; un modulo non dipende da un altro modulo.
3. **Deposito del codice per cartelle.** A un cliente si consegnano la piattaforma e i moduli che ha acquistato, non l'intero repository.

## Compilare

Dalla radice: `mvn clean install`. I test su PostgreSQL partono solo con le variabili del DB di test impostate (vedi i README dei progetti).

## Documenti

I nomi dei documenti non contengono la versione: la versione sta nella riga "Stato" di ciascun documento; le versioni precedenti restano nella storia di Git.
