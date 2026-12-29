package it.eone.carico.web.avvio;

import it.eone.carico.ui.web.AvvioWebCarico;
import it.eone.carico.ui.web.ConfigurazioneWeb;
import jakarta.servlet.ServletContext;

import javax.sql.DataSource;

/**
 * Avvio della webapp standard (registrato in web.xml). Tutto il lavoro comune lo fa {@link AvvioWebCarico};
 * qui solo il nome (file {@code C:\eone\carico\carico-web.properties}, variabili {@code CARICO_WEB_*}) e
 * l'assemblaggio con le scelte neutre di {@link ModuloCaricoStandard}.
 */
public class AvvioCaricoWeb extends AvvioWebCarico {

    @Override
    protected String nome() {
        return "carico-web";
    }

    @Override
    protected Servizi assembla(ConfigurazioneWeb config, DataSource dataSource, ServletContext ctx) {
        ModuloCaricoStandard m = new ModuloCaricoStandard(config, dataSource, System::getenv);
        // imballi dall'anagrafica comune (S20): qui compaiono anche le pagine per mantenerla
        it.eone.carico.ui.CaricoUi.installaImballi(new it.eone.carico.ui.CaricoUi.Imballi(m.imballi(), m::gruppoMerci));
        ctx.log("Anagrafica imballi comune (eone_anagrafiche): attiva, pagina Imballi nel menu");
        return new Servizi(m.cruscotto(), m.viaggi(), m.operazioni());
    }
}
