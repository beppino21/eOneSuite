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
import it.eone.carico.core.stampe.DocumentiCarico.Buono;
import it.eone.carico.core.stampe.DocumentiCarico.RigaBuono;
import it.eone.carico.core.stampe.DocumentiCarico.Tappa;
import it.eone.carico.ui.Formati;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Buono di preparazione merci in PDF (12/12): A4 orizzontale, carta intestata come il listino, un documento per
 * Viaggio con una "rottura" per tappa (BPM, destinatario) nell'ordine della sequenza. La quantita' caricata resta
 * vuota: il modulo torna compilato a mano e solo allora l'ufficio registra "Prelievo terminato".
 */
public final class BuonoPdf {

    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final float MARGINE = 30f;
    private static final float MARGINE_ALTO = 92f;
    private static final float MARGINE_BASSO = 44f;

    private final CartaIntestata carta;
    private final Color colore;
    private final Font fTitolo, fViaggio, fEtichetta, fValore, fFascia, fFasciaPiccola, fTestata, fCella, fCellaPiccola, fComposizione,
            fTotale, fAzienda, fPiede, fFirma;

    public BuonoPdf(CartaIntestata carta) {
        this.carta = carta;
        this.colore = carta.colore();
        fTitolo = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, Color.BLACK);
        fViaggio = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16, colore);
        fEtichetta = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
        fValore = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9.5f, Color.BLACK);
        fFascia = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.WHITE);
        fFasciaPiccola = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, Color.WHITE);
        fTestata = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 7.5f, Color.BLACK);
        fCella = FontFactory.getFont(FontFactory.HELVETICA, 8.5f, Color.BLACK);
        fCellaPiccola = FontFactory.getFont(FontFactory.HELVETICA, 7, Color.DARK_GRAY);
        fComposizione = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 7.5f, new Color(0x37, 0x47, 0x4F));
        fTotale = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Color.BLACK);
        fAzienda = FontFactory.getFont(FontFactory.HELVETICA, 7, Color.DARK_GRAY);
        fPiede = FontFactory.getFont(FontFactory.HELVETICA, 6, Color.GRAY);
        fFirma = FontFactory.getFont(FontFactory.HELVETICA, 8, Color.BLACK);
    }

    public byte[] crea(Buono b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4.rotate(), MARGINE, MARGINE, MARGINE_ALTO, MARGINE_BASSO);
        PdfWriter w = PdfWriter.getInstance(doc, out);
        w.setPageEvent(new Cornice(b));
        doc.addTitle("Buono preparazione merci - Viaggio " + b.idViaggio());
        doc.open();
        doc.add(titolo(b));
        doc.add(trasporto(b));
        for (Tappa t : b.tappe()) {
            doc.add(tappa(t, b.tappe().size()));
        }
        doc.add(totale(b));
        doc.add(firme());
        doc.close();
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ blocchi

    private PdfPTable titolo(Buono b) {
        PdfPTable t = new PdfPTable(new float[] {3, 2});
        t.setWidthPercentage(100);
        t.addCell(senzaBordo(new Phrase("Buono preparazione merci", fTitolo), Element.ALIGN_LEFT));
        t.addCell(senzaBordo(new Phrase("Viaggio " + b.idViaggio(), fViaggio), Element.ALIGN_RIGHT));
        t.setSpacingAfter(6);
        return t;
    }

    private PdfPTable trasporto(Buono b) {
        PdfPTable t = new PdfPTable(4);
        t.setWidthPercentage(100);
        campo(t, "Data di carico", b.dataCarico() == null ? "" : DATA.format(b.dataCarico()));
        campo(t, "Vettore", b.vettore());
        campo(t, "Vettore 2", b.vettore2());
        campo(t, "Automezzo", b.mezzo());
        campo(t, "Targa", b.targa());
        campo(t, "Targa rimorchio", b.targaRimorchio());
        campo(t, "Container", b.container());
        campo(t, "Sigillo", b.sigilli());
        campo(t, "Peso VGM", b.pesoVgmKg() == null ? "" : Formati.kg(b.pesoVgmKg()) + " kg");
        campo(t, "Tappe", String.valueOf(b.tappe().size()));
        campo(t, "Pallet stimati", String.valueOf(b.pallet()));
        campo(t, "Stampato il", DATA.format(b.stampatoIl()));
        t.setSpacingAfter(8);
        return t;
    }

    private void campo(PdfPTable t, String etichetta, String valore) {
        Phrase ph = new Phrase();
        ph.add(new Chunk(etichetta + "\n", fEtichetta));
        ph.add(new Chunk(valore == null || valore.isBlank() ? " " : valore, fValore));
        PdfPCell c = new PdfPCell(ph);
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(new Color(0xCF, 0xD8, 0xDC));
        c.setPaddingBottom(4);
        c.setPaddingTop(2);
        t.addCell(c);
    }

    private static final float[] COLONNE = {70, 52, 170, 72, 92, 34, 38, 60, 64, 28};
    private static final String[] TESTATE = {"ODV / Pos", "Prodotto", "Descrizione", "Lotto", "Imballo",
            "Colli", "Pallet", "Qtà da sped.", "Qtà caricata", "UM"};

    private PdfPTable tappa(Tappa tp, int tappe) {
        PdfPTable t = new PdfPTable(COLONNE);
        t.setWidthPercentage(100);
        t.setSpacingBefore(4);
        t.setSpacingAfter(6);
        // fascia della tappa, poi testata colonne: si ripetono entrambe se la tappa va a capo pagina
        Phrase f = new Phrase();
        f.add(new Chunk("Tappa " + tp.numero() + " di " + tappe + "  ·  BPM " + tp.idBpm() + "  ·  Destinatario merci "
                + tp.destinatario() + (tp.nomeDestinatario() == null || tp.nomeDestinatario().isBlank() ? "" : " – " + tp.nomeDestinatario()),
                fFascia));
        String sotto = (tp.indirizzo() == null || tp.indirizzo().isBlank() ? "" : tp.indirizzo())
                + (tp.committente() != null && !tp.committente().equals(tp.destinatario())
                ? "     Committente " + tp.committente() + (tp.nomeCommittente() == null || tp.nomeCommittente().isBlank() ? "" : " – " + tp.nomeCommittente())
                : "");
        if (!sotto.isBlank()) f.add(new Chunk("\n" + sotto, fFasciaPiccola));
        PdfPCell fascia = new PdfPCell(f);
        fascia.setColspan(COLONNE.length);
        fascia.setBackgroundColor(colore);
        fascia.setBorderColor(colore);
        fascia.setPadding(5);
        t.addCell(fascia);
        for (String h : TESTATE) {
            PdfPCell c = new PdfPCell(new Phrase(h, fTestata));
            c.setBackgroundColor(new Color(0xEC, 0xEF, 0xF1));
            c.setBorderColor(new Color(0xB0, 0xBE, 0xC5));
            c.setPadding(3);
            t.addCell(c);
        }
        t.setHeaderRows(2);
        for (RigaBuono r : tp.righe()) {
            righe(t, r);
        }
        PdfPCell tot = new PdfPCell(new Phrase("Totale tappa " + tp.numero() + ": " + tp.pallet() + " pallet", fTotale));
        tot.setColspan(6);
        tot.setHorizontalAlignment(Element.ALIGN_RIGHT);
        tot.setBorder(Rectangle.TOP);
        tot.setPadding(3);
        t.addCell(tot);
        t.addCell(cella(String.valueOf(tp.pallet()), fTotale, Element.ALIGN_RIGHT, Rectangle.TOP));
        t.addCell(cella(Formati.kg(tp.quantita()), fTotale, Element.ALIGN_RIGHT, Rectangle.TOP));
        PdfPCell vuota = new PdfPCell(new Phrase(" "));
        vuota.setColspan(2);
        vuota.setBorder(Rectangle.TOP);
        t.addCell(vuota);
        t.setKeepTogether(tp.righe().size() <= 12);   // una tappa corta non si spezza tra due pagine
        return t;
    }

    /** Una riga per partita (come il modulo di R/3): imballo e colli sulla prima, pallet per partita. */
    private void righe(PdfPTable t, RigaBuono r) {
        var s = r.schedulazione();
        String odv = s.ordine() + " / " + s.posizione() + (s.diPosizione() ? "" : " / " + s.schedulazione());
        List<PartitaBpm> partite = r.partite().isEmpty()
                ? List.of(new PartitaBpm("—", r.quantita(), false))
                : r.partite();
        Map<String, Integer> pallet = palletPerPartita(r);
        boolean prima = true;
        for (PartitaBpm p : partite) {
            int bordo = prima ? Rectangle.TOP : Rectangle.NO_BORDER;
            t.addCell(cella(prima ? odv : "", fCella, Element.ALIGN_LEFT, bordo));
            t.addCell(cella(prima ? r.materiale() : "", fCella, Element.ALIGN_LEFT, bordo));
            t.addCell(cella(prima ? (r.descrizione() == null ? "" : r.descrizione()) : "", fCella, Element.ALIGN_LEFT, bordo));
            t.addCell(cella(p.partita(), fCella, Element.ALIGN_LEFT, bordo));
            String imballo = prima ? Formati.imballo(r.imballo()) : "";
            t.addCell(cella(imballo, prima ? fCella : fCellaPiccola, Element.ALIGN_LEFT, bordo));
            t.addCell(cella(prima && r.colli() > 0 ? String.valueOf(r.colli()) : "", fCella, Element.ALIGN_RIGHT, bordo));
            Integer pp = pallet.get(p.partita());
            t.addCell(cella(pp == null || pp == 0 ? "" : String.valueOf(pp), fCella, Element.ALIGN_RIGHT, bordo));
            t.addCell(cella(Formati.kg(p.quantita() == null ? BigDecimal.ZERO : p.quantita()), fCella, Element.ALIGN_RIGHT, bordo));
            // da compilare a mano: casella con il bordo
            PdfPCell caricata = new PdfPCell(new Phrase(" ", fCella));
            caricata.setBorderColor(new Color(0x90, 0xA4, 0xAE));
            caricata.setMinimumHeight(16);
            t.addCell(caricata);
            t.addCell(cella(r.unitaMisura(), fCella, Element.ALIGN_LEFT, bordo));
            prima = false;
        }
        composizione(t, r);
    }

    /**
     * Imballo misto: sotto la posizione una riga per parte, cosi' il magazzino sa cosa prendere
     * ("2 × X5 da 500 = 1.000 kg", "1 × OCTA da 200 = 200 kg"). Vale per la posizione, non per la partita.
     */
    private void composizione(PdfPTable t, RigaBuono r) {
        var parti = it.eone.carico.core.stampe.ComposizioneImballo.di(r.imballo());
        for (var c : parti) {
            for (int i = 0; i < 4; i++) {
                t.addCell(cella("", fCellaPiccola, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
            }
            t.addCell(cella("» " + c.colli() + " × " + c.imballo() + " da " + Formati.kg(c.quantitaPerCollo()),
                    fComposizione, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
            t.addCell(cella(String.valueOf(c.colli()), fComposizione, Element.ALIGN_RIGHT, Rectangle.NO_BORDER));
            t.addCell(cella(c.pallet() + (c.tipoPallet() == null || c.tipoPallet().isBlank() ? "" : " " + c.tipoPallet()),
                    fComposizione, Element.ALIGN_RIGHT, Rectangle.NO_BORDER));
            t.addCell(cella(Formati.kg(c.quantita()), fComposizione, Element.ALIGN_RIGHT, Rectangle.NO_BORDER));
            t.addCell(cella("", fComposizione, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
            t.addCell(cella(r.unitaMisura(), fComposizione, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
        }
    }

    private static Map<String, Integer> palletPerPartita(RigaBuono r) {
        if (r.partite().isEmpty()) return Map.of("—", r.pallet());
        return it.eone.carico.core.stampe.Pallet.perPartita(r.partite(), Math.max(r.pallet(), 0));
    }

    private PdfPTable totale(Buono b) {
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        t.addCell(senzaBordo(new Phrase("Totale viaggio: " + b.tappe().size() + (b.tappe().size() == 1 ? " tappa, " : " tappe, ")
                + b.pallet() + " pallet stimati", fTotale), Element.ALIGN_RIGHT));
        t.setSpacingAfter(10);
        return t;
    }

    /** Firme di conformita' e riquadro dei controlli, come nel modulo di R/3 (testi dalla carta intestata). */
    private PdfPTable firme() {
        PdfPTable esterna = new PdfPTable(1);
        esterna.setWidthPercentage(100);
        esterna.setKeepTogether(true);

        List<String> sx = carta.firmaSinistra(), dx = carta.firmaDestra();
        if (!sx.isEmpty() || !dx.isEmpty()) {
            PdfPTable f = new PdfPTable(2);
            f.setWidthPercentage(100);
            f.addCell(firma(sx));
            f.addCell(firma(dx));
            PdfPCell c = new PdfPCell(f);
            c.setBorder(Rectangle.NO_BORDER);
            c.setPaddingBottom(8);
            esterna.addCell(c);
        }
        List<CartaIntestata.Controllo> controlli = carta.controlli();
        if (!controlli.isEmpty()) {
            PdfPTable k = new PdfPTable(new float[] {5, 3, 2.4f});
            k.setWidthPercentage(100);
            for (CartaIntestata.Controllo c : controlli) {
                k.addCell(cella(c.testo(), fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                switch (c.tipo()) {
                    case "FIRMA" -> {
                        k.addCell(cella("______________________________", fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                        k.addCell(cella("Data/Ora: ____________/______", fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                    }
                    case "SINO" -> {
                        k.addCell(cella("SI [  ]   /   NO [  ]", fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                        k.addCell(cella("", fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                    }
                    default -> {
                        k.addCell(cella("", fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                        k.addCell(cella("", fFirma, Element.ALIGN_LEFT, Rectangle.NO_BORDER));
                    }
                }
            }
            PdfPCell c = new PdfPCell(k);
            c.setPadding(6);
            c.setBorderColor(Color.GRAY);
            esterna.addCell(c);
        }
        return esterna;
    }

    private PdfPCell firma(List<String> righe) {
        Phrase ph = new Phrase();
        for (String r : righe) ph.add(new Chunk(r + "\n", fFirma));
        ph.add(new Chunk("\n\n______________________________________", fFirma));
        PdfPCell c = new PdfPCell(ph);
        c.setPadding(6);
        c.setBorderColor(Color.GRAY);
        return c;
    }

    private static PdfPCell cella(String testo, Font f, int allineamento, int bordo) {
        PdfPCell c = new PdfPCell(new Phrase(testo == null ? "" : testo, f));
        c.setHorizontalAlignment(allineamento);
        c.setBorder(bordo);
        c.setBorderColor(new Color(0xCF, 0xD8, 0xDC));
        c.setPaddingTop(3);
        c.setPaddingBottom(3);
        return c;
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
        private final Buono buono;
        private PdfTemplate totalePagine;
        private BaseFont bf;

        Cornice(Buono buono) {
            this.buono = buono;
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
            String pagina = "Viaggio " + buono.idViaggio() + " – Pag. " + w.getPageNumber() + " di ";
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
