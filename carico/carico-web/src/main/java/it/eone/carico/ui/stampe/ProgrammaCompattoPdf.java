package it.eone.carico.ui.stampe;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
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
import it.eone.carico.core.stampe.DocumentiCarico.PartitaCompatta;
import it.eone.carico.core.stampe.DocumentiCarico.ProgrammaCompatto;
import it.eone.carico.core.stampe.DocumentiCarico.RigaCompatta;
import it.eone.carico.core.stampe.DocumentiCarico.ViaggioCompatto;
import it.eone.carico.ui.Formati;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;

/**
 * Programma spedizione compatto in PDF (23/12): A4 orizzontale, una tabella sola come il foglio che l'ufficio usava,
 * fino alla colonna Famiglia. Una riga per posizione d'ordine; con piu' partite, la posizione e sotto una riga per
 * partita (lotto, linea, quantita'). Le righe di un Viaggio hanno lo stesso sfondo, che si alterna tra un Viaggio e
 * il successivo (zebrato), cosi' si vede dove finisce un camion.
 */
public final class ProgrammaCompattoPdf {

    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter ORA = DateTimeFormatter.ofPattern("HH.mm");
    private static final DateTimeFormatter STAMPA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH.mm");

    private static final float MARGINE = 18f;
    private static final float MARGINE_ALTO = 46f;
    private static final float MARGINE_BASSO = 28f;

    private static final Color BORDO = new Color(0xCF, 0xD8, 0xDC);
    private static final Color TESTATA = new Color(0xEC, 0xEF, 0xF1);
    private static final Color SFONDO_PARI = Color.WHITE;

    private static final String[] TESTATE = {"Ordine", "Pos", "Comm.", "Committente", "Località", "Pr.", "Pse",
            "N. ord. acq.", "Uff.", "Materiale", "Definizione", "Quantità", "UM", "Lotto", "Linea", "Imballaggio",
            "Pallet", "Data carico", "Vettore", "Fam."};
    private static final float[] COLONNE = {44, 20, 31, 90, 68, 18, 21, 58, 20, 36, 89, 42, 18, 44, 24, 50, 28, 76,
            72, 23};
    private static final int QUANTITA = 11, LOTTO = 13, LINEA = 14;

    private final Color sfondoDispari;
    private final Font fTitolo, fSotto, fTestata, fCella, fPartita, fPiede;

    public ProgrammaCompattoPdf(CartaIntestata carta) {
        Color c = carta.colore();
        // tinta molto chiara del colore aziendale per i Viaggi alterni
        sfondoDispari = new Color(chiaro(c.getRed()), chiaro(c.getGreen()), chiaro(c.getBlue()));
        fTitolo = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, Color.BLACK);
        fSotto = FontFactory.getFont(FontFactory.HELVETICA, 8, Color.DARK_GRAY);
        fTestata = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 6.5f, Color.BLACK);
        fCella = FontFactory.getFont(FontFactory.HELVETICA, 6.5f, Color.BLACK);
        fPartita = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 6.5f, new Color(0x37, 0x47, 0x4F));
        fPiede = FontFactory.getFont(FontFactory.HELVETICA, 6.5f, Color.GRAY);
    }

    private static int chiaro(int v) {
        return 255 - (255 - v) / 6;
    }

    public byte[] crea(ProgrammaCompatto p) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), MARGINE, MARGINE, MARGINE_ALTO, MARGINE_BASSO);
        PdfWriter w = PdfWriter.getInstance(doc, out);
        w.setPageEvent(new Cornice(p));
        doc.addTitle("Programma spedizione compatto " + DATA.format(p.dal()) + " - " + DATA.format(p.al()));
        doc.open();
        PdfPTable t = new PdfPTable(COLONNE);
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        for (String h : TESTATE) {
            PdfPCell c = new PdfPCell(new Phrase(h, fTestata));
            c.setBackgroundColor(TESTATA);
            c.setBorderColor(BORDO);
            c.setPadding(2.5f);
            t.addCell(c);
        }
        if (p.viaggi().isEmpty()) {
            PdfPCell c = new PdfPCell(new Phrase("Nessun Viaggio da spedire nel periodo.", fSotto));
            c.setColspan(TESTATE.length);
            c.setBorder(Rectangle.NO_BORDER);
            c.setPadding(12);
            c.setHorizontalAlignment(Element.ALIGN_CENTER);
            t.addCell(c);
        }
        int n = 0;
        for (ViaggioCompatto v : p.viaggi()) {
            Color sfondo = n++ % 2 == 0 ? SFONDO_PARI : sfondoDispari;
            String carico = (v.dataCarico() == null ? "" : DATA.format(v.dataCarico()))
                    + (v.oraCarico() == null ? "" : " " + ORA.format(v.oraCarico()));
            for (RigaCompatta r : v.righe()) {
                riga(t, v, r, carico, sfondo);
            }
        }
        doc.add(t);
        doc.close();
        return out.toByteArray();
    }

    private void riga(PdfPTable t, ViaggioCompatto v, RigaCompatta r, String carico, Color sfondo) {
        boolean una = r.partite().size() == 1;
        PartitaCompatta p = una ? r.partite().get(0) : null;
        String[] valori = {r.ordine(), r.posizione(), r.committente(), r.nomeCommittente(), r.localita(), r.provincia(),
                r.paese(), r.ordineCliente(), r.ufficioVendite(), r.materiale(), r.descrizione(), qta(r.quantita()),
                r.unitaMisura(), una ? p.partita() : r.partite().isEmpty() ? "" : r.partite().size() + " partite",
                una ? p.linea() : "", Formati.imballo(r.imballo()), r.pallet() > 0 ? String.valueOf(r.pallet()) : "",
                carico, v.vettore(), r.famiglia()};
        for (int i = 0; i < valori.length; i++) {
            t.addCell(cella(valori[i], fCella, i == QUANTITA || i == 16 ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT,
                    sfondo, true));
        }
        if (r.partite().size() > 1) {
            for (PartitaCompatta x : r.partite()) {
                for (int i = 0; i < valori.length; i++) {
                    String testo = i == QUANTITA ? qta(x.quantita()) : i == LOTTO ? x.partita() : i == LINEA ? x.linea() : "";
                    t.addCell(cella(testo, fPartita, i == QUANTITA ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT, sfondo,
                            false));
                }
            }
        }
    }

    private static String qta(BigDecimal q) {
        return q == null ? "" : Formati.kg(q);
    }

    private static PdfPCell cella(String testo, Font f, int allineamento, Color sfondo, boolean bordoSopra) {
        PdfPCell c = new PdfPCell(new Phrase(testo == null ? "" : testo, f));
        c.setHorizontalAlignment(allineamento);
        c.setBackgroundColor(sfondo);
        c.setBorder(bordoSopra ? Rectangle.TOP : Rectangle.NO_BORDER);
        c.setBorderColor(BORDO);
        c.setBorderWidth(0.4f);
        c.setPaddingTop(1.8f);
        c.setPaddingBottom(1.8f);
        c.setPaddingLeft(2f);
        c.setPaddingRight(2f);
        c.setNoWrap(false);
        return c;
    }

    /** Titolo, periodo e data di stampa in alto, numero di pagina in basso. */
    private final class Cornice extends PdfPageEventHelper {
        private final ProgrammaCompatto p;
        private PdfTemplate totalePagine;
        private BaseFont bf;

        Cornice(ProgrammaCompatto p) {
            this.p = p;
        }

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
            float y = pg.getTop() - 26;
            ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new Phrase("Programma di spedizione", fTitolo), MARGINE, y, 0);
            ColumnText.showTextAligned(cb, Element.ALIGN_CENTER, new Phrase("dal " + DATA.format(p.dal()) + " al "
                    + DATA.format(p.al()) + "  ·  " + p.viaggi().size() + (p.viaggi().size() == 1 ? " Viaggio" : " Viaggi"),
                    fSotto), pg.getWidth() / 2, y, 0);
            ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT, new Phrase("Stampato il " + STAMPA.format(p.stampatoIl()),
                    fSotto), pg.getRight() - MARGINE, y, 0);
            String pagina = "Pag. " + w.getPageNumber() + " di ";
            float larghezza = bf.getWidthPoint(pagina, 6.5f);
            float x = pg.getRight() - MARGINE - 18 - larghezza;
            cb.beginText();
            cb.setFontAndSize(bf, 6.5f);
            cb.setColorFill(Color.GRAY);
            cb.setTextMatrix(x, 14);
            cb.showText(pagina);
            cb.endText();
            cb.addTemplate(totalePagine, x + larghezza, 14);
        }

        @Override
        public void onCloseDocument(PdfWriter w, Document d) {
            totalePagine.beginText();
            totalePagine.setFontAndSize(bf, 6.5f);
            totalePagine.setColorFill(Color.GRAY);
            totalePagine.setTextMatrix(0, 0);
            totalePagine.showText(String.valueOf(w.getPageNumber() - 1));
            totalePagine.endText();
        }
    }
}
