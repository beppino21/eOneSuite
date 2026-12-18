package it.eone.carico.ui;

import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.porte.ConnettoreSap.FiltroSchedulazioni;
import it.eone.carico.core.servizi.CruscottoService;
import it.eone.carico.core.servizi.RigaCruscotto;

import java.time.LocalDate;
import java.util.List;

/**
 * Quello che il cruscotto chiede al nucleo. In produzione e' {@link CruscottoService}
 * ({@link #di(CruscottoService)}); nei test una lista in memoria.
 */
public interface FonteCruscotto {

    List<RigaCruscotto> righe(FiltroSchedulazioni filtro);

    /** Righe con il conto delle schedulazioni in ritardo fuori dalla finestra (di base: nessuna). */
    default CruscottoService.Estrazione estrai(FiltroSchedulazioni filtro) {
        return new CruscottoService.Estrazione(righe(filtro), 0, null);
    }

    /** Come {@link #estrai(FiltroSchedulazioni)}, raccontando l'avanzamento (di base non lo racconta). */
    default CruscottoService.Estrazione estrai(FiltroSchedulazioni filtro, it.eone.carico.core.servizi.Avanzamento avanzamento) {
        return estrai(filtro);
    }

    Viaggio componiViaggio(String societa, LocalDate dataCarico, List<RigaCruscotto> scelte);

    /** Nome dei destinatari per codice (18/12); di base nessuno: si vede solo il codice. */
    default java.util.Map<String, String> nomiDestinatari(java.util.Collection<String> codici) {
        return java.util.Map.of();
    }

    static FonteCruscotto di(CruscottoService servizio) {
        return new FonteCruscotto() {
            @Override
            public List<RigaCruscotto> righe(FiltroSchedulazioni filtro) {
                return servizio.righe(filtro);
            }

            @Override
            public CruscottoService.Estrazione estrai(FiltroSchedulazioni filtro) {
                return servizio.estrai(filtro);
            }

            @Override
            public CruscottoService.Estrazione estrai(FiltroSchedulazioni filtro, it.eone.carico.core.servizi.Avanzamento avanzamento) {
                return servizio.estrai(filtro, avanzamento);
            }

            @Override
            public java.util.Map<String, String> nomiDestinatari(java.util.Collection<String> codici) {
                return servizio.nomiDestinatari(codici);
            }

            @Override
            public Viaggio componiViaggio(String societa, LocalDate dataCarico, List<RigaCruscotto> scelte) {
                return servizio.componiViaggio(societa, dataCarico, scelte);
            }
        };
    }
}
