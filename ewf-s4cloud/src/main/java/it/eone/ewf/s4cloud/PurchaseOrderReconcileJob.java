package it.eone.ewf.s4cloud;

import it.eone.connect.scheduler.Job;
import it.eone.connect.scheduler.JobContext;
import it.eone.connect.scheduler.JobResult;
import it.eone.ewf.engine.Requests.DocumentEvent;
import it.eone.ewf.engine.Requests.DocumentEventType;
import it.eone.ewf.engine.Requests.EventResult;
import it.eone.ewf.engine.Requests.EventResult.EventStatus;
import it.eone.ewf.engine.WorkflowEngine;

import java.util.ArrayList;
import java.util.List;

/**
 * Job eone-connect "ewf.s4-po-reconcile": riconciliazione periodica tra S/4 Public ed eWF (D23).
 *
 * Il polling reagisce alle modifiche; questo job guarda invece la fotografia: tutti gli OdA in approvazione in SAP
 * (stato 03) devono avere un processo eWF aperto. Per ognuno il motore:
 * <ul>
 *   <li>processo aperto: coerente, niente da fare;</li>
 *   <li>ultimo processo concluso in eWF dopo l'ultima modifica dell'OdA: il processo va in "Processi in errore"
 *       (si e' chiuso senza la decisione in My Inbox, es. passo "decisione in SAP" mancante nella configurazione);</li>
 *   <li>nessun processo, o OdA modificato dopo l'ultimo: avvio con le regole (avvio perso, es. OdA salvato prima
 *       che esistesse la regola, o polling fermo).</li>
 * </ul>
 * Parametri: pageSize (default 100), maxPages (default 20).
 */
public final class PurchaseOrderReconcileJob implements Job {

    public static final String KEY = "ewf.s4-po-reconcile";
    public static final String CODE = "EWF_S4_PO_RECONCILE";

    private final WorkflowEngine engine;
    private final PurchaseOrderApi api;
    private final String backend;

    public PurchaseOrderReconcileJob(WorkflowEngine engine, PurchaseOrderApi api, String backend) {
        this.engine = engine;
        this.api = api;
        this.backend = backend;
    }

    @Override
    public JobResult run(JobContext ctx) {
        int pageSize = Integer.parseInt(ctx.param("pageSize", "100"));
        int maxPages = Integer.parseInt(ctx.param("maxPages", "20"));
        long seen = 0, coherent = 0, started = 0, anomalies = 0, errors = 0;
        List<String> notes = new ArrayList<>();
        for (int page = 0; page < maxPages && !ctx.stopRequested(); page++) {
            List<PurchaseOrder> pos = api.inStatus(PurchaseOrder.IN_APPROVAL, pageSize, page * pageSize);
            for (PurchaseOrder po : pos) {
                if (po.deleted()) continue;                      // ci pensa il polling (annullamento)
                seen++;
                EventResult r;
                try {
                    r = engine.onDocumentEvent(event(po, backend));
                } catch (RuntimeException e) {
                    errors++;
                    note(notes, po.number() + ": " + e.getMessage());
                    continue;
                }
                if (r.status() == EventStatus.ERROR) { errors++; note(notes, po.number() + ": " + r.message()); }
                else if (r.status() == EventStatus.WARNING) { anomalies++; note(notes, po.number() + ": " + r.message()); }
                else if (r.message() != null && r.message().contains(": coerente")) coherent++;
                else { started++; note(notes, po.number() + ": " + r.message()); }
                System.out.println("[" + CODE + "] " + po.number() + " [" + r.status() + "] " + r.message());
            }
            if (pos.size() < pageSize) break;
        }
        if (seen == 0) return JobResult.idle();
        String msg = seen + " OdA in approvazione in SAP: " + coherent + " coerenti, " + started + " avvii recuperati o valutati, "
                + anomalies + " anomalie, " + errors + " errori" + (notes.isEmpty() ? "" : ". " + String.join("; ", notes));
        JobResult r = errors > 0 ? JobResult.error(msg) : anomalies > 0 ? JobResult.warning(msg) : JobResult.ok(msg);
        return r.with("oda", seen).with("coerenti", coherent).with("avvii", started).with("anomalie", anomalies).with("errori", errors);
    }

    static DocumentEvent event(PurchaseOrder po, String backend) {
        return new DocumentEvent("R-" + po.number() + "@" + po.lastChange(), S4PurchaseOrderAdapter.DOC_TYPE, po.number(),
                backend, DocumentEventType.AWAITING_IN_SOURCE, po.createdBy(), false, po.toDocumentInfo());
    }

    private static void note(List<String> notes, String n) {
        if (notes.size() < 5) notes.add(n);
    }
}
