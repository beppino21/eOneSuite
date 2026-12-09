package it.eone.carico.wms;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.TransizioneNonAmmessa;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.Registro;
import it.eone.carico.core.servizi.OperazioniCaricoService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * API REST JSON per il magazzino RFID (FCS). Montare su {@code /api/carico/*} via web.xml.
 *
 * <pre>
 * GET  /viaggi                    Viaggi caricabili (stati 4 e 5)
 * GET  /viaggi/{id}               dettaglio Viaggio
 * POST /viaggi/{id}/inizio        stato 4 -> 5
 * POST /viaggi/{id}/colli         registra un pallet caricato  {idCollo, idBpm, riga, partita, quantita, pesoLordoKg, caricatoIl}
 * PUT  /viaggi/{id}/camion        targa, rimorchio, container, sigilli, VGM
 * POST /viaggi/{id}/chiusura      stato 5 -> 6
 * POST /viaggi/{id}/spedizione    stato 6 -> 7: consegne in SAP -> {consegne:[...], avvisi:[...], viaggio:{...}}
 *                                 (uscita merci solo se configurata automatica, altrimenti la registra l'ufficio)
 * </pre>
 *
 * <p>Viaggi in carico manuale (conduzione MANUALE, presi in mano dall'ufficio quando FCS non e' disponibile):
 * non compaiono nell'elenco e ogni scrittura risponde 409. Errori di SAP alla spedizione: 502, con il messaggio
 * che dice cosa controllare; la spedizione si puo' ripetere e riparte dal BPM non finito.</p>
 *
 * <p>Autenticazione: header {@code X-Api-Key} confrontato con la variabile d'ambiente indicata dall'init-param
 * {@code apiKeyEnv} (default {@value #ENV_API_KEY}): la chiave non sta mai in web.xml, WAR o Git (R16).
 * Il servizio si prende dall'attributo di contesto {@link #ATTR_SERVIZIO}, impostato all'avvio dell'applicazione.</p>
 */
public class CaricoWmsServlet extends HttpServlet {

    public static final String ATTR_SERVIZIO = "eone.carico.operazioni";
    public static final String ENV_API_KEY = "EONE_CARICO_WMS_APIKEY";

    private static final Pattern VIAGGIO = Pattern.compile("^/viaggi/(\\d+)(/(inizio|colli|camion|chiusura|spedizione))?/?$");

    private transient OperazioniCaricoService servizio;
    private transient ObjectMapper json;
    private String societa;
    private byte[] apiKey;

    @Override
    public void init() throws ServletException {
        servizio = (OperazioniCaricoService) getServletContext().getAttribute(ATTR_SERVIZIO);
        if (servizio == null) {
            throw new ServletException("Attributo " + ATTR_SERVIZIO + " mancante: avvio applicazione non eseguito");
        }
        societa = obbligatorio("societa");
        String nomeVariabile = getInitParameter("apiKeyEnv");
        if (nomeVariabile == null || nomeVariabile.isBlank()) {
            nomeVariabile = ENV_API_KEY;
        }
        String chiave = System.getenv(nomeVariabile);
        if (chiave == null || chiave.isBlank()) {
            throw new ServletException("Variabile d'ambiente " + nomeVariabile + " non impostata: API magazzino disattivate");
        }
        apiKey = chiave.getBytes(StandardCharsets.UTF_8);
        json = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    private String obbligatorio(String nome) throws ServletException {
        String v = getInitParameter(nome);
        if (v == null || v.isBlank()) {
            throw new ServletException("init-param '" + nome + "' mancante");
        }
        return v;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        esegui(req, resp, "GET");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        esegui(req, resp, "POST");
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        esegui(req, resp, "PUT");
    }

    private void esegui(HttpServletRequest req, HttpServletResponse resp, String metodo) throws IOException {
        if (!autorizzato(req)) {
            scrivi(resp, 401, Map.of("errore", "X-Api-Key non valida"));
            return;
        }
        String path = req.getPathInfo() == null ? "/" : req.getPathInfo();
        try {
            if ("GET".equals(metodo) && path.matches("^/viaggi/?$")) {
                List<VistaViaggio> lista = servizio.viaggiCaricabili(societa).stream().map(VistaViaggio::da).toList();
                scrivi(resp, 200, lista);
                return;
            }
            Matcher m = VIAGGIO.matcher(path);
            if (!m.matches()) {
                scrivi(resp, 404, Map.of("errore", "Risorsa sconosciuta: " + path));
                return;
            }
            long id = Long.parseLong(m.group(1));
            String azione = m.group(3);
            if ("POST".equals(metodo) && "spedizione".equals(azione)) {
                // consegne in SAP + uscita merci; ripetibile se SAP si ferma a meta' (riprende dal BPM non finito)
                OperazioniCaricoService.EsitoSpedizione esito = servizio.spedisci(societa, id,
                        OperazioniCaricoService.UTENTE_FCS, Registro.Origine.WMS);
                scrivi(resp, 200, Map.of("consegne", esito.consegne(), "avvisi", esito.avvisi(),
                        "viaggio", VistaViaggio.da(servizio.dettaglio(societa, id))));
                return;
            }
            Viaggio v = switch (metodo + " " + (azione == null ? "" : azione)) {
                case "GET " -> servizio.dettaglio(societa, id);
                case "POST inizio" -> servizio.iniziaCarico(societa, id);
                case "POST colli" -> servizio.registraCollo(societa, id, json.readValue(req.getReader(), Collo.class));
                case "PUT camion" -> servizio.registraDatiCamion(societa, id,
                        json.readValue(req.getReader(), DatiCamion.class));
                case "POST chiusura" -> servizio.chiudiCamion(societa, id);
                default -> null;
            };
            if (v == null) {
                scrivi(resp, 405, Map.of("errore", metodo + " non ammesso su " + path));
            } else {
                scrivi(resp, 200, VistaViaggio.da(v));
            }
        } catch (TransizioneNonAmmessa e) {
            scrivi(resp, 409, Map.of("errore", e.getMessage()));
        } catch (IllegalArgumentException | NullPointerException | com.fasterxml.jackson.core.JacksonException e) {
            scrivi(resp, 400, Map.of("errore", "Richiesta non valida: " + e.getMessage()));
        } catch (IllegalStateException e) {
            // errore SAP alla spedizione (consegna rifiutata, esito incerto): il messaggio dice cosa controllare
            log("Errore SAP " + metodo + " " + path, e);
            scrivi(resp, 502, Map.of("errore", e.getMessage()));
        } catch (RuntimeException e) {
            log("Errore API carico " + metodo + " " + path, e);
            scrivi(resp, 500, Map.of("errore", "Errore interno: " + e.getMessage()));
        }
    }

    private boolean autorizzato(HttpServletRequest req) {
        String k = req.getHeader("X-Api-Key");
        return k != null && MessageDigest.isEqual(apiKey, k.getBytes(StandardCharsets.UTF_8));
    }

    private void scrivi(HttpServletResponse resp, int stato, Object corpo) throws IOException {
        resp.setStatus(stato);
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        json.writeValue(resp.getWriter(), corpo);
    }
}
