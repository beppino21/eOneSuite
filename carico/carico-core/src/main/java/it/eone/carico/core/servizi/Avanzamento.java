package it.eone.carico.core.servizi;

/**
 * Chi aspetta un'operazione lunga riceve qui a che punto e': un testo e una percentuale (0-100).
 * Il nucleo non sa come si mostra (la pagina CaptainCasa lo passa alla barra di avanzamento).
 */
@FunctionalInterface
public interface Avanzamento {

    void passo(String testo, int percento);

    /** Nessuno ascolta. */
    Avanzamento NESSUNO = (testo, percento) -> { };
}
