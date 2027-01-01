package it.eone.vendite.core.servizi;

import it.eone.connect.scheduler.Job;
import it.eone.connect.scheduler.JobContext;
import it.eone.connect.scheduler.JobResult;

import java.util.Objects;

/**
 * Job "vendite.invio-erp" dello scheduler di eone-connect (R15): esegue le richieste di invio all'ERP (S17).
 * Parametro: {@code lotto} (default 20), richieste per giro di lettura; il job continua finche' ne trova.
 * Esito: IDLE se non c'era niente; WARNING con respinte o incerte; ERROR se qualcuna e' DA_VERIFICARE.
 */
public final class InvioErpJob implements Job {

    public static final String KEY = "vendite.invio-erp";
    public static final String CODE = "VEN_INVIO_ERP";

    private final InvioErpService servizio;

    public InvioErpJob(InvioErpService servizio) {
        this.servizio = Objects.requireNonNull(servizio, "servizio");
    }

    @Override
    public JobResult run(JobContext ctx) {
        int lotto = Integer.parseInt(ctx.param("lotto", "20"));
        InvioErpService.Riepilogo tot = InvioErpService.Riepilogo.VUOTO;
        while (!ctx.stopRequested()) {
            InvioErpService.Riepilogo giro = servizio.elabora(lotto);
            tot = tot.piu(giro);
            if (giro.elaborate() < lotto) break;
        }
        if (tot.elaborate() == 0) return JobResult.idle();
        JobResult r = tot.daVerificare() + tot.prezzoDiverso() > 0
                ? JobResult.error(tot.daVerificare() + " richieste da verificare nell'ERP, " + tot.prezzoDiverso()
                        + " ordini con netto diverso dalla suite")
                : tot.respinte() + tot.incerte() > 0
                ? JobResult.warning(tot.respinte() + " respinte, " + tot.incerte() + " incerte (si ritenta)")
                : JobResult.ok(null);
        return r.with("inviate", tot.inviate()).with("respinte", tot.respinte()).with("incerte", tot.incerte())
                .with("daVerificare", tot.daVerificare()).with("prezzoDiverso", tot.prezzoDiverso());
    }
}
