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
import it.eone.carico.core.stampe.DocumentiCarico.RichiestaTrasporto;
import it.eone.carico.core.stampe.DocumentiCarico.TappaTrasporto;
import it.eone.carico.ui.Formati;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.format.DateTimeFormatter;

/**
 * Richiesta di trasporto al vettore in PDF (15/12): A4 verticale, carta intestata come il buono, senza prezzi. Cosa
 * caricare, dove e quando, con le tappe nell'ordine del Viaggio. La revisione sta nel titolo e nel piede: una
 * revisione nuova sostituisce le precedenti. La spedisce l'ufficio spedizioni (mail, fax...).
 */
public final class RichiestaTrasportoPdf {

    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATA_ORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private static final float MARGINE = 36f;
    private static final float MARGINE_ALTO = 96f;
    private static final float MARGINE_BASSO = 48f;
    private static final Color LINEA = new Color(0xCF, 0xD8, 0xDC);

    private final CartaIntestata carta;
    private final Color colore;
    private final Font fTitolo, fRevisione, fEtichetta, fValore, fTesto, fDestinatario, fIndirizzo, fFascia,
            fCella, fCellaBold, fNota, fAzienda, fPiede;

    public RichiestaTrasportoPdf(CartaIntestata carta) {
        this.carta = carta;
        this.colore = carta.colore();
        fTitolo = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 17, Color.BLACK);
        fRevisione = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 12, colore);
        fEtichetta = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
        fValore = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.BLACK);
        fTesto = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, Color.BLACK);
        fDestinatario = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, Color.BLACK);
        fIndirizzo = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, Color.DARK_GRAY);
        fFascia = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.WHITE);
        fCella = FontFactory.getFont(FontFactory.HELVETICA, 9.5f, Color.BLACK);
        fCellaBold = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, Color.BLACK);
        fNota = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 8, Color.DARK_GRAY);
        fAzienda = FontFactory.getFont(FontFactory.HELVETICA, 7, Color.DARK_GRAY);
        fPiede = FontFactory.getFont(FontFactory.HELVETICA, 6, Color.GRAY);
    }

    public byte[] crea(RichiestaTrasporto r) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, MARGINE, MARGINE, MARGINE_ALTO, MARGINE_BASSO);
        PdfWriter w = PdfWriter.getInstance(doc, out);
        w.setPageEvent(new Cornice(r));
        doc.addTitle("Richiesta di trasporto - Viaggio " + r.idViaggio() + " rev. " + r.revisione());
        doc.open();
        doc.add(titolo(r));
        doc.add(destinatario(r));
        doc.add(testo(r));
        doc.add(carico(r));
        doc.add(tappe(r));
        if (r.note() != null && !r.note().isBlank()) {
            doc.add(note(r.note()));
        }
        doc.add(firma());
        doc.close();
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ blocchi

    private PdfPTable titolo(RichiestaTrasporto r) {
        PdfPTable t = new PdfPTable(new float[] {3, 2});
        t.setWidthPercentage(100);
        t.addCell(senzaBordo(new Phrase("Richiesta di trasporto", fTitolo), Element.ALIGN_LEFT));
        t.addCell(senzaBordo(new Phrase("Viaggio " + r.idViaggio() + " – rev. " + r.revisione(), fRevisione),
                Element.ALIGN_RIGHT));
        t.setSpacingAfter(10);
        return t;
    }

    /** "Spett.le" vettore a sinistra, data e revisione a destra. */
    private PdfPTable destinatario(RichiestaTrasporto r) {
        PdfPTable t = new PdfPTable(new float[] {3, 2});
        t.setWidthPercentage(100);
        Phrase sx = new Phrase();
        sx.add(new Chunk("Spett.le\n", fEtichetta));
        sx.add(new Chunk(r.nomeVettore() + "\n", fValore));
        if (!r.indirizzoVettore().isBlank()) sx.add(new Chunk(r.indirizzoVettore() + "\n", fIndirizzo));
        sx.add(new Chunk("Codice fornitore " + r.vettore(), fIndirizzo));
        t.addCell(senzaBordo(sx, Element.ALIGN_LEFT));
        Phrase dx = new Phrase();
        dx.add(new Chunk("Emessa il\n", fEtichetta));
        dx.add(new Chunk(DATA_ORA.format(r.emessaIl()) + "\n", fValore));
        if (r.revisione() > 1) {
            dx.add(new Chunk("Sostituisce le revisioni precedenti", fNota));
        }
        PdfPCell c = senzaBordo(dx, Element.ALIGN_RIGHT);
        c.setVerticalAlignment(Element.ALIGN_TOP);
        t.addCell(c);
        t.setSpacingAfter(12);
        return t;
    }

    private PdfPTable testo(RichiestaTrasporto r) {
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        t.addCell(senzaBordo(new Phrase(String.join("\n", carta.testoRichiesta()), fTesto), Element.ALIGN_LEFT));
        t.setSpacingAfter(10);
        return t;
    }

    private PdfPTable carico(RichiestaTrasporto r) {
        PdfPTable t = new PdfPTable(new float[] {6.2f, 2f, 2.2f, 3.2f});
        t.setWidthPercentage(100);
        fascia(t, "CARICO", 4);
        campo(t, "Luogo di carico", carta.luogoCarico().isEmpty() ? "" : String.join("\n", carta.luogoCarico()));
        campo(t, "Data di carico", r.dataCarico() == null ? "da concordare" : DATA.format(r.dataCarico()));
        campo(t, "Finestra di carico", r.finestraCarico().isBlank() ? "da concordare" : r.finestraCarico());
        campo(t, "Mezzo richiesto", r.mezzo().isBlank() ? "da concordare" : r.mezzo());
        t.setSpacingAfter(12);
        return t;
    }

    private PdfPTable tappe(RichiestaTrasporto r) {
        PdfPTable t = new PdfPTable(new float[] {0.6f, 6.4f, 2.4f, 1.2f, 1.8f});
        t.setWidthPercentage(100);
        t.setHeaderRows(2);
        fascia(t, r.tappe().size() == 1 ? "CONSEGNA" : "CONSEGNE – nell'ordine delle tappe", 5);
        for (String h : new String[] {"N.", "Destinatario", "Consegna richiesta", "Pallet",
                r.pesoSoloNetto() ? "Kg stimati*" : "Kg lordi stimati"}) {
            PdfPCell c = cella(h, fEtichetta, h.equals("N.") || h.equals("Destinatario") ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT);
            c.setBackgroundColor(new Color(0xEC, 0xEF, 0xF1));
            t.addCell(c);
        }
        for (TappaTrasporto tp : r.tappe()) {
            t.addCell(cella(String.valueOf(tp.numero()), fCellaBold, Element.ALIGN_LEFT));
            Phrase d = new Phrase();
            d.add(new Chunk(tp.nome(), fDestinatario));
            if (!tp.indirizzo().isBlank()) d.add(new Chunk("\n" + tp.indirizzo(), fIndirizzo));
            PdfPCell cd = new PdfPCell(d);
            bordo(cd);
            t.addCell(cd);
            t.addCell(cella(consegna(tp), fCella, Element.ALIGN_RIGHT));
            t.addCell(cella(String.valueOf(tp.pallet()), fCella, Element.ALIGN_RIGHT));
            t.addCell(cella(Formati.kg(tp.kg()), fCella, Element.ALIGN_RIGHT));
        }
        PdfPCell tot = cella("Totale", fCellaBold, Element.ALIGN_RIGHT);
        tot.setColspan(3);
        t.addCell(tot);
        t.addCell(cella(String.valueOf(r.pallet()), fCellaBold, Element.ALIGN_RIGHT));
        t.addCell(cella(Formati.kg(r.kg()), fCellaBold, Element.ALIGN_RIGHT));
        if (r.pesoSoloNetto()) {
            PdfPCell n = new PdfPCell(new Phrase("* Per alcune righe manca il peso lordo stimato: il peso indicato e'"
                    + " in parte netto.", fNota));
            n.setColspan(5);
            n.setBorder(Rectangle.NO_BORDER);
            n.setPaddingTop(4);
            t.addCell(n);
        }
        t.setSpacingAfter(12);
        return t;
    }

    private static String consegna(TappaTrasporto tp) {
        if (tp.consegnaDal() == null) return "da confermare";
        if (tp.consegnaAl() == null || tp.consegnaAl().equals(tp.consegnaDal())) return DATA.format(tp.consegnaDal());
        return "dal " + DATA.format(tp.consegnaDal()) + "\nal " + DATA.format(tp.consegnaAl());
    }

    private PdfPTable note(String note) {
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        fascia(t, "NOTE", 1);
        PdfPCell c = new PdfPCell(new Phrase(note, fTesto));
        bordo(c);
        c.setPadding(6);
        t.addCell(c);
        t.setSpacingAfter(16);
        return t;
    }

    private PdfPTable firma() {
        PdfPTable t = new PdfPTable(new float[] {3, 2});
        t.setWidthPercentage(100);
        t.setSpacingBefore(10);
        t.addCell(senzaBordo(new Phrase(" "), Element.ALIGN_LEFT));
        t.addCell(senzaBordo(new Phrase(String.join("\n", carta.firmaRichiesta()), fTesto), Element.ALIGN_CENTER));
        return t;
    }

    // ------------------------------------------------------------------ celle

    private void fascia(PdfPTable t, String testo, int colonne) {
        PdfPCell c = new PdfPCell(new Phrase(testo, fFascia));
        c.setColspan(colonne);
        c.setBackgroundColor(colore);
        c.setBorder(Rectangle.NO_BORDER);
        c.setPadding(4);
        t.addCell(c);
    }

    private void campo(PdfPTable t, String etichetta, String valore) {
        Phrase ph = new Phrase();
        ph.add(new Chunk(etichetta + "\n", fEtichetta));
        ph.add(new Chunk(valore == null || valore.isBlank() ? " " : valore, fValore));
        PdfPCell c = new PdfPCell(ph);
        bordo(c);
        c.setPaddingBottom(5);
        c.setPaddingTop(3);
        t.addCell(c);
    }

    private static PdfPCell cella(String testo, Font f, int allineamento) {
        PdfPCell c = new PdfPCell(new Phrase(testo == null ? "" : testo, f));
        c.setHorizontalAlignment(allineamento);
        bordo(c);
        return c;
    }

    private static void bordo(PdfPCell c) {
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(LINEA);
        c.setPaddingTop(4);
        c.setPaddingBottom(5);
    }

    private static PdfPCell senzaBordo(Phrase ph, int allineamento) {
        PdfPCell c = new PdfPCell(ph);
        c.setBorder(Rectangle.NO_BORDER);
        c.setHorizontalAlignment(allineamento);
        c.setVerticalAlignment(Element.ALIGN_BOTTOM);
        return c;
    }

    // ------------------------------------------------------------------ intestazione e piede di ogni pagina

    private final class Cornice extends PdfPageEventHelper {
        private final RichiestaTrasporto richiesta;
        private PdfTemplate totalePagine;
        private BaseFont bf;

        Cornice(RichiestaTrasporto richiesta) {
            this.richiesta = richiesta;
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
            float alto = pg.getTop() - 24;
            Image logo = carta.logo();
            if (logo != null) {
                logo.scaleToFit(150, 44);
                logo.setAbsolutePosition(MARGINE, alto - logo.getScaledHeight());
                try {
                    cb.addImage(logo);
                } catch (Exception ignored) {
                    // logo non stampabile: si continua senza
                }
            }
            float y = alto - 7;
            for (String riga : carta.intestazione()) {
                ColumnText.showTextAligned(cb, Element.ALIGN_RIGHT, new Phrase(riga, fAzienda), pg.getRight() - MARGINE, y, 0);
                y -= 8.5f;
            }
            cb.setColorStroke(colore);
            cb.setLineWidth(1.2f);
            cb.moveTo(MARGINE, pg.getTop() - 80);
            cb.lineTo(pg.getRight() - MARGINE, pg.getTop() - 80);
            cb.stroke();

            float yp = 32;
            for (String riga : carta.piede()) {
                ColumnText.showTextAligned(cb, Element.ALIGN_LEFT, new Phrase(riga, fPiede), MARGINE, yp, 0);
                yp -= 7;
            }
            String pagina = "Richiesta di trasporto – Viaggio " + richiesta.idViaggio() + " rev. " + richiesta.revisione()
                    + " – Pag. " + w.getPageNumber() + " di ";
            float larghezza = bf.getWidthPoint(pagina, 7.5f);
            float x = pg.getRight() - MARGINE - 14 - larghezza;
            cb.beginText();
            cb.setFontAndSize(bf, 7.5f);
            cb.setColorFill(Color.DARK_GRAY);
            cb.setTextMatrix(x, 14);
            cb.showText(pagina);
            cb.endText();
            cb.addTemplate(totalePagine, x + larghezza, 14);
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
