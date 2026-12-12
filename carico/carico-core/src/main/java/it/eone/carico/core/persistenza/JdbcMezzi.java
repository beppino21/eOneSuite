package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.AnagraficaMezzo;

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

/** Anagrafica dei mezzi su PostgreSQL ({@code carico_core.mezzo}, schema 0.3). */
public class JdbcMezzi implements MezziRepository {

    private static final String COLONNE = "codice, descrizione, portata_kg, posti_pallet, volume_m3, mezzo_tm, attivo";

    private final DataSource dataSource;

    public JdbcMezzi(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public List<AnagraficaMezzo> elenco(String societa) {
        return leggi("SELECT " + COLONNE + " FROM carico_core.mezzo WHERE societa = ? ORDER BY codice", societa, null);
    }

    @Override
    public Optional<AnagraficaMezzo> trova(String societa, String codice) {
        return leggi("SELECT " + COLONNE + " FROM carico_core.mezzo WHERE societa = ? AND codice = ?", societa, codice)
                .stream().findFirst();
    }

    private List<AnagraficaMezzo> leggi(String sql, String societa, String codice) {
        List<AnagraficaMezzo> out = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            if (codice != null) {
                ps.setString(2, codice);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new AnagraficaMezzo(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getInt(4),
                            rs.getBigDecimal(5), rs.getString(6), rs.getBoolean(7)));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura dei mezzi fallita", e);
        }
    }

    @Override
    public void salva(String societa, AnagraficaMezzo m) {
        String sql = """
                INSERT INTO carico_core.mezzo (societa, codice, descrizione, portata_kg, posti_pallet, volume_m3, mezzo_tm, attivo)
                VALUES (?,?,?,?,?,?,?,?)
                ON CONFLICT (societa, codice) DO UPDATE SET descrizione = EXCLUDED.descrizione,
                    portata_kg = EXCLUDED.portata_kg, posti_pallet = EXCLUDED.posti_pallet, volume_m3 = EXCLUDED.volume_m3,
                    mezzo_tm = EXCLUDED.mezzo_tm, attivo = EXCLUDED.attivo, modificato_il = now()""";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setString(2, m.codice());
            ps.setString(3, m.descrizione());
            ps.setBigDecimal(4, m.portataKg());
            ps.setInt(5, m.postiPallet());
            ps.setObject(6, m.volumeM3(), Types.NUMERIC);
            ps.setString(7, m.mezzoTm());
            ps.setBoolean(8, m.attivo());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new PersistenzaException("Salvataggio del mezzo " + m.codice() + " fallito", e);
        }
    }

    @Override
    public boolean elimina(String societa, String codice) {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM carico_core.mezzo WHERE societa = ? AND codice = ?")) {
            ps.setString(1, societa);
            ps.setString(2, codice);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new PersistenzaException("Eliminazione del mezzo " + codice + " fallita", e);
        }
    }
}
