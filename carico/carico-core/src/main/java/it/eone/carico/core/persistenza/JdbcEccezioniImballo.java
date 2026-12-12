package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.RiferimentoSchedulazione;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Imballi di eccezione su PostgreSQL ({@code carico_core.imballo_eccezione}, schema 0.3). */
public class JdbcEccezioniImballo implements EccezioniImballo {

    private static final String COLONNE = "ordine, posizione, schedulazione, parte, collo, bancale, quantita_per_collo,"
            + " colli_per_bancale, quantita, quantita_schedulazione, utente";

    private final DataSource dataSource;

    public JdbcEccezioniImballo(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Map<RiferimentoSchedulazione, Eccezione> tutte(String societa) {
        return leggi("SELECT " + COLONNE + " FROM carico_core.imballo_eccezione WHERE societa = ?"
                + " ORDER BY ordine, posizione, schedulazione, parte", societa, null);
    }

    @Override
    public Optional<Eccezione> trova(String societa, RiferimentoSchedulazione s) {
        return Optional.ofNullable(leggi("SELECT " + COLONNE + " FROM carico_core.imballo_eccezione WHERE societa = ?"
                + " AND ordine = ? AND posizione = ? AND schedulazione = ? ORDER BY parte", societa, s).get(s));
    }

    private Map<RiferimentoSchedulazione, Eccezione> leggi(String sql, String societa, RiferimentoSchedulazione s) {
        Map<RiferimentoSchedulazione, List<Parte>> parti = new LinkedHashMap<>();
        Map<RiferimentoSchedulazione, Object[]> testa = new LinkedHashMap<>();
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            if (s != null) {
                ps.setString(2, s.ordine());
                ps.setString(3, s.posizione());
                ps.setString(4, s.schedulazione());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    RiferimentoSchedulazione r = new RiferimentoSchedulazione(rs.getString(1), rs.getString(2), rs.getString(3));
                    parti.computeIfAbsent(r, k -> new ArrayList<>()).add(new Parte(rs.getString(5), rs.getString(6),
                            rs.getBigDecimal(7), rs.getInt(8), rs.getBigDecimal(9)));
                    testa.putIfAbsent(r, new Object[] {rs.getBigDecimal(10), rs.getString(11)});
                }
            }
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura degli imballi di eccezione fallita", e);
        }
        Map<RiferimentoSchedulazione, Eccezione> out = new LinkedHashMap<>();
        parti.forEach((r, p) -> out.put(r, new Eccezione(r, (java.math.BigDecimal) testa.get(r)[0], p, (String) testa.get(r)[1])));
        return out;
    }

    @Override
    public void salva(String societa, Eccezione e) {
        try (Connection c = dataSource.getConnection()) {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                cancella(c, societa, e.schedulazione());
                String sql = "INSERT INTO carico_core.imballo_eccezione (societa, " + COLONNE + ")"
                        + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)";
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    int n = 0;
                    for (Parte p : e.parti()) {
                        RiferimentoSchedulazione s = e.schedulazione();
                        ps.setString(1, societa);
                        ps.setString(2, s.ordine());
                        ps.setString(3, s.posizione());
                        ps.setString(4, s.schedulazione());
                        ps.setInt(5, ++n);
                        ps.setString(6, p.collo());
                        ps.setString(7, p.bancale());
                        ps.setBigDecimal(8, p.quantitaPerCollo());
                        ps.setInt(9, p.colliPerBancale());
                        ps.setBigDecimal(10, p.quantita());
                        ps.setBigDecimal(11, e.quantitaSchedulazione());
                        ps.setString(12, e.utente());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                c.commit();
            } catch (SQLException | RuntimeException ex) {
                c.rollback();
                throw ex;
            } finally {
                c.setAutoCommit(auto);
            }
        } catch (SQLException ex) {
            throw new PersistenzaException("Salvataggio dell'imballo di eccezione fallito", ex);
        }
    }

    @Override
    public void elimina(String societa, RiferimentoSchedulazione s) {
        try (Connection c = dataSource.getConnection()) {
            cancella(c, societa, s);
        } catch (SQLException e) {
            throw new PersistenzaException("Eliminazione dell'imballo di eccezione fallita", e);
        }
    }

    private static void cancella(Connection c, String societa, RiferimentoSchedulazione s) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM carico_core.imballo_eccezione"
                + " WHERE societa = ? AND ordine = ? AND posizione = ? AND schedulazione = ?")) {
            ps.setString(1, societa);
            ps.setString(2, s.ordine());
            ps.setString(3, s.posizione());
            ps.setString(4, s.schedulazione());
            ps.executeUpdate();
        }
    }
}
