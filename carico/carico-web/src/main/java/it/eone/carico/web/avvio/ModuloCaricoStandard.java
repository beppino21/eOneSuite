package it.eone.carico.web.avvio;

import it.eone.carico.connector.s4public.ConnettoreSapPe;
import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Viaggio;
import it.eone.carico.core.persistenza.JdbcRegistro;
import it.eone.carico.core.persistenza.JdbcViaggioRepository;
import it.eone.carico.core.persistenza.ViaggioRepository;
import it.eone.carico.core.porte.ConnettoreSap;
import it.eone.carico.core.porte.ConnettoreSap.SchedulazioneAperta;
import it.eone.carico.core.porte.RegoleCompatibilita;
import it.eone.carico.core.porte.RisolutoreImballi;
import it.eone.carico.core.regole.CalcoloStima;
import it.eone.carico.core.servizi.CruscottoService;
import it.eone.carico.core.servizi.GestioneViaggiService;
import it.eone.carico.core.servizi.OperazioniCaricoService;
import it.eone.carico.core.servizi.PreparazioneCaricoService;
import it.eone.carico.ui.web.ConfigurazioneWeb;
import it.eone.connector.s4public.S4System;

import javax.sql.DataSource;
import java.util.List;
import java.util.function.Function;

/**
 * Assemblaggio della webapp standard: gli stessi servizi che usera' ogni cliente, con le scelte "neutre"
 * al posto di quelle del cliente. Gemello di {@code ModuloCaricoLamplast}.
 *
 * <ul>
 *   <li>regole di compatibilita': nessun vincolo oltre a quelli del nucleo (Lamplast aggiunge le sue);</li>
 *   <li>imballi: dall'anagrafica comune della suite ({@code eone_anagrafiche}, S20), con il gruppo merci letto da
 *       SAP; senza regola la riga resta "Imballo non definito". Il nucleo non ammette ripieghi
 *       (vedi {@link RisolutoreImballi}).</li>
 * </ul>
 */
public final class ModuloCaricoStandard {

    /** Nessun vincolo del cliente. */
    static final RegoleCompatibilita SENZA_VINCOLI = new RegoleCompatibilita() {
        @Override
        public List<String> verificaRigaNelBpm(Bpm bpm, SchedulazioneAperta schedulazione) {
            return List.of();
        }

        @Override
        public List<String> verificaBpmNelViaggio(Viaggio viaggio, Bpm bpm) {
            return List.of();
        }
    };

    static final RisolutoreImballi NESSUN_IMBALLO =
            (societa, cliente, materiale) -> new EsitoImballo.Mancante("imballi non configurati nella webapp standard");

    private final it.eone.anagrafiche.imballi.ImballiService imballi;
    private final it.eone.carico.core.imballi.RisolutoreImballiStandard risolutore;

    private final CruscottoService cruscotto;
    private final GestioneViaggiService viaggi;
    private final OperazioniCaricoService operazioni;

    /** @param env lettura delle variabili d'ambiente (System::getenv in esercizio) */
    public ModuloCaricoStandard(ConfigurazioneWeb config, DataSource dataSource, Function<String, String> env) {
        S4System s4 = S4System.fromEnv(config.sapSistema(), env);
        ViaggioRepository repo = new JdbcViaggioRepository(dataSource);
        ConnettoreSap sap = new ConnettoreSapPe(s4, config.stabilimento(), config.tipiOrdine());
        this.imballi = new it.eone.anagrafiche.imballi.ImballiService(
                new it.eone.anagrafiche.imballi.JdbcImballi(dataSource));
        this.risolutore = new it.eone.carico.core.imballi.RisolutoreImballiStandard(imballi,
                config.societa(), sap::gruppiMerci);
        PreparazioneCaricoService preparazione = new PreparazioneCaricoService(repo, sap, risolutore,
                SENZA_VINCOLI, new CalcoloStima());
        this.cruscotto = new CruscottoService(repo, sap, preparazione, SENZA_VINCOLI);
        this.viaggi = new GestioneViaggiService(repo, preparazione);
        this.operazioni = new OperazioniCaricoService(repo, sap, new JdbcRegistro(dataSource),
                config.uscitaMerciAutomatica());
    }

    /** Carico manuale e spedizione dall'applicazione (la webapp standard non espone le API di FCS). */
    public OperazioniCaricoService operazioni() {
        return operazioni;
    }

    public GestioneViaggiService viaggi() {
        return viaggi;
    }

    public CruscottoService cruscotto() {
        return cruscotto;
    }

    /** Anagrafica imballi comune: per le pagine Colli, Supporti e Regole imballo (null dove il cliente ha i suoi). */
    public it.eone.anagrafiche.imballi.ImballiService imballi() {
        return imballi;
    }

    /** Gruppo merci di un materiale dall'ERP (con la memoria dell'adattatore), per "Prova la risoluzione". */
    public String gruppoMerci(String materiale) {
        return risolutore.gruppo(materiale);
    }
}
