package it.eone.carico.ui.stampe;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.stampe.DocumentiCarico.ProgrammaSpedizione;
import it.eone.carico.core.stampe.DocumentiCarico.RigaBuono;
import it.eone.carico.core.stampe.DocumentiCarico.Tappa;
import it.eone.carico.core.stampe.DocumentiCarico.ViaggioInProgramma;
import it.eone.carico.ui.Formati;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Programma spedizione in PDF (17/12): A4 orizzontale, carta intestata come il buono. I Viaggi da spedire nel periodo,
 * per giorno di carico: testata del trasporto (vettore, mezzo, targa, finestra, pesi, pallet, saturazione), poi le
 * tappe con le righe (ordine, prodotto, kg, pallet, imballo, partite, copertura). Lo prepara l'ufficio spedizioni e lo
 * distribuisce.
 */
public final class ProgrammaSpedizionePdf {

    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter GIORNO = DateTimeFormatter.ofPattern("EEEE dd/MM/yyyy", Locale.ITALIAN);
    private static final DateTimeFormatter STAMPA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private static final float MARGINE = 30f;
    private static final float MARGINE_ALTO = 92f;
    private static final float MARGINE_BASSO = 44f;

    private static final Color GRIGIO_BORDO = new Color(0xCF, 0xD8, 0xDC);
    private static final Color GRIGIO_TESTATA = new Color(0xEC, 0xEF, 0xF1);
    private static final Color VERDE = new Color(0x2E, 0x7D, 0x32);
    private static final Color ARANCIO = new Color(0xE6, 0x51, 0x00);
    private static final Color ROSSO = new Color(0xB0, 0x00, 0x20);

    private static final float[] COLONNE = {78, 56, 190, 58, 36, 92, 150, 58};
    private static final String[] TESTATE = {"ODV / Pos", "Prodotto", "Descrizione", "Kg", "Pallet", "Imballo",
            "Partite (kg)", "Copertura"};

    private final CartaIntestata carta;
    private final Color colore;
    private final Font fTitolo, fPeriodo, fSottotitolo, fGiorno, fGiornoPiccolo, fViaggio, fStato, fEtichetta, fValore,
            fFascia, fFasciaPiccola, fTestata, fCella, fTotale, fNote, fVuoto, fAzienda, fPiede;

    public ProgrammaSpedizionePdf(CartaIntestata carta) {
        this.carta = carta;
        this.colore = carta.colore();
        fTitolo = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, Color.BLACK);
        fPeriodo = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14, colore);
        fSottotitolo = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, Color.DARK_GRAY);
        fGiorno = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, Color.WHITE);
        fGiornoPiccolo = FontFactory.getFont(FontFactory.HELVETICA, 9, Color.WHITE);
        fViaggio = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10.5f, Color.BLACK);
        fStato = FontFactory.getFont(FontFactory.HELVETICA, 9, new Color(0x37, 0x47, 0x4F));
        fEtichetta = FontFactory.getFont(FontFactory.HELVETICA, 7, Color.DARK_GRAY);
        fValore = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.BLACK);
        fFascia = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.BLACK);
        fFasciaPiccola = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
        fTestata = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f, Color.BLACK);
        fCella = FontFactory.getFont(FontFactory.HELVETICA, 8, Color.BLACK);
        fTotale = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, Color.BLACK);
        fNote = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 8, new Color(0x37, 0x47, 0x4F));
        fVuoto = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 11, Color.DARK_GRAY);
        fAzienda = FontFactory.getFont(FontFactory.HELVETICA, 7, Color.DARK_GRAY);
        fPiede = FontFactory.getFont(FontFactory.HELVETICA, 6, Color.GRAY);
    }

    public byte[] crea(ProgrammaSpedizione p) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), MARGINE, MARGINE, MARGINE_ALTO, MARGINE_BASSO);
        PdfWriter w = PdfWriter.getInstance(doc, out);
        w.setPageEvent(new Cornice());
        doc.addTitle("Programma spedizione " + DATA.format(p.dal()) + " - " + DATA.format(p.al()));
        doc.open();
        doc.add(titolo(p));
        if (p.viaggi().isEmpty()) {
            PdfPTable t = new PdfPTable(1);
            t.setWidthPercentage(100);
            t.setSpacingBefore(30);
            t.addCell(senzaBordo(new Phrase("Nessun Viaggio da spedire nel periodo.", fVuoto), Element.ALIGN_CENTER));
            doc.add(t);
        }
        Map<LocalDate, List<ViaggioInProgramma>> perGiorno = new LinkedHashMap<>();
        for (ViaggioInProgramma v : p.viaggi()) {
            perGiorno.computeIfAbsent(v.dati().dataCarico(), k -> new java.util.ArrayList<>()).add(v);
        }
        for (Map.Entry<LocalDate, List<ViaggioInProgramma>> g : perGiorno.entrySet()) {
            // la fascia del giorno non resta sola in fondo alla pagina: serve spazio almeno per l'inizio di un Viaggio
            if (w.getVerticalPosition(true) - MARGINE_BASSO < 170) {
                doc.newPage();
            }
            doc.add(giorno(g.getKey(), g.getValue()));
            for (ViaggioInProgramma v : g.getValue()) {
                doc.add(viaggio(v));
            }
        }
        doc.close();
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ blocchi

    private PdfPTable titolo(ProgrammaSpedizione p) {
        PdfPTable t = new PdfPTable(new float[] {3, 2});
        t.setWidthPercentage(100);
        t.addCell(senzaBordo(new Phrase("Programma spedizione", fTitolo), Element.ALIGN_LEFT));
        t.addCell(senzaBordo(new Phrase("dal " + DATA.format(p.dal()) + " al " + DATA.format(p.al()), fPeriodo),
                Element.ALIGN_RIGHT));
        int pallet = p.viaggi().stream().mapToInt(v -> v.dati().pallet()).sum();
        BigDecimal kg = p.viaggi().stream().map(v -> v.dati().quantita()).reduce(BigDecimal.ZERO, BigDecimal::add);
        String sotto = p.viaggi().size() + (p.viaggi().size() == 1 ? " Viaggio da spedire" : " Viaggi da spedire")
                + "  ·  " + Formati.kg(kg) + " kg netti  ·  " + pallet + " pallet stimati";
        PdfPCell c = senzaBordo(new Phrase(sotto, fSottotitolo), Element.ALIGN_LEFT);
        t.addCell(c);
        t.addCell(senzaBordo(new Phrase("Stampato il " + STAMPA.format(p.stampatoIl())
                + "  ·  copertura all'ultima lettura dello stock E", fSottotitolo), Element.ALIGN_RIGHT));
        t.setSpacingAfter(8);
        return t;
    }

    private PdfPTable giorno(LocalDate data, List<ViaggioInProgramma> viaggi) {
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        t.setSpacingBefore(6);
        t.setSpacingAfter(4);
        String nome = data == null ? "Senza data di carico" : maiuscola(GIORNO.format(data));
        int pallet = viaggi.stream().mapToInt(v -> v.dati().pallet()).sum();
        BigDecimal kg = viaggi.stream().map(v -> v.dati().quantita()).reduce(BigDecimal.ZERO, BigDecimal::add);
        Phrase ph = new Phrase();
        ph.add(new Chunk(nome, fGiorno));
        ph.add(new Chunk("     " + viaggi.size() + (viaggi.size() == 1 ? " Viaggio" : " Viaggi") + "  ·  "
                + Formati.kg(kg) + " kg  ·  " + pallet + " pallet", fGiornoPiccolo));
        PdfPCell c = new PdfPCell(ph);
        c.setBackgroundColor(colore);
        c.setBorderColor(colore);
        c.setPadding(5);
        t.addCell(c);
        t.setKeepTogether(true);
        return t;
    }

    private PdfPTable viaggio(ViaggioInProgramma v) {
        var b = v.dati();
        PdfPTable t = new PdfPTable(COLONNE);
        t.setWidthPercentage(100);
        t.setSpacingAfter(10);

        // riga del Viaggio: numero e stato a sinistra, finestra di carico a destra
        Phrase intestazione = new Phrase();
        intestazione.add(new Chunk("Viaggio " + b.idViaggio(), fViaggio));
        intestazione.add(new Chunk("   " + v.stato(), fStato));
        PdfPCell sx = new PdfPCell(intestazione);
        sx.setColspan(6);
        sx.setBackgroundColor(GRIGIO_TESTATA);
        sx.setBorderColor(GRIGIO_BORDO);
        sx.setPadding(4);
        t.addCell(sx);
        PdfPCell dx = new PdfPCell(new Phrase(v.finestra() == null || v.finestra().isBlank()
                ? "finestra da concordare" : "carico " + v.finestra(), fViaggio));
        dx.setColspan(2);
        dx.setHorizontalAlignment(Element.ALIGN_RIGHT);
        dx.setBackgroundColor(GRIGIO_TESTATA);
        dx.setBorderColor(GRIGIO_BORDO);
        dx.setPadding(4);
        t.addCell(dx);

        // dati del trasporto
        PdfPTable dati = new PdfPTable(8);
        dati.setWidthPercentage(100);
        campo(dati, "Vettore", b.vettore());
        campo(dati, "Vettore 2", b.vettore2());
        campo(dati, "Mezzo", v.mezzo());
        campo(dati, "Targa", b.targa());
        campo(dati, "Kg netti", Formati.kg(b.quantita()));
        campo(dati, "Lordo stimato kg", v.lordoStimatoKg() == null || v.lordoStimatoKg().signum() == 0
                ? "" : Formati.kg(v.lordoStimatoKg()));
        campo(dati, "Pallet", b.pallet() + (v.postiPallet() > 0 ? " di " + v.postiPallet() : ""));
        campo(dati, "Saturazione", saturazione(v));
        PdfPCell cd = new PdfPCell(dati);
        cd.setColspan(COLONNE.length);
        cd.setBorder(Rectangle.NO_BORDER);
        cd.setPaddingBottom(3);
        t.addCell(cd);
        if (v.note() != null && !v.note().isBlank()) {
            PdfPCell n = new PdfPCell(new Phrase("Note per il vettore: " + v.note(), fNote));
            n.setColspan(COLONNE.length);
            n.setBorder(Rectangle.NO_BORDER);
            n.setPaddingBottom(4);
            t.addCell(n);
        }
        for (String h : TESTATE) {
            PdfPCell c = new PdfPCell(new Phrase(h, fTestata));
            c.setBackgroundColor(GRIGIO_TESTATA);
            c.setBorderColor(new Color(0xB0, 0xBE, 0xC5));
            c.setPadding(3);
            t.addCell(c);
        }
        for (Tappa tp : b.tappe()) {
            tappa(t, tp, b.tappe().size());
        }
        t.setKeepTogether(b.tappe().stream().mapToInt(x -> x.righe().size()).sum() <= 10);
        return t;
    }

    private void tappa(PdfPTable t, Tappa tp, int tappe) {
        Phrase f = new Phrase();
        f.add(new Chunk("Tappa " + tp.numero() + " di " + tappe + "  ·  BPM " + tp.idBpm() + "  ·  " + tp.destinatario()
                + (vuoto(tp.nomeDestinatario()) ? "" : " – " + tp.nomeDestinatario()), fFascia));
        String sotto = (vuoto(tp.indirizzo()) ? "" : tp.indirizzo())
                + (tp.committente() != null && !tp.committente().equals(tp.destinatario())
                ? "     Committente " + tp.committente() + (vuoto(tp.nomeCommittente()) ? "" : " – " + tp.nomeCommittente())
                : "");
        if (!sotto.isBlank()) f.add(new Chunk("\n" + sotto, fFasciaPiccola));
        PdfPCell fascia = new PdfPCell(f);
        fascia.setColspan(COLONNE.length);
        fascia.setBorder(Rectangle.TOP);
        fascia.setBorderColor(colore);
        fascia.setBorderWidthTop(1f);
        fascia.setPaddingTop(4);
        fascia.setPaddingBottom(3);
        t.addCell(fascia);
        for (RigaBuono r : tp.righe()) {
            var s = r.schedulazione();
            t.addCell(cella(s.ordine() + " / " + s.posizione() + (s.diPosizione() ? "" : " / " + s.schedulazione()), fCella, Element.ALIGN_LEFT));
            t.addCell(cella(r.materiale(), fCella, Element.ALIGN_LEFT));
            t.addCell(cella(r.descrizione(), fCella, Element.ALIGN_LEFT));
            t.addCell(cella(Formati.kg(r.quantita()), fCella, Element.ALIGN_RIGHT));
            t.addCell(cella(r.pallet() > 0 ? String.valueOf(r.pallet()) : "", fCella, Element.ALIGN_RIGHT));
            t.addCell(cella(Formati.imballo(r.imballo()), fCella, Element.ALIGN_LEFT));
            t.addCell(cella(partite(r.partite()), fCella, Element.ALIGN_LEFT));
            String[] cop = copertura(r);
            Font fc = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8,
                    "coperta".equals(cop[0]) ? VERDE : "parziale".equals(cop[0]) ? ARANCIO : ROSSO);
            t.addCell(cella(cop[1], fc, Element.ALIGN_LEFT));
        }
        PdfPCell tot = new PdfPCell(new Phrase("Totale tappa " + tp.numero(), fTotale));
        tot.setColspan(3);
        tot.setHorizontalAlignment(Element.ALIGN_RIGHT);
        tot.setBorder(Rectangle.TOP);
        tot.setBorderColor(GRIGIO_BORDO);
        tot.setPadding(3);
        t.addCell(tot);
        t.addCell(cellaTotale(Formati.kg(tp.quantita())));
        t.addCell(cellaTotale(String.valueOf(tp.pallet())));
        PdfPCell vuota = new PdfPCell(new Phrase(" "));
        vuota.setColspan(3);
        vuota.setBorder(Rectangle.TOP);
        vuota.setBorderColor(GRIGIO_BORDO);
        t.addCell(vuota);
    }

    // ------------------------------------------------------------------ calcoli

    private static String saturazione(ViaggioInProgramma v) {
        if (v.portataKg() == null || v.portataKg().signum() <= 0 || v.lordoStimatoKg() == null) return "";
        BigDecimal perc = v.lordoStimatoKg().multiply(BigDecimal.valueOf(100)).divide(v.portataKg(), 1, RoundingMode.HALF_UP);
        return perc.toPlainString().replace('.', ',') + " %";
    }

    private static String partite(List<PartitaBpm> partite) {
        if (partite.isEmpty()) return "—";
        return partite.stream()
                .map(p -> p.partita() + " (" + Formati.kg(p.quantita() == null ? BigDecimal.ZERO : p.quantita()) + ")")
                .collect(Collectors.joining(", "));
    }

    /** Quantita' nelle partite in stock E rispetto a quella da spedire: coperta, parziale, scoperta. */
    static String[] copertura(RigaBuono r) {
        BigDecimal inPartite = r.partite().stream().map(p -> p.quantita() == null ? BigDecimal.ZERO : p.quantita())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (r.quantita() != null && inPartite.compareTo(r.quantita()) >= 0 && inPartite.signum() > 0) {
            return new String[] {"coperta", "Coperta"};
        }
        if (inPartite.signum() > 0) {
            return new String[] {"parziale", "Parziale " + Formati.kg(inPartite)};
        }
        return new String[] {"scoperta", "Scoperta"};
    }

    // ------------------------------------------------------------------ celle

    private void campo(PdfPTable t, String etichetta, String valore) {
        Phrase ph = new Phrase();
        ph.add(new Chunk(etichetta + "\n", fEtichetta));
        ph.add(new Chunk(valore == null || valore.isBlank() ? " " : valore, fValore));
        PdfPCell c = new PdfPCell(ph);
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(GRIGIO_BORDO);
        c.setPaddingBottom(3);
        c.setPaddingTop(2);
        t.addCell(c);
    }

    private PdfPCell cellaTotale(String testo) {
        PdfPCell c = cella(testo, fTotale, Element.ALIGN_RIGHT);
        c.setBorder(Rectangle.TOP);
        return c;
    }

    private static PdfPCell cella(String testo, Font f, int allineamento) {
        PdfPCell c = new PdfPCell(new Phrase(testo == null ? "" : testo, f));
        c.setHorizontalAlignment(allineamento);
        c.setBorder(Rectangle.NO_BORDER);
        c.setBorderColor(GRIGIO_BORDO);
        c.setPaddingTop(2.5f);
        c.setPaddingBottom(2.5f);
        return c;
    }

    private static PdfPCell senzaBordo(Phrase ph, int allineamento) {
        PdfPCell c = new PdfPCell(ph);
        c.setBorder(Rectangle.NO_BORDER);
        c.setHorizontalAlignment(allineamento);
        c.setVerticalAlignment(Element.ALIGN_BOTTOM);
        return c;
    }

    private static boolean vuoto(String s) {
        return s == null || s.isBlank();
    }

    private static String maiuscola(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ intestazione e piede di ogni pagina

    private final class Cornice extends PdfPageEventHelper {
        private PdfTemplate totalePagine;
        private BaseFont bf;

        @Override
        public void onOpenDocument(PdfWriter w, Document d) {
            totalePagine = w.getDirectContent().createTemplate(30, 10);
            try {
                bf = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, false);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void onEndPage(PdfWriter w, Document d) {
            PdfContentByte cb = w.getDirectContent();
            Rectangle pg = d.getPageSize();
            float alto = pg.getTop() - 22;
            Image logo = carta.logo();
            if (logo != null) {
                logo.scaleToFit(170, 46);
                logo.setAbsolutePosition(MARGINE, alto - logo.getScaledHeight());
                try {
                    cb.addImage(logo);
                } catch (Exception ignored) {
                    // logo non stampabile: si continua senza
                }
            }
            float y = alto - 7;
            for (String r : carta.intestazione()) {
                ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT, new Phrase(r, fAzienda), pg.getRight() - MARGINE, y, 0);
                y -= 8.5f;
            }
            cb.setColorStroke(colore);
            cb.setLineWidth(1.2f);
            cb.moveTo(MARGINE, pg.getTop() - 76);
            cb.lineTo(pg.getRight() - MARGINE, pg.getTop() - 76);
            cb.stroke();

            float yp = 30;
            for (String r : carta.piede()) {
                ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new Phrase(r, fPiede), MARGINE, yp, 0);
                yp -= 7;
            }
            String pagina = "Programma spedizione – Pag. " + w.getPageNumber() + " di ";
            float larghezza = bf.getWidthPoint(pagina, 7.5f);
            float x = pg.getRight() - MARGINE - 22 - larghezza;
            cb.beginText();
            cb.setFontAndSize(bf, 7.5f);
            cb.setColorFill(Color.DARK_GRAY);
            cb.setTextMatrix(x, 30);
            cb.showText(pagina);
            cb.endText();
            cb.addTemplate(totalePagine, x + larghezza, 30);
        }

        @Override
        public void onCloseDocument(PdfWriter w, Document d) {
            totalePagine.beginText();
            totalePagine.setFontAndSize(bf, 7.5f);
            totalePagine.setColorFill(Color.DARK_GRAY);
            totalePagine.setTextMatrix(0, 0);
            totalePagine.showText(String.valueOf(w.getPageNumber() - 1));
            totalePagine.endText();
        }
    }
}
