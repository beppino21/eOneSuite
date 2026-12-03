package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.PartitaBpm;
import it.eone.carico.core.modello.RiferimentoSchedulazione;
import it.eone.carico.core.modello.RigaBpm;
import it.eone.carico.core.modello.StatoCarico;
import it.eone.carico.core.modello.StatoComposizione;
import it.eone.carico.core.modello.StatoPreparazione;
import it.eone.carico.core.modello.StimaCarico;
import it.eone.carico.core.modello.Viaggio;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistenza JDBC (PostgreSQL, schema "carico") dell'aggregato Viaggio.
 *
 * <p>Strategia semplice e sicura per lo scheletro: il Viaggio si salva per intero in una transazione;
 * righe, partite e colli vengono riscritti. Da ottimizzare solo se i volumi lo richiederanno.</p>
 */
public class JdbcViaggioRepository implements ViaggioRepository {

    private final DataSource dataSource;

    public JdbcViaggioRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    // ================================================================ salva

    @Override
    public void salva(Viaggio v) {
        try (Connection c = dataSource.getConnection()) {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                salvaTestata(c, v);
                long idViaggio = v.id().orElseThrow();
                List<Long> idBpmPresenti = new ArrayList<>();
                for (Bpm b : v.bpm()) {
                    b.assegnaViaggio(idViaggio);
                    salvaBpm(c, b);
                    idBpmPresenti.add(b.id().orElseThrow());
                }
                eliminaBpmRimossi(c, idViaggio, idBpmPresenti);
                salvaColli(c, v);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(auto);
            }
        } catch (SQLException e) {
            throw new PersistenzaException("Salvataggio Viaggio fallito", e);
        }
    }

    private void salvaTestata(Connection c, Viaggio v) throws SQLException {
        Mezzo m = v.mezzo().orElse(null);
        DatiCamion d = v.datiCamion();
        if (v.id().isEmpty()) {
            String sql = """
                    INSERT INTO carico.viaggio (societa, data_carico, vettore, vettore2, mezzo, mezzo_portata_kg,
                        mezzo_posti_pallet, targa, targa_rimorchio, container, sigilli, peso_vgm_kg, stato,
                        freight_order_uuid)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id_viaggio""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                parametriTestata(c, ps, v, m, d);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    v.assegnaId(rs.getLong(1));
                }
            }
        } else {
            String sql = """
                    UPDATE carico.viaggio SET societa = ?, data_carico = ?, vettore = ?, vettore2 = ?, mezzo = ?,
                        mezzo_portata_kg = ?, mezzo_posti_pallet = ?, targa = ?, targa_rimorchio = ?, container = ?,
                        sigilli = ?, peso_vgm_kg = ?, stato = ?, freight_order_uuid = ?, modificato_il = now()
                    WHERE id_viaggio = ?""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                int i = parametriTestata(c, ps, v, m, d);
                ps.setLong(i, v.id().get());
                ps.executeUpdate();
            }
        }
    }

    /** Imposta i parametri 1..14 comuni a INSERT e UPDATE; restituisce l'indice successivo. */
    private int parametriTestata(Connection c, PreparedStatement ps, Viaggio v, Mezzo m, DatiCamion d)
            throws SQLException {
        int i = 1;
        ps.setString(i++, v.societa());
        ps.setObject(i++, v.dataCarico().map(Date::valueOf).orElse(null), Types.DATE);
        ps.setString(i++, v.vettore().orElse(null));
        ps.setString(i++, v.vettore2().orElse(null));
        ps.setString(i++, m == null ? null : m.codice());
        ps.setBigDecimal(i++, m == null ? null : m.portataKg());
        ps.setObject(i++, m == null ? null : m.postiPallet(), Types.INTEGER);
        ps.setString(i++, d.targa());
        ps.setString(i++, d.targaRimorchio());
        ps.setString(i++, d.container());
        Array sigilli = c.createArrayOf("varchar", d.sigilli().toArray());
        ps.setArray(i++, sigilli);
        ps.setBigDecimal(i++, d.pesoVgmKg());
        ps.setInt(i++, v.stato().codice());
        ps.setObject(i++, v.freightOrderUuid().map(UUID::fromString).orElse(null), Types.OTHER);
        return i;
    }

    private void salvaBpm(Connection c, Bpm b) throws SQLException {
        if (b.id().isEmpty()) {
            String sql = """
                    INSERT INTO carico.bpm (societa, id_viaggio, committente, destinatario, stato_composizione,
                        stato_preparazione, nota1, nota2)
                    VALUES (?,?,?,?,?,?,?,?) RETURNING id_bpm""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                parametriBpm(ps, b);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    b.assegnaId(rs.getLong(1));
                }
            }
        } else {
            String sql = """
                    UPDATE carico.bpm SET societa = ?, id_viaggio = ?, committente = ?, destinatario = ?,
                        stato_composizione = ?, stato_preparazione = ?, nota1 = ?, nota2 = ?
                    WHERE id_bpm = ?""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                parametriBpm(ps, b);
                ps.setLong(9, b.id().get());
                ps.executeUpdate();
            }
        }
        long idBpm = b.id().orElseThrow();
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM carico.bpm_riga WHERE id_bpm = ?")) {
            ps.setLong(1, idBpm);
            ps.executeUpdate(); // le partite cadono in cascata
        }
        for (RigaBpm r : b.righe()) {
            inserisciRiga(c, idBpm, r);
            for (PartitaBpm p : r.partite()) {
                inserisciPartita(c, idBpm, r.riga(), p);
            }
        }
    }

    private void parametriBpm(PreparedStatement ps, Bpm b) throws SQLException {
        ps.setString(1, b.societa());
        ps.setLong(2, b.idViaggio().orElseThrow());
        ps.setString(3, b.committente());
        ps.setString(4, b.destinatario());
        ps.setString(5, b.statoComposizione().name());
        ps.setInt(6, b.statoPreparazione().codice());
        ps.setString(7, b.nota1().orElse(null));
        ps.setString(8, b.nota2().orElse(null));
    }

    private void inserisciRiga(Connection c, long idBpm, RigaBpm r) throws SQLException {
        String sql = """
                INSERT INTO carico.bpm_riga (id_bpm, riga, ordine, posizione, schedulazione, materiale, descrizione,
                    quantita, unita_misura, imballo_esito, imballo_origine, imballo_codice, imballo_qta,
                    imballo_per_pallet, imballo_tipo_pallet, imballo_tara_kg, pallet_tara_kg, imballo_motivo,
                    stima_imballi, stima_pallet, stima_netto_kg, stima_lordo_kg, freight_unit_uuid)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            RiferimentoSchedulazione s = r.schedulazione();
            ps.setLong(1, idBpm);
            ps.setInt(2, r.riga());
            ps.setString(3, s.ordine());
            ps.setString(4, s.posizione());
            ps.setString(5, s.schedulazione());
            ps.setString(6, r.materiale());
            ps.setString(7, r.descrizione());
            ps.setBigDecimal(8, r.quantita());
            ps.setString(9, r.unitaMisura());

            EsitoImballo esito = r.imballo().orElse(null);
            Imballo imb = esito instanceof EsitoImballo.Risolto ris ? ris.imballo() : null;
            ps.setString(10, esito == null ? null : esito instanceof EsitoImballo.Risolto ? "R" : "M");
            ps.setString(11, esito instanceof EsitoImballo.Risolto ris
                    ? (ris.origine() == EsitoImballo.Origine.SPECIFICO ? "S" : "G") : null);
            ps.setString(12, imb == null ? null : imb.codice());
            ps.setBigDecimal(13, imb == null ? null : imb.quantitaPerImballo());
            ps.setObject(14, imb == null ? null : imb.imballiPerPallet(), Types.INTEGER);
            ps.setString(15, imb == null ? null : imb.tipoPallet());
            ps.setBigDecimal(16, imb == null ? null : imb.taraImballoKg());
            ps.setBigDecimal(17, imb == null ? null : imb.taraPalletKg());
            ps.setString(18, esito instanceof EsitoImballo.Mancante man ? man.motivo() : null);

            StimaCarico st = r.stima().orElse(null);
            ps.setObject(19, st == null ? null : st.imballi(), Types.INTEGER);
            ps.setObject(20, st == null ? null : st.pallet(), Types.INTEGER);
            ps.setBigDecimal(21, st == null ? null : st.pesoNettoKg());
            ps.setBigDecimal(22, st == null ? null : st.pesoLordoKg().orElse(null));
            ps.setObject(23, r.freightUnitUuid().map(UUID::fromString).orElse(null), Types.OTHER);
            ps.executeUpdate();
        }
    }

    private void inserisciPartita(Connection c, long idBpm, int riga, PartitaBpm p) throws SQLException {
        String sql = """
                INSERT INTO carico.bpm_partita (id_bpm, riga, partita, quantita, disponibile_stock_e)
                VALUES (?,?,?,?,?)""";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, idBpm);
            ps.setInt(2, riga);
            ps.setString(3, p.partita());
            ps.setBigDecimal(4, p.quantita());
            ps.setBoolean(5, p.disponibileInStockE());
            ps.executeUpdate();
        }
    }

    private void eliminaBpmRimossi(Connection c, long idViaggio, List<Long> presenti) throws SQLException {
        String sql = "DELETE FROM carico.bpm WHERE id_viaggio = ? AND NOT (id_bpm = ANY (?))";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, idViaggio);
            ps.setArray(2, c.createArrayOf("bigint", presenti.toArray()));
            ps.executeUpdate();
        }
    }

    private void salvaColli(Connection c, Viaggio v) throws SQLException {
        long idViaggio = v.id().orElseThrow();
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM carico.collo WHERE id_viaggio = ?")) {
            ps.setLong(1, idViaggio);
            ps.executeUpdate();
        }
        String sql = """
                INSERT INTO carico.collo (id_viaggio, id_collo, id_bpm, riga, partita, quantita, peso_lordo_kg,
                    caricato_il)
                VALUES (?,?,?,?,?,?,?,?)""";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (Collo k : v.colli()) {
                ps.setLong(1, idViaggio);
                ps.setString(2, k.idCollo());
                ps.setLong(3, k.idBpm());
                ps.setInt(4, k.riga());
                ps.setString(5, k.partita());
                ps.setBigDecimal(6, k.quantita());
                ps.setBigDecimal(7, k.pesoLordoKg());
                ps.setTimestamp(8, k.caricatoIl() == null ? null : Timestamp.from(k.caricatoIl()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    // ================================================================ lettura

    @Override
    public Optional<Viaggio> trova(String societa, long idViaggio) {
        try (Connection c = dataSource.getConnection()) {
            return leggiViaggio(c, societa, idViaggio);
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura Viaggio " + idViaggio + " fallita", e);
        }
    }

    @Override
    public List<Viaggio> perStato(String societa, StatoCarico stato) {
        String sql = "SELECT id_viaggio FROM carico.viaggio WHERE societa = ? AND stato = ? ORDER BY data_carico, id_viaggio";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setInt(2, stato.codice());
            List<Long> ids = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            List<Viaggio> risultato = new ArrayList<>();
            for (long id : ids) {
                leggiViaggio(c, societa, id).ifPresent(risultato::add);
            }
            return risultato;
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura Viaggi per stato fallita", e);
        }
    }

    private Optional<Viaggio> leggiViaggio(Connection c, String societa, long idViaggio) throws SQLException {
        Viaggio v;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico.viaggio WHERE societa = ? AND id_viaggio = ?")) {
            ps.setString(1, societa);
            ps.setLong(2, idViaggio);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                Date data = rs.getDate("data_carico");
                v = new Viaggio(rs.getString("societa"), data == null ? null : data.toLocalDate());
                v.assegnaId(rs.getLong("id_viaggio"));
                v.impostaVettori(rs.getString("vettore"), rs.getString("vettore2"));
                String mezzo = rs.getString("mezzo");
                if (mezzo != null) {
                    v.impostaMezzo(new Mezzo(mezzo, rs.getBigDecimal("mezzo_portata_kg"),
                            rs.getInt("mezzo_posti_pallet")));
                }
                Array sig = rs.getArray("sigilli");
                List<String> sigilli = sig == null ? List.of() : Arrays.asList((String[]) sig.getArray());
                v.impostaDatiCamion(new DatiCamion(rs.getString("targa"), rs.getString("targa_rimorchio"),
                        rs.getString("container"), sigilli, rs.getBigDecimal("peso_vgm_kg")));
                v.ripristinaStato(StatoCarico.daCodice(rs.getInt("stato")));
                Object fo = rs.getObject("freight_order_uuid");
                if (fo != null) {
                    v.collegaFreightOrder(fo.toString());
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico.bpm WHERE id_viaggio = ? ORDER BY id_bpm")) {
            ps.setLong(1, idViaggio);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Bpm b = new Bpm(rs.getString("societa"), rs.getString("committente"), rs.getString("destinatario"));
                    b.assegnaId(rs.getLong("id_bpm"));
                    b.assegnaViaggio(idViaggio);
                    b.impostaStatoComposizione(StatoComposizione.valueOf(rs.getString("stato_composizione")));
                    b.ripristinaStatoPreparazione(StatoPreparazione.daCodice(rs.getInt("stato_preparazione")));
                    b.impostaNote(rs.getString("nota1"), rs.getString("nota2"));
                    v.bpm().add(b);
                }
            }
        }
        for (Bpm b : v.bpm()) {
            leggiRighe(c, b);
        }
        leggiColli(c, v);
        return Optional.of(v);
    }

    private void leggiRighe(Connection c, Bpm b) throws SQLException {
        long idBpm = b.id().orElseThrow();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico.bpm_riga WHERE id_bpm = ? ORDER BY riga")) {
            ps.setLong(1, idBpm);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    RigaBpm r = new RigaBpm(rs.getInt("riga"),
                            new RiferimentoSchedulazione(rs.getString("ordine"), rs.getString("posizione"),
                                    rs.getString("schedulazione")),
                            rs.getString("materiale"), rs.getString("descrizione"),
                            rs.getBigDecimal("quantita"), rs.getString("unita_misura"));
                    String esito = rs.getString("imballo_esito");
                    if (esito != null) {
                        EsitoImballo e;
                        if ("R".equals(esito)) {
                            Imballo imb = new Imballo(rs.getString("imballo_codice"), rs.getBigDecimal("imballo_qta"),
                                    rs.getInt("imballo_per_pallet"), rs.getString("imballo_tipo_pallet"),
                                    rs.getBigDecimal("imballo_tara_kg"), rs.getBigDecimal("pallet_tara_kg"));
                            e = new EsitoImballo.Risolto(imb, "S".equals(rs.getString("imballo_origine"))
                                    ? EsitoImballo.Origine.SPECIFICO : EsitoImballo.Origine.GENERALE);
                        } else {
                            e = new EsitoImballo.Mancante(rs.getString("imballo_motivo"));
                        }
                        StimaCarico st = null;
                        BigDecimal netto = rs.getBigDecimal("stima_netto_kg");
                        if (netto != null) {
                            st = new StimaCarico(rs.getInt("stima_imballi"), rs.getInt("stima_pallet"), netto,
                                    Optional.ofNullable(rs.getBigDecimal("stima_lordo_kg")));
                        }
                        r.impostaImballo(e, st);
                    }
                    Object fu = rs.getObject("freight_unit_uuid");
                    if (fu != null) {
                        r.collegaFreightUnit(fu.toString());
                    }
                    b.righe().add(r);
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico.bpm_partita WHERE id_bpm = ? ORDER BY riga, partita")) {
            ps.setLong(1, idBpm);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int riga = rs.getInt("riga");
                    PartitaBpm p = new PartitaBpm(rs.getString("partita"), rs.getBigDecimal("quantita"),
                            rs.getBoolean("disponibile_stock_e"));
                    b.righe().stream().filter(r -> r.riga() == riga).findFirst()
                            .ifPresent(r -> r.partite().add(p));
                }
            }
        }
    }

    private void leggiColli(Connection c, Viaggio v) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico.collo WHERE id_viaggio = ? ORDER BY caricato_il, id_collo")) {
            ps.setLong(1, v.id().orElseThrow());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp ts = rs.getTimestamp("caricato_il");
                    v.colli().add(new Collo(rs.getString("id_collo"), rs.getLong("id_bpm"), rs.getInt("riga"),
                            rs.getString("partita"), rs.getBigDecimal("quantita"), rs.getBigDecimal("peso_lordo_kg"),
                            ts == null ? null : ts.toInstant()));
                }
            }
        }
    }
}
