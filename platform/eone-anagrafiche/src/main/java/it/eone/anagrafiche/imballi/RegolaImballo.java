package it.eone.anagrafiche.imballi;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Quale imballo per chi: materiale oppure gruppo merci (mai entrambi), con o senza cliente; collo con la quantita'
 * che contiene (nell'unita' di misura di vendita del materiale) e, se c'e', supporto con quanti colli porta.
 *
 * @param id null finche' non e' salvata
 */
public record RegolaImballo(Long id, String cliente, String materiale, String gruppoMerci, String collo,
                            BigDecimal quantitaPerCollo, String supporto, Integer colliPerSupporto, String nota,
                            boolean attiva) {

    public RegolaImballo {
        cliente = Codici.norma(cliente);
        materiale = Codici.norma(materiale);
        gruppoMerci = Codici.norma(gruppoMerci);
        collo = Codici.imballo(collo);
        supporto = Codici.imballo(supporto);
        nota = nota == null || nota.isBlank() ? null : nota.trim();
        if ((materiale == null) == (gruppoMerci == null)) {
            throw new ImballiException("Una regola vale per un materiale oppure per un gruppo merci (uno dei due)");
        }
        if (collo == null) throw new ImballiException("Indicare il collo");
        Objects.requireNonNull(quantitaPerCollo, "quantitaPerCollo");
        if (quantitaPerCollo.signum() <= 0) throw new ImballiException("La quantita' per collo deve essere maggiore di zero");
        if ((supporto == null) != (colliPerSupporto == null)) {
            throw new ImballiException("Supporto e colli per supporto vanno indicati insieme (o nessuno dei due: colli sfusi)");
        }
        if (colliPerSupporto != null && colliPerSupporto <= 0) {
            throw new ImballiException("I colli per supporto devono essere maggiori di zero");
        }
        if (nota != null && nota.length() > 120) throw new ImballiException("Nota troppo lunga (al massimo 120 caratteri)");
    }

    public Livello livello() {
        if (materiale != null) return cliente != null ? Livello.CLIENTE_MATERIALE : Livello.MATERIALE;
        return cliente != null ? Livello.CLIENTE_GRUPPO : Livello.GRUPPO;
    }

    /** Senza supporto: colli spediti sfusi. */
    public boolean sfusa() {
        return supporto == null;
    }

    public RegolaImballo conId(long nuovo) {
        return new RegolaImballo(nuovo, cliente, materiale, gruppoMerci, collo, quantitaPerCollo, supporto,
                colliPerSupporto, nota, attiva);
    }

    /** Stesso "chi" (cliente, materiale, gruppo merci): due regole cosi' non possono convivere. */
    public boolean stessoChi(RegolaImballo o) {
        return Objects.equals(cliente, o.cliente) && Objects.equals(materiale, o.materiale)
                && Objects.equals(gruppoMerci, o.gruppoMerci);
    }
}
