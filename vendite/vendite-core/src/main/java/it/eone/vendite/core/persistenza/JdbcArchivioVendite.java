package it.eone.vendite.core.persistenza;

import it.eone.connect.db.Db;
import it.eone.vendite.core.VenditeException;
import it.eone.vendite.core.modello.Carrello;
import it.eone.vendite.core.modello.Confezione;
import it.eone.vendite.core.modello.Quantita;
import it.eone.vendite.core.modello.RichiestaInvio;
import it.eone.vendite.core.modello.RigaCarrello;
import it.eone.vendite.core.modello.StatoCarrello;
import it.eone.vendite.core.modello.StatoInvio;
import it.eone.vendite.core.modello.UnitaInserimento;
import it.eone.vendite.core.modello.VincoloConfezione;
import it.eone.vendite.core.prezzi.ComponentePrezzo;
import it.eone.vendite.core.prezzi.PrezzoRiga;
import it.eone.vendite.core.prezzi.TipoComponente;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Archivio Vendite su PostgreSQL (schema {@code vendite_core}, 0.1). Ogni metodo e' una transazione. */
public class JdbcArchivioVendite implements ArchivioVendite {

    private static final String S = "vendite_core.";
    private static final String RICHIESTA = "SELECT id, carrello_id, operazione, stato, tentativi, prossimo_tentativo, "
            + "ultimo_esito, numero_erp, creata_il, aggiornata_il FROM " + S + "richiesta_invio ";

    private final Db db;

    public JdbcArchivioVendite(DataSource dataSource) {
        this.db = new Db(Objects.requireNonNull(dataSource, "dataSource"));
    }

    // ------------------------------------------------------------------ carrello

    @Override
    public void salvaBozza(Carrello c) {
        if (c.stato() != StatoCarrello.BOZZA) throw new VenditeException("salvaBozza con un carrello non in bozza");
        tx(con -> {
            String stato = statoBloccato(con, c.id());
            if (stato != null && !StatoCarrello.BOZZA.name().equals(stato)) {
                throw new VenditeException("Carrello " + c.id() + " gia' confermato");
            }
            if (stato == null) {
                try (PreparedStatement ps = con.prepareStatement("INSERT INTO " + S + "carrello (id, societa, cliente, "
                        + "valuta, stato, creato_da, creato_il) VALUES (?,?,?,?,?,?,?)")) {
                    ps.setString(1, c.id());
                    ps.setString(2, c.societa());
                    ps.setString(3, c.cliente());
                    ps.setString(4, c.valuta());
                    ps.setString(5, c.stato().name());
                    ps.setString(6, c.creatoDa());
                    ps.setTimestamp(7, Timestamp.from(c.creatoIl()));
                    ps.executeUpdate();
                }
            } else {
                esegui(con, "UPDATE " + S + "carrello SET modificato_il = now() WHERE id = ?", c.id());
            }
            // le righe si riscrivono: i componenti di prezzo cadono in cascata
            esegui(con, "DELETE FROM " + S + "carrello_riga WHERE carrello_id = ?", c.id());
            inserisciRighe(con, c);
            return null;
        });
    }

    private static String statoBloccato(Connection con, String id) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT stato FROM " + S + "carrello WHERE id = ? FOR UPDATE")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static void inserisciRighe(Connection con, Carrello c) throws SQLException {
        try (PreparedStatement r = con.prepareStatement("INSERT INTO " + S + "carrello_riga (carrello_id, numero, "
                + "materiale, descrizione, unita_base, unita_inserita, quantita_inserita, quantita_richiesta, vincolo, "
                + "quantita_per_collo, colli_per_supporto, quantita_confezionata, colli, supporti, peso_netto_kg, "
                + "netto_unitario) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)");
             PreparedStatement p = con.prepareStatement("INSERT INTO " + S + "carrello_riga_prezzo (carrello_id, "
                     + "numero, posizione, codice, tipo, valore, effetto_unitario, descrizione) VALUES (?,?,?,?,?,?,?,?)")) {
            for (RigaCarrello x : c.righe()) {
                int i = 1;
                r.setString(i++, c.id());
                r.setInt(i++, x.numero());
                r.setString(i++, x.materiale());
                r.setString(i++, x.descrizione());
                r.setString(i++, x.unitaBase());
                r.setString(i++, x.unitaInserita().name());
                r.setBigDecimal(i++, x.quantitaInserita());
                r.setBigDecimal(i++, x.quantitaRichiesta());
                r.setString(i++, x.vincolo().name());
                r.setBigDecimal(i++, x.confezione() == null ? null : x.confezione().quantitaPerCollo());
                intero(r, i++, x.confezione() == null ? null : x.confezione().colliPerSupporto());
                r.setBigDecimal(i++, x.confezionata().quantita());
                r.setBigDecimal(i++, x.confezionata().colli());
                r.setBigDecimal(i++, x.confezionata().supporti());
                r.setBigDecimal(i++, x.pesoNettoKg());
                r.setBigDecimal(i, x.prezzo().nettoUnitario());
                r.addBatch();
                int pos = 0;
                for (ComponentePrezzo k : x.prezzo().componenti()) {
                    p.setString(1, c.id());
                    p.setInt(2, x.numero());
                    p.setInt(3, ++pos);
                    p.setString(4, k.codice());
                    p.setString(5, k.tipo().name());
                    p.setBigDecimal(6, k.valore());
                    p.setBigDecimal(7, k.effettoUnitario());
                    p.setString(8, k.descrizione());
                    p.addBatch();
                }
            }
            r.executeBatch();
            p.executeBatch();
        }
    }

    @Override
    public Optional<Carrello> carrello(String id) {
        return tx(con -> {
            try (PreparedStatement ps = con.prepareStatement("SELECT societa, cliente, valuta, stato, creato_da, creato_il, "
                    + "confermato_da, confermato_il, ordine_erp FROM " + S + "carrello WHERE id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return Optional.<Carrello>empty();
                    Carrello letto = new Carrello(id, rs.getString(1), rs.getString(2), rs.getString(3),
                            rs.getString(5), istante(rs, 6), StatoCarrello.valueOf(rs.getString(4)), rs.getString(7),
                            istante(rs, 8), rs.getString(9), righe(con, id, rs.getString(3)));
                    return Optional.of(letto);
                }
            }
        });
    }

    @Override
    public List<Carrello> recenti(String societa, int limite) {
        List<String> id = tx(con -> {
            List<String> out = new ArrayList<>();
            try (PreparedStatement ps = con.prepareStatement("SELECT id FROM " + S + "carrello WHERE societa = ? "
                    + "ORDER BY creato_il DESC, id LIMIT ?")) {
                ps.setString(1, societa);
                ps.setInt(2, limite);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(rs.getString(1));
                }
            }
            return out;
        });
        List<Carrello> out = new ArrayList<>();
        for (String i : id) carrello(i).ifPresent(out::add);
        return out;
    }

    private static List<RigaCarrello> righe(Connection con, String id, String valuta) throws SQLException {
        Map<Integer, List<ComponentePrezzo>> prezzi = new HashMap<>();
        try (PreparedStatement ps = con.prepareStatement("SELECT numero, codice, tipo, valore, effetto_unitario, descrizione "
                + "FROM " + S + "carrello_riga_prezzo WHERE carrello_id = ? ORDER BY numero, posizione")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    prezzi.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(new ComponentePrezzo(
                            rs.getString(2), TipoComponente.valueOf(rs.getString(3)), rs.getBigDecimal(4),
                            rs.getBigDecimal(5), rs.getString(6)));
                }
            }
        }
        List<RigaCarrello> out = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement("SELECT numero, materiale, descrizione, unita_base, unita_inserita, "
                + "quantita_inserita, quantita_richiesta, vincolo, quantita_per_collo, colli_per_supporto, "
                + "quantita_confezionata, colli, supporti, peso_netto_kg, netto_unitario FROM " + S + "carrello_riga "
                + "WHERE carrello_id = ? ORDER BY numero")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int n = rs.getInt(1);
                    BigDecimal qpc = rs.getBigDecimal(9);
                    Number cps = (Number) rs.getObject(10);
                    Confezione conf = qpc == null ? null : new Confezione(qpc, cps == null ? null : cps.intValue());
                    out.add(new RigaCarrello(n, rs.getString(2), rs.getString(3), rs.getString(4),
                            UnitaInserimento.valueOf(rs.getString(5)), rs.getBigDecimal(6), rs.getBigDecimal(7),
                            VincoloConfezione.valueOf(rs.getString(8)), conf,
                            new Quantita(rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getBigDecimal(13)),
                            rs.getBigDecimal(14), new PrezzoRiga(prezzi.getOrDefault(n, List.of()),
                            rs.getBigDecimal(15), valuta)));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ conferma e richieste

    @Override
    public RichiestaInvio conferma(Carrello confermato, RichiestaInvio richiesta) {
        if (confermato.stato() != StatoCarrello.CONFERMATO) throw new VenditeException("conferma con un carrello non confermato");
        return tx(con -> {
            int n;
            try (PreparedStatement ps = con.prepareStatement("UPDATE " + S + "carrello SET stato = ?, confermato_da = ?, "
                    + "confermato_il = ?, modificato_il = now() WHERE id = ? AND stato = ?")) {
                ps.setString(1, StatoCarrello.CONFERMATO.name());
                ps.setString(2, confermato.confermatoDa());
                ps.setTimestamp(3, Timestamp.from(confermato.confermatoIl()));
                ps.setString(4, confermato.id());
                ps.setString(5, StatoCarrello.BOZZA.name());
                n = ps.executeUpdate();
            }
            if (n == 0) throw new VenditeException("Carrello " + confermato.id() + " inesistente o gia' confermato");
            try (PreparedStatement ps = con.prepareStatement("INSERT INTO " + S + "richiesta_invio (carrello_id, operazione, "
                    + "stato, tentativi, prossimo_tentativo, ultimo_esito, numero_erp, creata_il, aggiornata_il) "
                    + "VALUES (?,?,?,?,?,?,?,?,?) RETURNING id")) {
                ps.setString(1, richiesta.carrelloId());
                ps.setString(2, richiesta.operazione().name());
                ps.setString(3, richiesta.stato().name());
                ps.setInt(4, richiesta.tentativi());
                ps.setTimestamp(5, Timestamp.from(richiesta.prossimoTentativo()));
                ps.setString(6, richiesta.ultimoEsito());
                ps.setString(7, richiesta.numeroErp());
                ps.setTimestamp(8, Timestamp.from(richiesta.creataIl()));
                ps.setTimestamp(9, Timestamp.from(richiesta.aggiornataIl()));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return richiesta.conId(rs.getLong(1));
                }
            }
        });
    }

    @Override
    public List<RichiestaInvio> daElaborare(Instant adesso, int lotto) {
        return tx(con -> {
            try (PreparedStatement ps = con.prepareStatement(RICHIESTA + "WHERE stato IN ('DA_INVIARE','INCERTA','INVIATA') "
                    + "AND prossimo_tentativo <= ? ORDER BY prossimo_tentativo, id LIMIT ?")) {
                ps.setTimestamp(1, Timestamp.from(adesso));
                ps.setInt(2, lotto);
                return richieste(ps);
            }
        });
    }

    @Override
    public void aggiorna(RichiestaInvio r, String ordineErp) {
        Objects.requireNonNull(r.id(), "id della richiesta");
        tx(con -> {
            int n;
            try (PreparedStatement ps = con.prepareStatement("UPDATE " + S + "richiesta_invio SET stato = ?, tentativi = ?, "
                    + "prossimo_tentativo = ?, ultimo_esito = ?, numero_erp = ?, aggiornata_il = ? WHERE id = ?")) {
                ps.setString(1, r.stato().name());
                ps.setInt(2, r.tentativi());
                ps.setTimestamp(3, Timestamp.from(r.prossimoTentativo()));
                ps.setString(4, r.ultimoEsito());
                ps.setString(5, r.numeroErp());
                ps.setTimestamp(6, Timestamp.from(r.aggiornataIl()));
                ps.setLong(7, r.id());
                n = ps.executeUpdate();
            }
            if (n == 0) throw new VenditeException("Richiesta " + r.id() + " inesistente");
            if (ordineErp != null) {
                esegui(con, "UPDATE " + S + "carrello SET ordine_erp = ?, modificato_il = now() WHERE id = ?",
                        ordineErp, r.carrelloId());
            }
            return null;
        });
    }

    @Override
    public List<RichiestaInvio> richieste(String carrelloId) {
        return tx(con -> {
            try (PreparedStatement ps = con.prepareStatement(RICHIESTA + "WHERE carrello_id = ? ORDER BY id")) {
                ps.setString(1, carrelloId);
                return richieste(ps);
            }
        });
    }

    private static List<RichiestaInvio> richieste(PreparedStatement ps) throws SQLException {
        List<RichiestaInvio> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new RichiestaInvio(rs.getLong(1), rs.getString(2),
                        RichiestaInvio.Operazione.valueOf(rs.getString(3)), StatoInvio.valueOf(rs.getString(4)),
                        rs.getInt(5), istante(rs, 6), rs.getString(7), rs.getString(8), istante(rs, 9), istante(rs, 10)));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ utilita'

    private <T> T tx(Db.SqlWork<T> lavoro) {
        try {
            return db.tx(lavoro);
        } catch (Db.DbException e) {
            throw new VenditeException("Archivio vendite: " + e.getMessage(), e);
        }
    }

    private static void esegui(Connection con, String sql, Object... parametri) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < parametri.length; i++) ps.setObject(i + 1, parametri[i]);
            ps.executeUpdate();
        }
    }

    private static void intero(PreparedStatement ps, int i, Integer v) throws SQLException {
        if (v == null) ps.setNull(i, Types.INTEGER);
        else ps.setInt(i, v);
    }

    private static Instant istante(ResultSet rs, int i) throws SQLException {
        Timestamp t = rs.getTimestamp(i);
        return t == null ? null : t.toInstant();
    }
}
