package it.eone.carico.ui;

import it.eone.anagrafiche.imballi.Collo;
import it.eone.anagrafiche.imballi.ImballiException;
import it.eone.anagrafiche.imballi.ImballiService;
import it.eone.anagrafiche.imballi.RegolaImballo;
import it.eone.anagrafiche.imballi.Risoluzione;
import it.eone.anagrafiche.imballi.Supporto;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Logica della pagina "Imballi" (28/12, S20), senza CaptainCasa: tre viste (regole, colli, supporti) con elenco,
 * filtro e scheda, e "Prova la risoluzione". I campi della scheda sono testo, come li scrive l'utente; la
 * validazione e i messaggi sono quelli dell'anagrafica comune.
 */
public class ImballiModello implements Serializable {

    private static final long serialVersionUID = 1L;

    public enum Vista { REGOLE, COLLI, SUPPORTI }

    private final transient ImballiService servizio;
    private final transient Function<String, String> gruppoMerci;
    private final String societa;

    private Vista vista = Vista.REGOLE;
    private String filtro = "";

    // scheda (una per vista, i campi non usati restano vuoti)
    private Long idRegola;
    private boolean nuovo = true;
    private String codice = "", descrizione = "", tara = "", lunghezza = "", larghezza = "", altezza = "";
    private boolean attivo = true;
    private String cliente = "", materiale = "", gruppo = "", collo = "", quantitaPerCollo = "", supporto = "",
            colliPerSupporto = "", nota = "";

    // prova
    private String provaCliente = "", provaMateriale = "", provaGruppo = "", esitoProva = "";

    public ImballiModello(ImballiService servizio, Function<String, String> gruppoMerci, String societa) {
        this.servizio = servizio;
        this.gruppoMerci = gruppoMerci == null ? m -> null : gruppoMerci;
        this.societa = societa;
    }

    // ------------------------------------------------------------------ elenchi

    public List<RegolaImballo> regole() {
        String f = f();
        return servizio.regole(societa).stream().filter(r -> f.isEmpty()
                || contiene(r.cliente(), f) || contiene(r.materiale(), f) || contiene(r.gruppoMerci(), f)
                || contiene(r.collo(), f) || contiene(r.supporto(), f) || contiene(r.nota(), f)).toList();
    }

    public List<Collo> colli() {
        String f = f();
        return servizio.colli(societa).stream().filter(c -> f.isEmpty() || contiene(c.codice(), f)
                || contiene(c.descrizione(), f)).toList();
    }

    public List<Supporto> supporti() {
        String f = f();
        return servizio.supporti(societa).stream().filter(s -> f.isEmpty() || contiene(s.codice(), f)
                || contiene(s.descrizione(), f)).toList();
    }

    /** Regole attive che oggi non risolvono (collo o supporto disattivati o senza tara). */
    public List<String> problemi() {
        return servizio.problemi(societa);
    }

    public List<String> codiciColli() {
        return servizio.colli(societa).stream().map(Collo::codice).toList();
    }

    public List<String> codiciSupporti() {
        return servizio.supporti(societa).stream().map(Supporto::codice).toList();
    }

    private String f() {
        return filtro == null ? "" : filtro.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean contiene(String v, String f) {
        return v != null && v.toLowerCase(Locale.ROOT).contains(f);
    }

    // ------------------------------------------------------------------ scheda

    public void nuovo() {
        nuovo = true;
        idRegola = null;
        codice = descrizione = tara = lunghezza = larghezza = altezza = "";
        cliente = materiale = gruppo = collo = quantitaPerCollo = supporto = colliPerSupporto = nota = "";
        attivo = true;
    }

    public void modifica(Collo c) {
        nuovo();
        nuovo = false;
        codice = c.codice();
        descrizione = t(c.descrizione());
        tara = num(c.taraKg());
        attivo = c.attivo();
    }

    public void modifica(Supporto s) {
        nuovo();
        nuovo = false;
        codice = s.codice();
        descrizione = t(s.descrizione());
        tara = num(s.taraKg());
        lunghezza = s.lunghezzaCm() == null ? "" : String.valueOf(s.lunghezzaCm());
        larghezza = s.larghezzaCm() == null ? "" : String.valueOf(s.larghezzaCm());
        altezza = s.altezzaMaxCm() == null ? "" : String.valueOf(s.altezzaMaxCm());
        attivo = s.attivo();
    }

    public void modifica(RegolaImballo r) {
        nuovo();
        nuovo = false;
        idRegola = r.id();
        cliente = t(r.cliente());
        materiale = t(r.materiale());
        gruppo = t(r.gruppoMerci());
        collo = r.collo();
        quantitaPerCollo = num(r.quantitaPerCollo());
        supporto = t(r.supporto());
        colliPerSupporto = r.colliPerSupporto() == null ? "" : String.valueOf(r.colliPerSupporto());
        nota = t(r.nota());
        attivo = r.attiva();
    }

    /** Salva la scheda della vista corrente; restituisce una frase per la barra di stato. */
    public String salva() {
        switch (vista) {
            case COLLI -> {
                Collo c = servizio.salva(societa, new Collo(codice, descrizione, decimale(tara, "Tara"), attivo));
                modifica(c);
                return "Collo " + c.codice() + " salvato";
            }
            case SUPPORTI -> {
                Supporto s = servizio.salva(societa, new Supporto(codice, descrizione, decimale(tara, "Tara"),
                        intero(lunghezza, "Lunghezza"), intero(larghezza, "Larghezza"), intero(altezza, "Altezza"), attivo));
                modifica(s);
                return "Supporto " + s.codice() + " salvato";
            }
            default -> {
                BigDecimal q = decimale(quantitaPerCollo, "Quantita' per collo");
                if (q == null) throw new ImballiException("Indicare la quantita' per collo");
                RegolaImballo r = servizio.salva(societa, new RegolaImballo(idRegola, cliente, materiale, gruppo, collo, q,
                        supporto, intero(colliPerSupporto, "Colli per supporto"), nota, attivo));
                modifica(r);
                return "Regola salvata (" + r.livello().testo().toLowerCase(Locale.ROOT) + ")";
            }
        }
    }

    public boolean elimina() {
        if (nuovo) return false;
        boolean fatto = switch (vista) {
            case COLLI -> servizio.eliminaCollo(societa, codice);
            case SUPPORTI -> servizio.eliminaSupporto(societa, codice);
            default -> idRegola != null && servizio.eliminaRegola(societa, idRegola);
        };
        nuovo();
        return fatto;
    }

    private static String t(String v) {
        return v == null ? "" : v;
    }

    private static String num(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    static BigDecimal decimale(String v, String campo) {
        if (v == null || v.isBlank()) return null;
        try {
            return new BigDecimal(v.trim().replace(".", "").replace(',', '.'));
        } catch (NumberFormatException e) {
            throw new ImballiException(campo + ": numero non valido (" + v + ")");
        }
    }

    static Integer intero(String v, String campo) {
        if (v == null || v.isBlank()) return null;
        try {
            return Integer.valueOf(v.trim());
        } catch (NumberFormatException e) {
            throw new ImballiException(campo + ": numero intero non valido (" + v + ")");
        }
    }

    // ------------------------------------------------------------------ prova

    /**
     * Quale regola vince per cliente e materiale, e perche'. Il gruppo merci, se non lo si scrive, si legge
     * dall'ERP.
     */
    public void prova() {
        String gr = provaGruppo == null || provaGruppo.isBlank() ? null : provaGruppo.trim();
        String letto = "";
        if (gr == null && provaMateriale != null && !provaMateriale.isBlank()) {
            try {
                gr = gruppoMerci.apply(provaMateriale.trim());
                letto = gr == null ? " (gruppo merci non trovato nell'ERP)" : " (gruppo merci " + gr + " letto dall'ERP)";
            } catch (RuntimeException e) {
                letto = " (gruppo merci non letto dall'ERP: " + e.getMessage() + ")";
            }
        }
        Risoluzione r = servizio.risolvi(societa, provaCliente, provaMateriale, gr);
        if (r instanceof Risoluzione.Mancante m) {
            esitoProva = "Nessun imballo: " + m.motivo() + letto;
            return;
        }
        Risoluzione.Trovata t = (Risoluzione.Trovata) r;
        var g = t.regola();
        StringBuilder sb = new StringBuilder("Vince la regola " + t.livello().testo().toLowerCase(Locale.ROOT) + letto + ": ")
                .append(num(g.quantitaPerCollo())).append(" per collo ").append(g.collo())
                .append(" (tara ").append(num(t.collo().taraKg())).append(" kg)");
        if (t.supporto() == null) {
            sb.append(", colli sfusi senza supporto");
        } else {
            sb.append(", ").append(g.colliPerSupporto()).append(" colli per supporto ").append(g.supporto())
                    .append(" (tara ").append(num(t.supporto().taraKg())).append(" kg)");
        }
        if (!t.scartate().isEmpty()) {
            sb.append(". Saltate perche' disattivate: ").append(t.scartate().size()).append(" regole piu' specifiche");
        }
        esitoProva = sb.toString();
    }

    // ------------------------------------------------------------------ campi

    public Vista getVista() { return vista; }
    public void setVista(Vista v) { if (v != vista) { vista = v; nuovo(); } }
    public String getFiltro() { return filtro; }
    public void setFiltro(String v) { filtro = v == null ? "" : v; }
    public boolean isNuovo() { return nuovo; }
    public String getCodice() { return codice; }
    public void setCodice(String v) { codice = v == null ? "" : v; }
    public String getDescrizione() { return descrizione; }
    public void setDescrizione(String v) { descrizione = v == null ? "" : v; }
    public String getTara() { return tara; }
    public void setTara(String v) { tara = v == null ? "" : v; }
    public String getLunghezza() { return lunghezza; }
    public void setLunghezza(String v) { lunghezza = v == null ? "" : v; }
    public String getLarghezza() { return larghezza; }
    public void setLarghezza(String v) { larghezza = v == null ? "" : v; }
    public String getAltezza() { return altezza; }
    public void setAltezza(String v) { altezza = v == null ? "" : v; }
    public boolean isAttivo() { return attivo; }
    public void setAttivo(boolean v) { attivo = v; }
    public String getCliente() { return cliente; }
    public void setCliente(String v) { cliente = v == null ? "" : v; }
    public String getMateriale() { return materiale; }
    public void setMateriale(String v) { materiale = v == null ? "" : v; }
    public String getGruppo() { return gruppo; }
    public void setGruppo(String v) { gruppo = v == null ? "" : v; }
    public String getCollo() { return collo; }
    public void setCollo(String v) { collo = v == null ? "" : v; }
    public String getQuantitaPerCollo() { return quantitaPerCollo; }
    public void setQuantitaPerCollo(String v) { quantitaPerCollo = v == null ? "" : v; }
    public String getSupporto() { return supporto; }
    public void setSupporto(String v) { supporto = v == null ? "" : v; }
    public String getColliPerSupporto() { return colliPerSupporto; }
    public void setColliPerSupporto(String v) { colliPerSupporto = v == null ? "" : v; }
    public String getNota() { return nota; }
    public void setNota(String v) { nota = v == null ? "" : v; }
    public String getProvaCliente() { return provaCliente; }
    public void setProvaCliente(String v) { provaCliente = v == null ? "" : v; }
    public String getProvaMateriale() { return provaMateriale; }
    public void setProvaMateriale(String v) { provaMateriale = v == null ? "" : v; }
    public String getProvaGruppo() { return provaGruppo; }
    public void setProvaGruppo(String v) { provaGruppo = v == null ? "" : v; }
    public String getEsitoProva() { return esitoProva; }
}
