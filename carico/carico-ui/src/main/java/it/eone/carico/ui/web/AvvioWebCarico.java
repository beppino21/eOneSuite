package it.eone.carico.ui.web;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import it.eone.carico.core.servizi.CruscottoService;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.OperazioniCaricoService;
import it.eone.carico.ui.CaricoUi;
import it.eone.carico.ui.FonteCruscotto;
import it.eone.web.AccessoOidc;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.postgresql.ds.PGSimpleDataSource;

import it.eone.carico.core.persistenza.JdbcEccezioniImballo;
import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/**
 * Avvio di una webapp del carico, uguale per la webapp standard e per quelle dei clienti: legge la configurazione,
 * apre il pool verso PostgreSQL, fa assemblare i servizi alla sottoclasse, li registra in {@link CaricoUi} e,
 * se configurato, attiva il login OIDC. Se qualcosa manca l'avvio si ferma con il motivo nel log di Tomcat.
 *
 * <p>La sottoclasse (registrata in web.xml) dice solo come si chiama la webapp e quali adattatori usa:</p>
 * <ul>
 *   <li>{@link #nome()}: es. {@code carico-web}; da qui il file {@code C:\eone\carico\<nome>.properties}
 *       (Linux {@code /opt/eone/carico/...}, oppure {@code -D<nome>.config=...}), il client OIDC predefinito
 *       e il prefisso delle variabili d'ambiente ({@code CARICO_WEB_DB_PASSWORD},
 *       {@code CARICO_WEB_OIDC_CLIENT_SECRET});</li>
 *   <li>{@link #assembla}: i servizi del nucleo con il connettore, le regole e gli imballi della webapp.</li>
 * </ul>
 * Due webapp nello stesso Tomcat hanno cosi' file e segreti distinti.
 */
public abstract class AvvioWebCarico implements ServletContextListener {

    private static final String ATTR_CONFIG = ConfigurazioneWeb.class.getName();

    /** Quello che la webapp mette a disposizione delle schermate. */
    public record Servizi(CruscottoService cruscotto, GestioneViaggiService viaggi, OperazioniCaricoService operazioni) {
        public Servizi {
            Objects.requireNonNull(cruscotto, "cruscotto");
            Objects.requireNonNull(viaggi, "viaggi");
        }

        /** Senza operazioni di carico: niente carico manuale dalle schermate. */
        public Servizi(CruscottoService cruscotto, GestioneViaggiService viaggi) {
            this(cruscotto, viaggi, null);
        }
    }

    private HikariDataSource pool;

    /** Nome della webapp, es. "carico-web" o "lamplast-carico". */
    protected abstract String nome();

    /**
     * Costruisce i servizi con gli adattatori della webapp. Il contesto serve per registrare altro
     * (es. il servizio per le API del magazzino).
     */
    protected abstract Servizi assembla(ConfigurazioneWeb config, DataSource dataSource, ServletContext ctx);

    @Override
    public void contextInitialized(ServletContextEvent evento) {
        ServletContext ctx = evento.getServletContext();
        try {
            Path file = percorsoConfig();
            ConfigurazioneWeb config = ConfigurazioneWeb.da(file);
            pool = pool(config);
            Servizi s = assembla(config, pool, ctx);
            // tabelle della suite, uguali per tutte le webapp (schema 0.3): imballi di eccezione e anagrafica mezzi
            s.viaggi().preparazione().usaEccezioni(new JdbcEccezioniImballo(pool));
            s.viaggi().usaMezzi(new it.eone.carico.core.persistenza.JdbcMezzi(pool));
            s.viaggi().usaVettori(new it.eone.carico.core.persistenza.JdbcVettori(pool));   // schema 0.4
            s.viaggi().usaCondizioniTrasporto(config.condizioniTrasporto());
            s.viaggi().usaFinestraCarico(config.oraCarico(), config.oreFinestra());
            s.viaggi().usaGiorniProgramma(config.giorniProgramma());
            s.viaggi().preparazione().usaUnitaPeso(config.unitaPeso());
            ctx.log("Unita' di misura in kg per la stima del carico: " + s.viaggi().preparazione().unitaPeso()
                    + " (" + ConfigurazioneWeb.UNITA_PESO + "); le righe in altre unita' risultano senza imballo");
            if (config.valore(ConfigurazioneWeb.FINESTRA_CARICO_VECCHIA) != null) {
                System.getLogger(AvvioWebCarico.class.getName()).log(System.Logger.Level.WARNING, ConfigurazioneWeb.FINESTRA_CARICO_VECCHIA + " non si usa piu' (17/12): "
                        + "indicare " + ConfigurazioneWeb.ORA_CARICO + " e " + ConfigurazioneWeb.ORE_FINESTRA);
            }
            CaricoUi.installa(new CaricoUi.Installazione(FonteCruscotto.di(s.cruscotto()), s.viaggi(),
                    config.societa(), config.stabilimento(), SessioneCarico::verifica,
                    s.operazioni(), config::caricoManualeAmmesso, SessioneCarico::loginCollegato,
                    config.valore(ConfigurazioneWeb.LINK_CONSEGNA), config.giorniPrima(), config.giorniDopo(),
                    config::ufficioSpedizioni));
            if (s.operazioni() != null) {
                s.operazioni().ordiniTrasporto().usaParametri(config.parametriTm());
                s.operazioni().ordiniTrasporto().usaMezzi((soc, cod) -> s.viaggi().mezzi().trova(soc, cod)
                        .map(it.eone.carico.core.modello.AnagraficaMezzo::mezzoTm));
                ctx.log("Ordine di trasporto: " + (s.operazioni().ordiniTrasporto().attivo()
                        ? "attivo, tipo " + config.parametriTm().tipo() + (config.parametriTm().responsabile() == null
                                ? ", SENZA responsabile (carico.tm.responsabile): spese di trasporto non determinate"
                                : ", responsabile " + config.parametriTm().responsabile())
                        : "non attivo (carico.tm.* incompleti)"));
                ctx.log("Carico manuale (FCS non disponibile): " + (config.valore(ConfigurazioneWeb.CARICO_MANUALE) == null
                        ? "disattivato" : "ammesso per " + config.valore(ConfigurazioneWeb.CARICO_MANUALE)));
            }
            if (config.conOidc()) {
                AccessoOidc.crea(config.oidcIssuer(), config.oidcClient() == null ? nome() : config.oidcClient(),
                        System.getenv(envOidcSecret()), config.appBaseUrl(), "/Outest.risc").installa(ctx);
            } else if (config.conAccessoSviluppo()) {
                ctx.log("ATTENZIONE: accesso SENZA LOGIN come '" + config.utenteSviluppo()
                        + "' (accesso.sviluppo). Solo sul PC di sviluppo.");
            }
            ctx.setAttribute(ATTR_CONFIG, config);
            ctx.log(nome() + " avviata con " + file + ": " + config);
        } catch (IOException e) {
            chiudiPool();
            throw new IllegalStateException("Avvio " + nome() + " fallito, configurazione non leggibile: "
                    + e.getMessage(), e);
        } catch (RuntimeException e) {
            chiudiPool();
            throw new IllegalStateException("Avvio " + nome() + " fallito: " + e.getMessage(), e);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent evento) {
        chiudiPool();
    }

    private void chiudiPool() {
        if (pool != null) {
            pool.close();
            pool = null;
        }
    }

    /** Prefisso delle variabili d'ambiente: "carico-web" diventa "CARICO_WEB". */
    protected String prefissoEnv() {
        return nome().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
    }

    protected String envDbPassword() {
        return prefissoEnv() + "_DB_PASSWORD";
    }

    protected String envOidcSecret() {
        return prefissoEnv() + "_OIDC_CLIENT_SECRET";
    }

    /** Driver PostgreSQL senza DriverManager (dentro Tomcat non vede i driver in WEB-INF/lib), in un pool. Come eWF. */
    private HikariDataSource pool(ConfigurazioneWeb config) {
        String password = System.getenv(envDbPassword());
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("Manca la variabile d'ambiente " + envDbPassword());
        }
        PGSimpleDataSource pg = new PGSimpleDataSource();
        pg.setURL(config.dbUrl());
        pg.setUser(config.dbUtente());
        pg.setPassword(password);
        HikariConfig h = new HikariConfig();
        h.setDataSource(pg);
        h.setPoolName(nome());
        h.setMaximumPoolSize(config.dbPool());
        h.setMinimumIdle(1);
        return new HikariDataSource(h);
    }

    /**
     * Il file di configurazione, come per eWF (il primo che si trova): proprieta' di sistema
     * {@code -D<nome>.config=...}, poi {@code C:\eone\carico\<nome>.properties} su Windows,
     * {@code /opt/eone/carico/<nome>.properties} altrove. Fuori da Tomcat: sopravvive ai redeploy.
     */
    Path percorsoConfig() {
        String p = System.getProperty(nome() + ".config");
        if (p != null && !p.isBlank()) {
            return Path.of(p.trim());
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        return windows ? Path.of("C:\\eone\\carico\\" + nome() + ".properties")
                : Path.of("/opt/eone/carico/" + nome() + ".properties");
    }

    /** La configurazione letta all'avvio (per la pagina principale). */
    public static ConfigurazioneWeb config(ServletContext ctx) {
        return (ConfigurazioneWeb) ctx.getAttribute(ATTR_CONFIG);
    }
}
