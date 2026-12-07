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

    Viaggio componiViaggio(String societa, LocalDate dataCarico, List<RigaCruscotto> scelte);

    static FonteCruscotto di(CruscottoService servizio) {
        return new FonteCruscotto() {
            @Override
            public List<RigaCruscotto> righe(FiltroSchedulazioni filtro) {
                return servizio.righe(filtro);
            }

            @Override
            public Viaggio componiViaggio(String societa, LocalDate dataCarico, List<RigaCruscotto> scelte) {
                return servizio.componiViaggio(societa, dataCarico, scelte);
            }
        };
    }
}
