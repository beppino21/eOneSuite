package it.eone.carico.web.avvio;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import it.eone.carico.ui.CaricoUi;
import it.eone.carico.ui.FonteCruscotto;
import it.eone.web.AccessoOidc;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.postgresql.ds.PGSimpleDataSource;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Avvio della webapp standard (registrato in web.xml): legge la configurazione, apre il pool verso PostgreSQL,
 * assembla i servizi, li registra in {@link CaricoUi} e, se configurato, attiva il login OIDC.
 * Se qualcosa manca l'avvio si ferma con il motivo nel log di Tomcat: meglio che una pagina che non funziona.
 */
public class AvvioCaricoWeb implements ServletContextListener {

    static final String ATTR_CONFIG = ConfigurazioneCaricoWeb.class.getName();

    private HikariDataSource pool;

    @Override
    public void contextInitialized(ServletContextEvent evento) {
        ServletContext ctx = evento.getServletContext();
        try {
            ConfigurazioneCaricoWeb config = ConfigurazioneCaricoWeb.da(percorsoConfig(ctx));
            pool = pool(config);
            ModuloCaricoStandard modulo = new ModuloCaricoStandard(config, pool, System::getenv);
            CaricoUi.installa(new CaricoUi.Installazione(FonteCruscotto.di(modulo.cruscotto()), modulo.viaggi(),
                    config.societa(), config.stabilimento(), SessioneCarico::verifica));
            if (config.conOidc()) {
                AccessoOidc.crea(config.oidcIssuer(), config.oidcClient(),
                        System.getenv(ConfigurazioneCaricoWeb.ENV_OIDC_SECRET), config.appBaseUrl(), "/Outest.risc")
                        .installa(ctx);
            } else if (config.conAccessoSviluppo()) {
                ctx.log("ATTENZIONE: accesso SENZA LOGIN come '" + config.utenteSviluppo()
                        + "' (accesso.sviluppo). Solo sul PC di sviluppo.");
            }
            ctx.setAttribute(ATTR_CONFIG, config);
            ctx.log("Carico - webapp standard avviata: " + config);
        } catch (IOException e) {
            chiudiPool();
            throw new IllegalStateException("Avvio carico-web fallito, configurazione non leggibile: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            chiudiPool();
            throw new IllegalStateException("Avvio carico-web fallito: " + e.getMessage(), e);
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

    /** Driver PostgreSQL senza DriverManager (dentro Tomcat non vede i driver in WEB-INF/lib), in un pool. Come eWF. */
    private static HikariDataSource pool(ConfigurazioneCaricoWeb config) {
        String password = System.getenv(ConfigurazioneCaricoWeb.ENV_DB_PASSWORD);
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("Manca la variabile d'ambiente " + ConfigurazioneCaricoWeb.ENV_DB_PASSWORD);
        }
        PGSimpleDataSource pg = new PGSimpleDataSource();
        pg.setURL(config.dbUrl());
        pg.setUser(config.dbUtente());
        pg.setPassword(password);
        HikariConfig h = new HikariConfig();
        h.setDataSource(pg);
        h.setPoolName("carico-web");
        h.setMaximumPoolSize(config.dbPool());
        h.setMinimumIdle(1);
        return new HikariDataSource(h);
    }

    /**
     * Dove sta il file di configurazione, come per eWF (il primo che si trova):
     * proprieta' di sistema {@code -Dcarico.web.config=...}, poi {@code C:\eone\carico\carico-web.properties}
     * su Windows, {@code /opt/eone/carico/carico-web.properties} altrove. Fuori da Tomcat: sopravvive ai redeploy
     * e agli aggiornamenti di Tomcat.
     */
    static Path percorsoConfig(ServletContext ctx) {
        String p = System.getProperty("carico.web.config");
        if (p != null && !p.isBlank()) {
            return Path.of(p.trim());
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
        return windows ? Path.of("C:\\eone\\carico\\carico-web.properties")
                : Path.of("/opt/eone/carico/carico-web.properties");
    }

    /** La configurazione letta all'avvio (per la pagina principale). */
    public static ConfigurazioneCaricoWeb config(ServletContext ctx) {
        return (ConfigurazioneCaricoWeb) ctx.getAttribute(ATTR_CONFIG);
    }
}
