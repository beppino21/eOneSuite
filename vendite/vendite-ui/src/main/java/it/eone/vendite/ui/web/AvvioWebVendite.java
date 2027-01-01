package it.eone.vendite.ui.web;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import it.eone.connect.db.Db;
import it.eone.connect.scheduler.JobRegistry;
import it.eone.connect.scheduler.Scheduler;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.servizi.CarrelloService;
import it.eone.vendite.core.servizi.InvioErpJob;
import it.eone.vendite.core.servizi.InvioErpService;
import it.eone.vendite.ui.VenditeUi;
import it.eone.web.AccessoOidc;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Avvio di una webapp Vendite, uguale per la standard e per quelle del verticale e dei clienti (come
 * {@code AvvioWebCarico}): configurazione, pool verso PostgreSQL, servizi assemblati dalla sottoclasse, scheduler
 * con il job di invio all'ERP (S17), registrazione in {@link VenditeUi}, login OIDC se configurato. Se qualcosa manca
 * l'avvio si ferma con il motivo nel log di Tomcat.
 *
 * <p>Lo scheduler di questa webapp esegue solo i job che conosce ({@link InvioErpJob} e la pulizia dello storico):
 * gli altri job di {@code eone_connect} restano a chi li registra (eWF, carico).</p>
 */
public abstract class AvvioWebVendite implements ServletContextListener {

    private static final String ATTR_CONFIG = ConfigurazioneWebVendite.class.getName();

    /** Quello che la webapp mette a disposizione delle pagine e del job. */
    public record Servizi(CarrelloService carrelli, ArchivioVendite archivio, InvioErpService invio, String erp) {
        public Servizi {
            Objects.requireNonNull(carrelli, "carrelli");
            Objects.requireNonNull(archivio, "archivio");
            Objects.requireNonNull(invio, "invio");
        }
    }

    private HikariDataSource pool;
    private Scheduler scheduler;

    /** Nome della webapp, es. "vendite-web": file {@code C:\eone\vendite\<nome>.properties}, variabili {@code VENDITE_WEB_*}. */
    protected abstract String nome();

    /** Servizi con gli adattatori della webapp (ERP, materiali, confezioni, passi del motore prezzi). */
    protected abstract Servizi assembla(ConfigurazioneWebVendite config, DataSource dataSource, ServletContext ctx);

    @Override
    public void contextInitialized(ServletContextEvent evento) {
        ServletContext ctx = evento.getServletContext();
        try {
            Path file = percorsoConfig();
            ConfigurazioneWebVendite config = ConfigurazioneWebVendite.da(file);
            pool = pool(config);
            Servizi s = assembla(config, pool, ctx);

            JobRegistry registro = new JobRegistry().register(InvioErpJob.KEY, new InvioErpJob(s.invio()));
            scheduler = new Scheduler(new Db(pool), registro, Scheduler.Options.defaults());
            scheduler.start();
            scheduler.store().ensure(InvioErpJob.CODE, InvioErpJob.KEY, "Invio all'ERP degli ordini confermati",
                    config.invioPianificazione(), "Europe/Rome", true, Map.of("lotto", "20"));
            Scheduler sch = scheduler;
            ctx.log("Job " + InvioErpJob.CODE + " nello scheduler (" + config.invioPianificazione()
                    + " se appena creato; la pianificazione esistente non si tocca)");

            VenditeUi.installa(new VenditeUi.Installazione(s.carrelli(), s.archivio(), config.societa(),
                    config.valuta(), config.vincoloPredefinito(), s.erp(), SessioneVendite::verifica,
                    SessioneVendite::loginCollegato, () -> sch.store().runNow(InvioErpJob.CODE)));

            if (config.conOidc()) {
                AccessoOidc.crea(config.oidcIssuer(), config.oidcClient() == null ? nome() : config.oidcClient(),
                        System.getenv(envOidcSecret()), config.appBaseUrl(), "/Outest.risc").installa(ctx);
            } else if (config.conAccessoSviluppo()) {
                ctx.log("ATTENZIONE: accesso SENZA LOGIN come '" + config.utenteSviluppo()
                        + "' (accesso.sviluppo). Solo sul PC di sviluppo.");
            }
            ctx.setAttribute(ATTR_CONFIG, config);
            ctx.log(nome() + " avviata con " + file + ": " + config + ", ERP: " + s.erp());
        } catch (IOException e) {
            chiudi();
            throw new IllegalStateException("Avvio " + nome() + " fallito, configurazione non leggibile: "
                    + e.getMessage(), e);
        } catch (RuntimeException e) {
            chiudi();
            throw new IllegalStateException("Avvio " + nome() + " fallito: " + e.getMessage(), e);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent evento) {
        chiudi();
    }

    private void chiudi() {
        if (scheduler != null) {
            scheduler.stop();
            scheduler = null;
        }
        if (pool != null) {
            pool.close();
            pool = null;
        }
    }

    /** Prefisso delle variabili d'ambiente: "vendite-web" diventa "VENDITE_WEB". */
    protected String prefissoEnv() {
        return nome().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
    }

    protected String envDbPassword() {
        return prefissoEnv() + "_DB_PASSWORD";
    }

    protected String envOidcSecret() {
        return prefissoEnv() + "_OIDC_CLIENT_SECRET";
    }

    private HikariDataSource pool(ConfigurazioneWebVendite config) {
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
     * Il file di configurazione: {@code -D<nome>.config=...}, poi {@code C:\eone\vendite\<nome>.properties} su
     * Windows, {@code /opt/eone/vendite/<nome>.properties} altrove. Fuori da Tomcat: sopravvive ai redeploy.
     */
    Path percorsoConfig() {
        String p = System.getProperty(nome() + ".config");
        if (p != null && !p.isBlank()) return Path.of(p.trim());
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        return windows ? Path.of("C:\\eone\\vendite\\" + nome() + ".properties")
                : Path.of("/opt/eone/vendite/" + nome() + ".properties");
    }

    /** La configurazione letta all'avvio (per la pagina principale). */
    public static ConfigurazioneWebVendite config(ServletContext ctx) {
        return (ConfigurazioneWebVendite) ctx.getAttribute(ATTR_CONFIG);
    }
}
