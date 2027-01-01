package it.eone.vendite.web.avvio;

import it.eone.vendite.ui.web.AvvioWebVendite;
import it.eone.vendite.ui.web.ConfigurazioneWebVendite;
import jakarta.servlet.ServletContext;

import javax.sql.DataSource;

/**
 * Avvio della webapp standard (registrato in web.xml). Il lavoro comune lo fa {@link AvvioWebVendite}; qui solo il
 * nome (file {@code C:\eone\vendite\vendite-web.properties}, variabili {@code VENDITE_WEB_*}) e l'assemblaggio con
 * le scelte neutre di {@link ModuloVenditeStandard}.
 */
public class AvvioVenditeWeb extends AvvioWebVendite {

    @Override
    protected String nome() {
        return "vendite-web";
    }

    @Override
    protected Servizi assembla(ConfigurazioneWebVendite config, DataSource dataSource, ServletContext ctx) {
        ModuloVenditeStandard m = new ModuloVenditeStandard(config, dataSource, System::getenv);
        m.avvisi().forEach(ctx::log);
        return new Servizi(m.carrelli(), m.archivio(), m.invio(), m.erp());
    }
}
