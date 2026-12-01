package it.eone.ewf.ewfserver.app;

import it.eone.ewf.service.EwfService;
import it.eone.ewf.service.sheet.DocumentSheet;
import it.eone.ewf.service.spi.DocRef;
import it.eone.ewf.service.spi.DocumentAttachments;
import it.eone.ewf.service.spi.DocumentSheets;
import it.eone.ewf.service.spi.SapGuiLink;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Smista schede, allegati e collegamento SAP GUI secondo il sistema del documento (DocRef.backend): i processi
 * nati da S/4 Public usano ewf-s4cloud, tutti gli altri il collegamento JCo (se c'e'). Senza questo, un OdA di
 * S/4 Public verrebbe cercato nel SAP on-premise con lo stesso numero.
 *
 * S/4 Public per ora: scheda OdA dall'API; allegati e collegamento SAP GUI non disponibili (i pulsanti non compaiono).
 */
final class RoutedBackends {

    private RoutedBackends() {}

    static EwfService.Backends of(EwfService.Backends base, S4 s4) {
        java.util.function.Predicate<DocRef> isS4 = d -> s4.backendCode().equals(d.backend());
        DocumentAttachments ba = base.attachments();
        DocumentSheets bs = base.sheets();
        SapGuiLink bg = base.sapGui();

        DocumentAttachments attachments = new DocumentAttachments() {
            @Override public boolean supports(DocRef d) { return !isS4.test(d) && ba != null && ba.supports(d); }
            @Override public List<Item> list(DocRef d) { return onPrem(d, ba).list(d); }
            @Override public byte[] read(DocRef d, String id) { return onPrem(d, ba).read(d, id); }
            @Override public boolean canAdd(DocRef d) { return supports(d) && ba.canAdd(d); }
            @Override public String add(DocRef d, String f, String m, byte[] c, String u, String n) { return onPrem(d, ba).add(d, f, m, c, u, n); }
            @Override public Map<DocRef, Integer> counts(Collection<DocRef> docs) {
                if (ba == null) return Map.of();
                List<DocRef> mine = docs.stream().filter(isS4.negate()).collect(Collectors.toList());
                return mine.isEmpty() ? Map.of() : ba.counts(mine);
            }
        };
        DocumentSheets sheets = new DocumentSheets() {
            @Override public List<View> views(DocRef d) {
                if (isS4.test(d)) return s4.sheets().views(d);
                return bs == null ? List.of() : bs.views(d);
            }
            @Override public DocumentSheet build(DocRef d, String view, Map<String, String> ctx) {
                return isS4.test(d) ? s4.sheets().build(d, view, ctx) : onPrem(d, bs).build(d, view, ctx);
            }
        };
        SapGuiLink sapGui = new SapGuiLink() {
            @Override public boolean supports(DocRef d) { return !isS4.test(d) && bg != null && bg.supports(d); }
            @Override public Shortcut shortcut(DocRef d, String sapUser) { return onPrem(d, bg).shortcut(d, sapUser); }
        };
        return new EwfService.Backends(attachments, sheets, sapGui);
    }

    private static <T> T onPrem(DocRef d, T impl) {
        if (impl == null) throw new IllegalStateException("Funzione non disponibile per " + d.docType() + " " + d.documentKey());
        return impl;
    }
}
