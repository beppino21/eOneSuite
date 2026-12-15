package it.eone.carico.ui.stampe;

import com.lowagie.text.Image;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Testi fissi e logo delle stampe del carico, letti da {@code /carico/stampe/stampe.properties} (UTF-8) e dal logo
 * indicato li'. La webapp standard ne ha una versione neutra; quella del cliente (overlay) la sostituisce con i
 * suoi testi e il suo logo: nessun dato aziendale nel codice.
 *
 * <p>Chiavi: {@code intestazione.N} e {@code piede.N} (buono), {@code etichetta.intestazione.N} (etichette),
 * {@code logo}, {@code colore} (#RRGGBB), {@code buono.firma.sinistra} e {@code buono.firma.destra} (righe separate
 * da "|"), {@code buono.controllo.N} = "testo;TIPO" con TIPO FIRMA (riga per la firma e data/ora), SINO (Si/No) o
 * TESTO.</p>
 */
public final class CartaIntestata {

    public static final String RISORSA = "/carico/stampe/stampe.properties";

    /** Una riga del riquadro dei controlli in fondo al buono. */
    public record Controllo(String testo, String tipo) {
    }

    private final Properties p = new Properties();
    private byte[] logo;

    public CartaIntestata() {
        this(RISORSA);
    }

    CartaIntestata(String risorsa) {
        try (InputStream in = CartaIntestata.class.getResourceAsStream(risorsa)) {
            if (in != null) {
                p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            // senza testi fissi le stampe escono lo stesso
        }
        String percorso = p.getProperty("logo", "").trim();
        if (!percorso.isEmpty()) {
            try (InputStream in = CartaIntestata.class.getResourceAsStream(percorso)) {
                logo = in == null ? null : in.readAllBytes();
            } catch (IOException e) {
                logo = null;
            }
        }
    }

    public List<String> intestazione() { return righe("intestazione"); }
    public List<String> piede() { return righe("piede"); }
    public List<String> intestazioneEtichetta() { return righe("etichetta.intestazione"); }

    // richiesta di trasporto (15/12)
    public List<String> luogoCarico() { return righe("richiesta.luogoCarico"); }
    public List<String> testoRichiesta() {
        List<String> r = righe("richiesta.testo");
        return r.isEmpty() ? List.of("Vi chiediamo di effettuare il trasporto indicato qui sotto.",
                "Vi preghiamo di confermare la disponibilità del mezzo e l'orario di arrivo al carico.") : r;
    }
    public List<String> firmaRichiesta() {
        List<String> f = divisa(p.getProperty("richiesta.firma", ""));
        return f.isEmpty() ? List.of("Distinti saluti", "Ufficio spedizioni") : f;
    }

    public List<String> firmaSinistra() { return divisa(p.getProperty("buono.firma.sinistra", "")); }
    public List<String> firmaDestra() { return divisa(p.getProperty("buono.firma.destra", "")); }

    public List<Controllo> controlli() {
        List<Controllo> out = new ArrayList<>();
        for (String r : righe("buono.controllo")) {
            int i = r.lastIndexOf(';');
            String tipo = i < 0 ? "TESTO" : r.substring(i + 1).trim().toUpperCase(java.util.Locale.ROOT);
            out.add(new Controllo(i < 0 ? r : r.substring(0, i).trim(), tipo));
        }
        return out;
    }

    /** Colore dei titoli e delle fasce (default grigio scuro). */
    public Color colore() {
        String c = p.getProperty("colore", "").trim();
        try {
            return c.isEmpty() ? new Color(0x37, 0x47, 0x4F) : Color.decode(c);
        } catch (NumberFormatException e) {
            return new Color(0x37, 0x47, 0x4F);
        }
    }

    /** Il logo, o null se non configurato o non leggibile. */
    public Image logo() {
        if (logo == null) return null;
        try {
            return Image.getInstance(logo);
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> righe(String prefisso) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            String v = p.getProperty(prefisso + "." + i);
            if (v != null) out.add(v);
        }
        return out;
    }

    private static List<String> divisa(String s) {
        List<String> out = new ArrayList<>();
        for (String r : s.split("\\|")) {
            if (!r.isBlank()) out.add(r.trim());
        }
        return out;
    }
}
