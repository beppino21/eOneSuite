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
import com.lowagie.text.pdf.Barcode128;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import it.eone.carico.core.stampe.DocumentiCarico.Etichetta;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Etichette pallet in PDF (12/12), ricalcate sullo Smartform ZETICH_PALLET di R/3: A4 verticale con due etichette
 * uguali per foglio (si applicano su due facce del pallet), un foglio per pallet. Larghezza 19,4 cm; righe da 20, 18,
 * 18, 14, 40 e 20 mm; didascalie in italiano e inglese; Code 128 con l'id del BPM, come l'Id buono di R/3, letto
 * da FCS.
 */
public final class EtichettePdf {

    private static final float MM = 72f / 25.4f;
    private static final float LARGHEZZA = 194 * MM;
    private static final float SINISTRA = 8 * MM;
    private static final float[] COLONNE = {100, 94};

    private final CartaIntestata carta;
    private final Font fAzienda, fDidascalia, fCaption, fValore, fValoreGrande, fIndirizzo, fCodice;

    public EtichettePdf(CartaIntestata carta) {
        this.carta = carta;
        fAzienda = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.BLACK);
        fDidascalia = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.BLACK);
        fCaption = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 6.5f, Color.DARK_GRAY);
        fValore = FontFactory.getFont(FontFactory.HELVETICA, 15, Color.BLACK);
        fValoreGrande = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 17, Color.BLACK);
        fIndirizzo = FontFactory.getFont(FontFactory.HELVETICA, 12, Color.BLACK);
        fCodice = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
    }

    public byte[] crea(List<Etichetta> etichette) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 0, 0, 0, 0);
        PdfWriter w = PdfWriter.getInstance(doc, out);
        doc.addTitle("Etichette pallet");
        doc.open();
        PdfContentByte cb = w.getDirectContent();
        float altezzaPagina = PageSize.A4.getHeight();
        boolean primo = true;
        for (Etichetta e : etichette) {
            if (!primo) doc.newPage();
            primo = false;
            // due copie uguali: meta' superiore e meta' inferiore del foglio
            etichetta(cb, e, altezzaPagina - 8 * MM);
            etichetta(cb, e, altezzaPagina / 2 - 4 * MM);
            // segno di taglio a meta' foglio
            cb.setColorStroke(new Color(0xBD, 0xBD, 0xBD));
            cb.setLineWidth(0.3f);
            cb.setLineDash(3, 3, 0);
            cb.moveTo(4 * MM, altezzaPagina / 2);
            cb.lineTo(PageSize.A4.getWidth() - 4 * MM, altezzaPagina / 2);
            cb.stroke();
            cb.setLineDash(0);
        }
        doc.close();
        return out.toByteArray();
    }

    private void etichetta(PdfContentByte cb, Etichetta e, float alto) {
        PdfPTable t = new PdfPTable(COLONNE);
        t.setTotalWidth(LARGHEZZA);
        t.setLockedWidth(true);

        // intestazione: dati aziendali a sinistra, logo a destra (20 mm)
        Phrase az = new Phrase();
        for (String r : carta.intestazioneEtichetta()) az.add(new Chunk(r + "\n", fAzienda));
        t.addCell(cella(az, 20, Rectangle.TOP | Rectangle.RIGHT));
        Image logo = carta.logo();
        PdfPCell cl;
        if (logo != null) {
            logo.scaleToFit(80 * MM, 15 * MM);
            cl = new PdfPCell(logo, false);
        } else {
            cl = new PdfPCell(new Phrase(" "));
        }
        cl.setFixedHeight(20 * MM);
        cl.setBorder(Rectangle.TOP);
        cl.setHorizontalAlignment(Element.ALIGN_LEFT);
        cl.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cl.setPaddingLeft(4 * MM);
        t.addCell(cl);

        // tre righe da due campi (18, 18, 14 mm)
        t.addCell(campo("PRODOTTO", "PRODUCT", e.materiale(), fValoreGrande, 18, Rectangle.TOP | Rectangle.RIGHT));
        t.addCell(campo("LOTTO", "LOT", e.partita(), fValoreGrande, 18, Rectangle.TOP | Rectangle.BOTTOM));
        t.addCell(campo("DESCRIZIONE", "DESCRIPTION", e.descrizione(), fValore, 18, Rectangle.RIGHT));
        t.addCell(campo("COD.FORN.", "SUPPLIER CODE", e.codiceFornitore(), fValore, 18, Rectangle.BOTTOM));
        t.addCell(campo("VS. CODICE PRODOTTO", "YOUR PRODUCT CODE", e.codiceMaterialeCliente(), fValore, 14,
                Rectangle.RIGHT | Rectangle.BOTTOM));
        t.addCell(campo("VS. ORDINE", "YOUR ORDER", e.ordineCliente(), fValore, 14, Rectangle.BOTTOM));

        // cliente e destinazione (40 mm)
        Phrase cd = new Phrase();
        cd.add(new Chunk("CLIENTE\n", fDidascalia));
        cd.add(new Chunk("CUSTOMER\n", fCaption));
        cd.add(new Chunk(e.cliente() + "\n", fValore));
        cd.add(new Chunk("\nDESTINAZIONE\n", fDidascalia));
        cd.add(new Chunk("DESTINATION\n", fCaption));
        cd.add(new Chunk(e.nomeDestinatario() + "\n", fValore));
        cd.add(new Chunk(e.indirizzoDestinatario(), fIndirizzo));
        PdfPCell c = cella(cd, 40, Rectangle.NO_BORDER);
        c.setColspan(2);
        t.addCell(c);

        // codice a barre: id del BPM (20 mm)
        Barcode128 bc = new Barcode128();
        bc.setCode(e.codiceABarre());
        bc.setBarHeight(11 * MM);
        bc.setX(1.1f);
        bc.setFont(null);
        Image img = bc.createImageWithBarcode(cb, Color.BLACK, Color.BLACK);
        PdfPCell b = new PdfPCell(img, false);
        b.setBorder(Rectangle.NO_BORDER);
        b.setFixedHeight(20 * MM);
        b.setVerticalAlignment(Element.ALIGN_MIDDLE);
        b.setPaddingLeft(2 * MM);
        t.addCell(b);
        PdfPCell rif = cella(new Phrase("BPM " + e.idBpm() + "   ·   pallet " + e.pallet() + " di " + e.palletDellaRiga(),
                fCodice), 20, Rectangle.NO_BORDER);
        rif.setVerticalAlignment(Element.ALIGN_MIDDLE);
        rif.setHorizontalAlignment(Element.ALIGN_RIGHT);
        t.addCell(rif);

        t.writeSelectedRows(0, -1, SINISTRA, alto, cb);
    }

    private PdfPCell campo(String didascalia, String caption, String valore, Font f, float altezzaMm, int bordi) {
        Phrase ph = new Phrase();
        ph.add(new Chunk(didascalia + "\n", fDidascalia));
        ph.add(new Chunk(caption + "\n", fCaption));
        ph.add(new Chunk(valore == null ? "" : valore, f));
        return cella(ph, altezzaMm, bordi);
    }

    private static PdfPCell cella(Phrase ph, float altezzaMm, int bordi) {
        PdfPCell c = new PdfPCell(ph);
        c.setFixedHeight(altezzaMm * MM);
        c.setBorder(bordi);
        c.setBorderWidth(0.75f);
        c.setPaddingLeft(2 * MM);
        c.setPaddingTop(1.5f * MM);
        c.setNoWrap(false);
        return c;
    }
}
