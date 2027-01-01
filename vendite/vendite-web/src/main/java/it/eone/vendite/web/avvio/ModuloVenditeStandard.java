package it.eone.vendite.web.avvio;

import it.eone.anagrafiche.imballi.ImballiService;
import it.eone.anagrafiche.imballi.JdbcImballi;
import it.eone.connector.s4public.S4System;
import it.eone.vendite.connector.fake.MaterialiFinti;
import it.eone.vendite.connector.fake.OrdiniVenditaFinto;
import it.eone.vendite.connector.s4public.ConfigurazioneS4Vendite;
import it.eone.vendite.connector.s4public.OrdiniVenditaS4Public;
import it.eone.vendite.core.persistenza.ArchivioVendite;
import it.eone.vendite.core.persistenza.JdbcArchivioVendite;
import it.eone.vendite.core.porte.Materiali;
import it.eone.vendite.core.porte.OrdiniVendita;
import it.eone.vendite.core.servizi.CarrelloService;
import it.eone.vendite.core.servizi.InvioErpService;
import it.eone.vendite.core.standard.ConfezioniDaAnagrafica;
import it.eone.vendite.core.standard.ListiniInMemoria;
import it.eone.vendite.core.standard.PassiListino;
import it.eone.vendite.ui.web.ConfigurazioneWebVendite;
import it.eone.vendite.ui.web.DatiProvvisori;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Assemblaggio della webapp standard: gli stessi servizi che usera' ogni installazione, con le scelte neutre.
 *
 * <ul>
 *   <li>ERP: {@code erp=finto} (in memoria: gli ordini "creati" si perdono al riavvio, l'archivio della suite no)
 *       oppure {@code erp=s4} (S/4 Public, credenziali {@code EONE_S4_<sap.sistema>_*}, chiavi {@code vendite.s4.*});</li>
 *   <li>confezioni: dall'anagrafica imballi comune ({@code eone_anagrafiche}, S20);</li>
 *   <li>materiali e listini: <b>provvisori</b> dal file di configurazione ({@link DatiProvvisori}, S24); con l'ERP
 *       finto e senza dati nel file, quelli di esempio.</li>
 * </ul>
 */
public final class ModuloVenditeStandard {

    private final ArchivioVendite archivio;
    private final CarrelloService carrelli;
    private final InvioErpService invio;
    private final String erp;
    private final List<String> avvisi = new ArrayList<>();

    public ModuloVenditeStandard(ConfigurazioneWebVendite config, DataSource dataSource, Function<String, String> env) {
        Clock clock = Clock.system(ZoneId.of("Europe/Rome"));
        this.archivio = new JdbcArchivioVendite(dataSource);

        Materiali materiali = DatiProvvisori.materiali(config.proprieta()).orElse(null);
        if (materiali == null) {
            if (!config.erpFinto()) {
                throw new IllegalStateException("Con erp=s4 servono i materiali nel file (materiale.<codice>=...):"
                        + " la lettura dall'ERP non c'e' ancora");
            }
            materiali = MaterialiFinti.esempio();
            avvisi.add("Materiali di esempio: PIASTRELLA-60X60, BATTISCOPA-8X60, GRANULO-PE, CAMPIONARIO");
        }
        ListiniInMemoria listini = new ListiniInMemoria();
        if (DatiProvvisori.righeListino(config.proprieta()) > 0) {
            DatiProvvisori.listini(config.proprieta(), config.societa(), config.valuta(), listini);
            avvisi.add("Listino provvisorio dal file: " + DatiProvvisori.righeListino(config.proprieta()) + " righe");
        } else if (config.erpFinto()) {
            esempio(listini, config.societa(), config.valuta());
            avvisi.add("Listino di esempio (nessun listino.* nel file); cliente di prova CLIENTE-DEMO con due sconti");
        } else {
            avvisi.add("ATTENZIONE: nessun listino nel file (listino.prezzo.*): nessun materiale avra' un prezzo");
        }

        this.carrelli = new CarrelloService(archivio, materiali,
                new ConfezioniDaAnagrafica(new ImballiService(new JdbcImballi(dataSource))),
                PassiListino.motore(listini), clock);

        OrdiniVendita ordini;
        if (config.erpFinto()) {
            ordini = new OrdiniVenditaFinto();
            this.erp = "ERP finto";
        } else {
            S4System s4 = S4System.fromEnv(config.sapSistema(), env);
            ordini = new OrdiniVenditaS4Public(s4, ConfigurazioneS4Vendite.da(config.proprieta()));
            this.erp = "S/4 " + s4.name() + (s4.language() == null ? "" : " (" + s4.language() + ")");
        }
        this.invio = new InvioErpService(archivio, ordini, clock);
    }

    /** Listino di esempio sui materiali finti. */
    static void esempio(ListiniInMemoria l, String societa, String valuta) {
        l.prezzo(societa, "PIASTRELLA-60X60", valuta, new BigDecimal("18.50"), null, null)
                .prezzo(societa, "BATTISCOPA-8X60", valuta, new BigDecimal("6.20"), null, null)
                .prezzo(societa, "GRANULO-PE", valuta, new BigDecimal("12.50"), null, null)
                .sconto(societa, "CLIENTE-DEMO", null, "SCONTO1", new BigDecimal("10"), "Sconto cliente", null, null)
                .sconto(societa, "CLIENTE-DEMO", null, "SCONTO2", new BigDecimal("5"), "Sconto extra", null, null);
    }

    public ArchivioVendite archivio() { return archivio; }
    public CarrelloService carrelli() { return carrelli; }
    public InvioErpService invio() { return invio; }
    public String erp() { return erp; }
    public List<String> avvisi() { return List.copyOf(avvisi); }
}
