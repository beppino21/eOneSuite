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
        return leggi("SELECT fornitore, nome, nota, attivo FROM carico_core.vettore WHERE societa = ? ORDER BY fornitore",
                societa, null);
    }

    @Override
    public Optional<AnagraficaVettore> trova(String societa, String fornitore) {
        return leggi("SELECT fornitore, nome, nota, attivo FROM carico_core.vettore WHERE societa = ? AND fornitore = ?",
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
                    out.add(new AnagraficaVettore(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)));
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
                INSERT INTO carico_core.vettore (societa, fornitore, nome, nota, attivo) VALUES (?,?,?,?,?)
                ON CONFLICT (societa, fornitore) DO UPDATE SET nome = EXCLUDED.nome, nota = EXCLUDED.nota,
                    attivo = EXCLUDED.attivo, modificato_il = now()""";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setString(2, v.fornitore());
            ps.setString(3, v.nome());
            ps.setString(4, v.nota());
            ps.setBoolean(5, v.attivo());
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
