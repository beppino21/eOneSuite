package it.eone.anagrafiche.imballi;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Anagrafica imballi su PostgreSQL (schema {@code eone_anagrafiche}, 0.1). */
public class JdbcImballi implements ImballiRepository {

    private static final String S = "eone_anagrafiche.";
    private static final String COLLO = "SELECT codice, descrizione, tara_kg, attivo FROM " + S + "imb_collo WHERE societa = ?";
    private static final String SUPPORTO = "SELECT codice, descrizione, tara_kg, lunghezza_cm, larghezza_cm, altezza_max_cm, attivo FROM "
            + S + "imb_supporto WHERE societa = ?";
    private static final String REGOLA = "SELECT id, cliente, materiale, gruppo_merci, collo, quantita_per_collo, supporto, "
            + "colli_per_supporto, nota, attiva FROM " + S + "imb_regola WHERE societa = ?";

    private final DataSource dataSource;

    public JdbcImballi(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    private interface Lettore<T> {
        T leggi(ResultSet rs) throws SQLException;
    }

    private <T> List<T> elenco(String sql, Lettore<T> lettore, Object... parametri) {
        List<T> out = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < parametri.length; i++) ps.setObject(i + 1, parametri[i]);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(lettore.leggi(rs));
            }
            return out;
        } catch (SQLException e) {
            throw errore(e, "Lettura dell'anagrafica imballi fallita");
        }
    }

    private static ImballiException errore(SQLException e, String testo) {
        if ("23503".equals(e.getSQLState())) {
            return new ImballiException("Usato da almeno una regola, o collo/supporto inesistente", e);
        }
        if ("23505".equals(e.getSQLState())) {
            return new ImballiException("Esiste gia' una regola per lo stesso cliente, materiale o gruppo merci", e);
        }
        return new ImballiException(testo + ": " + e.getMessage(), e);
    }

    private int esegui(String sql, Object... parametri) {
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < parametri.length; i++) {
                Object p = parametri[i];
                if (p == null) ps.setNull(i + 1, Types.NULL);
                else ps.setObject(i + 1, p);
            }
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw errore(e, "Scrittura dell'anagrafica imballi fallita");
        }
    }

    private static Integer intero(ResultSet rs, int i) throws SQLException {
        Number n = (Number) rs.getObject(i);
        return n == null ? null : n.intValue();
    }

    private static Collo collo(ResultSet rs) throws SQLException {
        return new Collo(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBoolean(4));
    }

    private static Supporto supporto(ResultSet rs) throws SQLException {
        return new Supporto(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), intero(rs, 4), intero(rs, 5),
                intero(rs, 6), rs.getBoolean(7));
    }

    private static RegolaImballo regola(ResultSet rs) throws SQLException {
        return new RegolaImballo(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getBigDecimal(6), rs.getString(7), intero(rs, 8), rs.getString(9), rs.getBoolean(10));
    }

    @Override
    public List<Collo> colli(String societa) {
        return elenco(COLLO + " ORDER BY codice", JdbcImballi::collo, societa);
    }

    @Override
    public Optional<Collo> collo(String societa, String codice) {
        return elenco(COLLO + " AND codice = ?", JdbcImballi::collo, societa, Codici.imballo(codice)).stream().findFirst();
    }

    @Override
    public void salva(String societa, Collo c) {
        esegui("INSERT INTO " + S + "imb_collo (societa, codice, descrizione, tara_kg, attivo) VALUES (?,?,?,?,?) "
                        + "ON CONFLICT (societa, codice) DO UPDATE SET descrizione = EXCLUDED.descrizione, "
                        + "tara_kg = EXCLUDED.tara_kg, attivo = EXCLUDED.attivo, modificato_il = now()",
                societa, c.codice(), c.descrizione(), c.taraKg(), c.attivo());
    }

    @Override
    public boolean eliminaCollo(String societa, String codice) {
        return esegui("DELETE FROM " + S + "imb_collo WHERE societa = ? AND codice = ?", societa, Codici.imballo(codice)) > 0;
    }

    @Override
    public List<Supporto> supporti(String societa) {
        return elenco(SUPPORTO + " ORDER BY codice", JdbcImballi::supporto, societa);
    }

    @Override
    public Optional<Supporto> supporto(String societa, String codice) {
        return elenco(SUPPORTO + " AND codice = ?", JdbcImballi::supporto, societa, Codici.imballo(codice)).stream().findFirst();
    }

    @Override
    public void salva(String societa, Supporto s) {
        esegui("INSERT INTO " + S + "imb_supporto (societa, codice, descrizione, tara_kg, lunghezza_cm, larghezza_cm, "
                        + "altezza_max_cm, attivo) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (societa, codice) DO UPDATE SET "
                        + "descrizione = EXCLUDED.descrizione, tara_kg = EXCLUDED.tara_kg, lunghezza_cm = EXCLUDED.lunghezza_cm, "
                        + "larghezza_cm = EXCLUDED.larghezza_cm, altezza_max_cm = EXCLUDED.altezza_max_cm, "
                        + "attivo = EXCLUDED.attivo, modificato_il = now()",
                societa, s.codice(), s.descrizione(), s.taraKg(), s.lunghezzaCm(), s.larghezzaCm(), s.altezzaMaxCm(),
                s.attivo());
    }

    @Override
    public boolean eliminaSupporto(String societa, String codice) {
        return esegui("DELETE FROM " + S + "imb_supporto WHERE societa = ? AND codice = ?", societa, Codici.imballo(codice)) > 0;
    }

    @Override
    public List<RegolaImballo> regole(String societa) {
        return elenco(REGOLA + " ORDER BY id", JdbcImballi::regola, societa);
    }

    @Override
    public List<RegolaImballo> candidate(String societa, String materiale, String gruppoMerci) {
        return elenco(REGOLA + " AND (materiale = ? OR gruppo_merci = ?)", JdbcImballi::regola, societa,
                Codici.norma(materiale), Codici.norma(gruppoMerci));
    }

    @Override
    public RegolaImballo salva(String societa, RegolaImballo r) {
        if (r.id() == null) {
            List<Long> id = elenco("INSERT INTO " + S + "imb_regola (societa, cliente, materiale, gruppo_merci, collo, "
                            + "quantita_per_collo, supporto, colli_per_supporto, nota, attiva) VALUES (?,?,?,?,?,?,?,?,?,?) RETURNING id",
                    rs -> rs.getLong(1), societa, r.cliente(), r.materiale(), r.gruppoMerci(), r.collo(),
                    r.quantitaPerCollo(), r.supporto(), r.colliPerSupporto(), r.nota(), r.attiva());
            return r.conId(id.get(0));
        }
        int n = esegui("UPDATE " + S + "imb_regola SET cliente = ?, materiale = ?, gruppo_merci = ?, collo = ?, "
                        + "quantita_per_collo = ?, supporto = ?, colli_per_supporto = ?, nota = ?, attiva = ?, "
                        + "modificato_il = now() WHERE societa = ? AND id = ?",
                r.cliente(), r.materiale(), r.gruppoMerci(), r.collo(), r.quantitaPerCollo(), r.supporto(),
                r.colliPerSupporto(), r.nota(), r.attiva(), societa, r.id());
        if (n == 0) throw new ImballiException("Regola " + r.id() + " non trovata");
        return r;
    }

    @Override
    public boolean eliminaRegola(String societa, long id) {
        return esegui("DELETE FROM " + S + "imb_regola WHERE societa = ? AND id = ?", societa, id) > 0;
    }
}
