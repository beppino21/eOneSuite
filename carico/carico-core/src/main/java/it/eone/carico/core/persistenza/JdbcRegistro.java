package it.eone.carico.core.persistenza;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Objects;

/** Registro su PostgreSQL. Una riga per operazione, in una transazione propria. */
public class JdbcRegistro implements Registro {

    private final DataSource dataSource;

    public JdbcRegistro(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public void annota(String societa, Long idViaggio, Long idBpm, String operazione, String dettaglio,
                       String utente, Origine origine) {
        String sql = """
                INSERT INTO carico_core.registro (societa, id_viaggio, id_bpm, operazione, dettaglio, utente, origine)
                VALUES (?,?,?,?,?,?,?)""";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setObject(2, idViaggio, Types.BIGINT);
            ps.setObject(3, idBpm, Types.BIGINT);
            ps.setString(4, taglia(operazione, 40));
            ps.setString(5, dettaglio);
            ps.setString(6, taglia(utente, 40));
            ps.setString(7, origine.name());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new PersistenzaException("Scrittura del registro fallita (" + operazione + ")", e);
        }
    }

    private static String taglia(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
