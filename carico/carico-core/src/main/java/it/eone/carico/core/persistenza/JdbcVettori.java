package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.AnagraficaVettore;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Vettori del carico su PostgreSQL ({@code carico_core.vettore}, schema 0.4). */
public class JdbcVettori implements VettoriRepository {

    private final DataSource dataSource;

    public JdbcVettori(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public List<AnagraficaVettore> elenco(String societa) {
        return leggi("SELECT fornitore, nome, nota, attivo, ora_carico, ore_finestra FROM carico_core.vettore WHERE societa = ? ORDER BY fornitore",
                societa, null);
    }

    @Override
    public Optional<AnagraficaVettore> trova(String societa, String fornitore) {
        return leggi("SELECT fornitore, nome, nota, attivo, ora_carico, ore_finestra FROM carico_core.vettore WHERE societa = ? AND fornitore = ?",
                societa, fornitore).stream().findFirst();
    }

    private List<AnagraficaVettore> leggi(String sql, String societa, String fornitore) {
        List<AnagraficaVettore> out = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            if (fornitore != null) {
                ps.setString(2, fornitore);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    java.sql.Time ora = rs.getTime(5);
                    Number ore = (Number) rs.getObject(6);
                    out.add(new AnagraficaVettore(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                            ora == null ? null : ora.toLocalTime(), ore == null ? null : ore.intValue()));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura dei vettori fallita", e);
        }
    }

    @Override
    public void salva(String societa, AnagraficaVettore v) {
        String sql = """
                INSERT INTO carico_core.vettore (societa, fornitore, nome, nota, attivo, ora_carico, ore_finestra)
                VALUES (?,?,?,?,?,?,?)
                ON CONFLICT (societa, fornitore) DO UPDATE SET nome = EXCLUDED.nome, nota = EXCLUDED.nota,
                    attivo = EXCLUDED.attivo, ora_carico = EXCLUDED.ora_carico, ore_finestra = EXCLUDED.ore_finestra,
                    modificato_il = now()""";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setString(2, v.fornitore());
            ps.setString(3, v.nome());
            ps.setString(4, v.nota());
            ps.setBoolean(5, v.attivo());
            if (v.oraCarico() == null) ps.setNull(6, java.sql.Types.TIME); else ps.setTime(6, java.sql.Time.valueOf(v.oraCarico()));
            if (v.oreFinestra() == null) ps.setNull(7, java.sql.Types.SMALLINT); else ps.setShort(7, v.oreFinestra().shortValue());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new PersistenzaException("Salvataggio del vettore " + v.fornitore() + " fallito", e);
        }
    }

    @Override
    public boolean elimina(String societa, String fornitore) {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM carico_core.vettore WHERE societa = ? AND fornitore = ?")) {
            ps.setString(1, societa);
            ps.setString(2, fornitore);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new PersistenzaException("Eliminazione del vettore " + fornitore + " fallita", e);
        }
    }
}
