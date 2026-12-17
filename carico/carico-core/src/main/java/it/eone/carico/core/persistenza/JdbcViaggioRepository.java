package it.eone.carico.core.persistenza;

import it.eone.carico.core.modello.Bpm;
import it.eone.carico.core.modello.Collo;
import it.eone.carico.core.modello.Conduzione;
import it.eone.carico.core.modello.DatiCamion;
import it.eone.carico.core.modello.EsitoImballo;
import it.eone.carico.core.modello.Imballo;
import it.eone.carico.core.modello.Mezzo;
import it.eone.carico.core.modello.OrdineTrasporto;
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
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistenza JDBC (PostgreSQL, schema "carico_core") dell'aggregato Viaggio.
 *
 * <p>Strategia semplice e sicura per lo scheletro: il Viaggio si salva per intero in una transazione;
 * righe, partite e colli vengono riscritti. Da ottimizzare solo se i volumi lo richiederanno.</p>
 *
 * <p>Gli id generati dal database si assegnano agli oggetti solo <b>dopo il commit</b>: se il salvataggio
 * fallisce, Viaggio e BPM restano senza id e si possono salvare di nuovo. Un aggiornamento che non trova
 * la riga (Viaggio o BPM cancellato nel frattempo, societa' diversa, BPM di un altro Viaggio) fa fallire
 * il salvataggio. Societa' del Viaggio e Viaggio del BPM non cambiano dopo l'inserimento.</p>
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
                List<Runnable> dopoCommit = new ArrayList<>();
                long idViaggio = salvaTestata(c, v, dopoCommit);
                List<Long> idBpmPresenti = new ArrayList<>();
                int sequenza = 0;
                for (Bpm b : v.bpm()) {
                    // l'ordine dei BPM nel Viaggio e' la sequenza delle tappe (0.3)
                    idBpmPresenti.add(salvaBpm(c, b, idViaggio, ++sequenza, dopoCommit));
                }
                eliminaBpmRimossi(c, idViaggio, idBpmPresenti);
                salvaColli(c, v, idViaggio);
                c.commit();
                dopoCommit.forEach(Runnable::run);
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

    /** Inserisce o aggiorna la testata; restituisce l'id del Viaggio (assegnato all'oggetto dopo il commit). */
    private long salvaTestata(Connection c, Viaggio v, List<Runnable> dopoCommit) throws SQLException {
        Mezzo m = v.mezzo().orElse(null);
        DatiCamion d = v.datiCamion();
        if (v.id().isEmpty()) {
            String sql = """
                    INSERT INTO carico_core.viaggio (societa, data_carico, vettore, vettore2, mezzo, mezzo_portata_kg,
                        mezzo_posti_pallet, targa, targa_rimorchio, container, sigilli, peso_vgm_kg, stato, conduzione,
                        fo_numero, fo_uuid, fo_esito, fo_nota, ora_carico, ore_finestra, note_trasporto, rt_revisione,
                        rt_emessa_il, rt_impronta, paese_targa)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id_viaggio""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, v.societa());
                parametriTestata(c, ps, 2, v, m, d);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long id = rs.getLong(1);
                    dopoCommit.add(() -> v.assegnaId(id));
                    return id;
                }
            }
        } else {
            String sql = """
                    UPDATE carico_core.viaggio SET data_carico = ?, vettore = ?, vettore2 = ?, mezzo = ?,
                        mezzo_portata_kg = ?, mezzo_posti_pallet = ?, targa = ?, targa_rimorchio = ?, container = ?,
                        sigilli = ?, peso_vgm_kg = ?, stato = ?, conduzione = ?, fo_numero = ?, fo_uuid = ?,
                        fo_esito = ?, fo_nota = ?, ora_carico = ?, ore_finestra = ?, note_trasporto = ?, rt_revisione = ?,
                        rt_emessa_il = ?, rt_impronta = ?, paese_targa = ?, modificato_il = now()
                    WHERE id_viaggio = ? AND societa = ?""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                int i = parametriTestata(c, ps, 1, v, m, d);
                ps.setLong(i++, v.id().get());
                ps.setString(i, v.societa());
                if (ps.executeUpdate() != 1) {
                    throw new PersistenzaException("Viaggio " + v.id().get() + " non trovato: non aggiornato", null);
                }
                return v.id().get();
            }
        }
    }

    /** Imposta i 24 parametri modificabili della testata da {@code primo}; restituisce l'indice successivo.
     *  La societa' non si modifica: si scrive solo nell'INSERT. */
    private int parametriTestata(Connection c, PreparedStatement ps, int primo, Viaggio v, Mezzo m, DatiCamion d)
            throws SQLException {
        int i = primo;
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
        ps.setString(i++, v.conduzione().name());
        OrdineTrasporto ot = v.ordineTrasporto().orElse(null);
        ps.setString(i++, ot == null ? null : ot.numero());
        ps.setString(i++, ot == null ? null : ot.uuid());
        ps.setString(i++, ot == null ? null : ot.esito().name());
        ps.setString(i++, ot == null || ot.nota() == null ? null
                : ot.nota().length() > 400 ? ot.nota().substring(0, 400) : ot.nota());
        ps.setObject(i++, v.oraCarico().orElse(null), java.sql.Types.TIME);
        if (v.oreFinestra().isPresent()) ps.setInt(i++, v.oreFinestra().get()); else ps.setNull(i++, java.sql.Types.SMALLINT);
        ps.setString(i++, v.noteTrasporto().map(x -> x.length() > 1000 ? x.substring(0, 1000) : x).orElse(null));
        Viaggio.RichiestaTrasportoEmessa rt = v.richiestaTrasporto().orElse(null);
        if (rt == null) {
            ps.setNull(i++, java.sql.Types.INTEGER);
        } else {
            ps.setInt(i++, rt.revisione());
        }
        ps.setTimestamp(i++, rt == null ? null : java.sql.Timestamp.valueOf(rt.emessaIl()));
        ps.setString(i++, rt == null ? null : rt.impronta());
        ps.setString(i++, d.paeseTarga());
        return i;
    }

    /** Inserisce o aggiorna il BPM con righe e partite; restituisce l'id (assegnato all'oggetto dopo il commit). */
    private long salvaBpm(Connection c, Bpm b, long idViaggio, int sequenza, List<Runnable> dopoCommit) throws SQLException {
        long idBpm;
        if (b.id().isEmpty()) {
            String sql = """
                    INSERT INTO carico_core.bpm (societa, id_viaggio, committente, destinatario, stato_composizione,
                        stato_preparazione, nota1, nota2, consegna, uscita_merci, sequenza)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?) RETURNING id_bpm""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                parametriBpm(ps, b, idViaggio);
                ps.setInt(11, sequenza);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    idBpm = rs.getLong(1);
                }
                long id = idBpm;
                dopoCommit.add(() -> b.assegnaId(id));
            }
        } else {
            String sql = """
                    UPDATE carico_core.bpm SET committente = ?, destinatario = ?,
                        stato_composizione = ?, stato_preparazione = ?, nota1 = ?, nota2 = ?,
                        consegna = ?, uscita_merci = ?, sequenza = ?
                    WHERE id_bpm = ? AND id_viaggio = ?""";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, b.committente());
                ps.setString(2, b.destinatario());
                ps.setString(3, b.statoComposizione().name());
                ps.setInt(4, b.statoPreparazione().codice());
                ps.setString(5, b.nota1().orElse(null));
                ps.setString(6, b.nota2().orElse(null));
                ps.setString(7, b.consegna().orElse(null));
                ps.setBoolean(8, b.uscitaMerci());
                ps.setInt(9, sequenza);
                ps.setLong(10, b.id().get());
                ps.setLong(11, idViaggio);
                if (ps.executeUpdate() != 1) {
                    throw new PersistenzaException("BPM " + b.id().get() + " non trovato nel Viaggio " + idViaggio
                            + ": non aggiornato", null);
                }
                idBpm = b.id().get();
            }
        }
        dopoCommit.add(() -> b.assegnaViaggio(idViaggio));
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM carico_core.bpm_riga WHERE id_bpm = ?")) {
            ps.setLong(1, idBpm);
            ps.executeUpdate(); // le partite cadono in cascata
        }
        for (RigaBpm r : b.righe()) {
            inserisciRiga(c, idBpm, r);
            for (PartitaBpm p : r.partite()) {
                inserisciPartita(c, idBpm, r.riga(), p);
            }
        }
        return idBpm;
    }

    private void parametriBpm(PreparedStatement ps, Bpm b, long idViaggio) throws SQLException {
        ps.setString(1, b.societa());
        ps.setLong(2, idViaggio);
        ps.setString(3, b.committente());
        ps.setString(4, b.destinatario());
        ps.setString(5, b.statoComposizione().name());
        ps.setInt(6, b.statoPreparazione().codice());
        ps.setString(7, b.nota1().orElse(null));
        ps.setString(8, b.nota2().orElse(null));
        ps.setString(9, b.consegna().orElse(null));
        ps.setBoolean(10, b.uscitaMerci());
    }

    private void inserisciRiga(Connection c, long idBpm, RigaBpm r) throws SQLException {
        String sql = """
                INSERT INTO carico_core.bpm_riga (id_bpm, riga, ordine, posizione, schedulazione, materiale, descrizione,
                    quantita, unita_misura, imballo_esito, imballo_origine, imballo_codice, imballo_qta,
                    imballo_per_pallet, imballo_tipo_pallet, imballo_tara_kg, pallet_tara_kg, imballo_motivo,
                    stima_imballi, stima_pallet, stima_netto_kg, stima_lordo_kg)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""";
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
            ps.setString(10, esito == null ? null : esito instanceof EsitoImballo.Risolto ? "R"
                    : esito instanceof EsitoImballo.Eccezione ? "E" : "M");
            ps.setString(11, esito instanceof EsitoImballo.Risolto ris
                    ? (ris.origine() == EsitoImballo.Origine.SPECIFICO ? "S" : "G") : null);
            ps.setString(12, imb != null ? imb.codice() : esito instanceof EsitoImballo.Eccezione ecc ? ecc.codice() : null);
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
            ps.executeUpdate();
        }
        if (r.imballo().orElse(null) instanceof EsitoImballo.Eccezione ecc) {
            inserisciPartiImballo(c, idBpm, r.riga(), ecc);
        }
    }

    /** Parti dell'imballo di eccezione della riga (0.3). */
    private void inserisciPartiImballo(Connection c, long idBpm, int riga, EsitoImballo.Eccezione ecc) throws SQLException {
        String sql = """
                INSERT INTO carico_core.bpm_riga_imballo (id_bpm, riga, parte, collo, bancale, quantita_per_collo,
                    colli_per_bancale, tara_collo_kg, tara_bancale_kg, quantita)
                VALUES (?,?,?,?,?,?,?,?,?,?)""";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int n = 0;
            for (EsitoImballo.Parte p : ecc.parti()) {
                Imballo i = p.imballo();
                ps.setLong(1, idBpm);
                ps.setInt(2, riga);
                ps.setInt(3, ++n);
                ps.setString(4, i.collo() != null ? i.collo() : i.codice());
                ps.setString(5, i.tipoPallet() == null ? "" : i.tipoPallet());
                ps.setBigDecimal(6, i.quantitaPerImballo());
                ps.setInt(7, i.imballiPerPallet());
                ps.setBigDecimal(8, i.taraImballoKg());
                ps.setBigDecimal(9, i.taraPalletKg());
                ps.setBigDecimal(10, p.quantita());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private void inserisciPartita(Connection c, long idBpm, int riga, PartitaBpm p) throws SQLException {
        String sql = """
                INSERT INTO carico_core.bpm_partita (id_bpm, riga, partita, quantita, disponibile_stock_e)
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
        String sql = "DELETE FROM carico_core.bpm WHERE id_viaggio = ? AND NOT (id_bpm = ANY (?))";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, idViaggio);
            ps.setArray(2, c.createArrayOf("bigint", presenti.toArray()));
            ps.executeUpdate();
        }
    }

    private void salvaColli(Connection c, Viaggio v, long idViaggio) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM carico_core.collo WHERE id_viaggio = ?")) {
            ps.setLong(1, idViaggio);
            ps.executeUpdate();
        }
        String sql = """
                INSERT INTO carico_core.collo (id_viaggio, id_collo, id_bpm, riga, partita, quantita, peso_lordo_kg,
                    caricato_il, peso_dichiarato)
                VALUES (?,?,?,?,?,?,?,?,?)""";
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
                ps.setBoolean(9, k.pesoDichiarato());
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
        String sql = "SELECT id_viaggio FROM carico_core.viaggio WHERE societa = ? AND stato = ? ORDER BY data_carico, id_viaggio";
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

    @Override
    public Riepilogo riepilogo(String societa) {
        String perStato = "SELECT stato, count(*) FROM carico_core.viaggio WHERE societa = ? GROUP BY stato";
        String um = """
                SELECT count(DISTINCT v.id_viaggio) FROM carico_core.viaggio v
                  JOIN carico_core.bpm b ON b.id_viaggio = v.id_viaggio
                 WHERE v.societa = ? AND v.stato = ? AND b.consegna IS NOT NULL AND NOT b.uscita_merci""";
        String fo = """
                SELECT count(DISTINCT v.id_viaggio) FROM carico_core.viaggio v
                  JOIN carico_core.bpm b ON b.id_viaggio = v.id_viaggio
                 WHERE v.societa = ? AND b.consegna IS NOT NULL AND (v.fo_esito IS NULL OR v.fo_esito = 'IN_CORSO')""";
        try (Connection c = dataSource.getConnection()) {
            java.util.Map<StatoCarico, Integer> m = new java.util.EnumMap<>(StatoCarico.class);
            try (PreparedStatement ps = c.prepareStatement(perStato)) {
                ps.setString(1, societa);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        m.put(StatoCarico.daCodice(rs.getInt(1)), rs.getInt(2));
                    }
                }
            }
            int nUm, nFo;
            try (PreparedStatement ps = c.prepareStatement(um)) {
                ps.setString(1, societa);
                ps.setInt(2, StatoCarico.SPEDITO.codice());
                try (ResultSet rs = ps.executeQuery()) { rs.next(); nUm = rs.getInt(1); }
            }
            try (PreparedStatement ps = c.prepareStatement(fo)) {
                ps.setString(1, societa);
                try (ResultSet rs = ps.executeQuery()) { rs.next(); nFo = rs.getInt(1); }
            }
            return new Riepilogo(m, nUm, nFo);
        } catch (SQLException e) {
            throw new PersistenzaException("Riepilogo dei Viaggi non letto", e);
        }
    }

    @Override
    public List<Viaggio> conOrdineTrasportoDaCreare(String societa) {
        String sql = """
                SELECT DISTINCT v.id_viaggio, v.data_carico FROM carico_core.viaggio v
                  JOIN carico_core.bpm b ON b.id_viaggio = v.id_viaggio
                 WHERE v.societa = ? AND b.consegna IS NOT NULL AND (v.fo_esito IS NULL OR v.fo_esito = 'IN_CORSO')
                 ORDER BY v.data_carico, v.id_viaggio""";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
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
            throw new PersistenzaException("Lettura Viaggi con ordine di trasporto da creare fallita", e);
        }
    }

    @Override
    public List<Viaggio> conUscitaMerciDaRegistrare(String societa) {
        String sql = """
                SELECT DISTINCT v.id_viaggio, v.data_carico FROM carico_core.viaggio v
                  JOIN carico_core.bpm b ON b.id_viaggio = v.id_viaggio
                 WHERE v.societa = ? AND v.stato = ? AND b.consegna IS NOT NULL AND NOT b.uscita_merci
                 ORDER BY v.data_carico, v.id_viaggio""";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setInt(2, StatoCarico.SPEDITO.codice());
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
            throw new PersistenzaException("Lettura Viaggi con uscita merci da registrare fallita", e);
        }
    }

    @Override
    public boolean elimina(String societa, long idViaggio) {
        // BPM, righe, partite e colli cadono in cascata (ON DELETE CASCADE nello schema)
        String sql = "DELETE FROM carico_core.viaggio WHERE societa = ? AND id_viaggio = ?";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setLong(2, idViaggio);
            return ps.executeUpdate() == 1;
        } catch (SQLException e) {
            throw new PersistenzaException("Cancellazione del Viaggio " + idViaggio + " fallita", e);
        }
    }

    @Override
    public java.util.Set<String> consegneDelFlusso(String societa, java.util.Collection<String> consegne) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (consegne.isEmpty()) {
            return out;
        }
        String sql = "SELECT consegna FROM carico_core.bpm WHERE societa = ? AND consegna = ANY (?)";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setArray(2, c.createArrayOf("varchar", consegne.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
            return out;
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura delle consegne del flusso fallita", e);
        }
    }

    @Override
    public List<Impegno> impegniAperti(String societa) {
        String sql = "SELECT v.id_viaggio, r.ordine, r.posizione, r.schedulazione, p.partita, p.quantita, v.stato"
                + " FROM carico_core.viaggio v"
                + " JOIN carico_core.bpm b ON b.id_viaggio = v.id_viaggio"
                + " JOIN carico_core.bpm_riga r ON r.id_bpm = b.id_bpm"
                + " LEFT JOIN carico_core.bpm_partita p ON p.id_bpm = r.id_bpm AND p.riga = r.riga"
                + " WHERE v.societa = ? AND v.stato <> ?"
                + " ORDER BY v.id_viaggio, r.ordine, r.posizione, r.schedulazione, p.partita";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, societa);
            ps.setInt(2, StatoCarico.SPEDITO.codice());
            List<Impegno> risultato = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    risultato.add(new Impegno(rs.getLong(1),
                            new RiferimentoSchedulazione(rs.getString(2), rs.getString(3), rs.getString(4)),
                            rs.getString(5), rs.getBigDecimal(6), StatoCarico.daCodice(rs.getInt(7))));
                }
            }
            return risultato;
        } catch (SQLException e) {
            throw new PersistenzaException("Lettura impegni dei Viaggi aperti fallita", e);
        }
    }

    private Optional<Viaggio> leggiViaggio(Connection c, String societa, long idViaggio) throws SQLException {
        Viaggio v;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico_core.viaggio WHERE societa = ? AND id_viaggio = ?")) {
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
                        rs.getString("container"), sigilli, rs.getBigDecimal("peso_vgm_kg"), rs.getString("paese_targa")));
                v.ripristinaStato(StatoCarico.daCodice(rs.getInt("stato")));
                java.sql.Timestamp creato = rs.getTimestamp("creato_il");
                v.ripristinaCreatoIl(creato == null ? null : creato.toLocalDateTime().toLocalDate());
                v.impostaConduzione(Conduzione.valueOf(rs.getString("conduzione")));
                java.sql.Time oc = rs.getTime("ora_carico");
                int of = rs.getInt("ore_finestra");
                v.impostaFinestraCarico(oc == null ? null : oc.toLocalTime(), rs.wasNull() ? null : of);
                v.impostaNoteTrasporto(rs.getString("note_trasporto"));
                java.sql.Timestamp rtIl = rs.getTimestamp("rt_emessa_il");
                if (rtIl != null && rs.getString("rt_impronta") != null) {
                    v.impostaRichiestaTrasporto(new Viaggio.RichiestaTrasportoEmessa(rs.getInt("rt_revisione"),
                            rtIl.toLocalDateTime(), rs.getString("rt_impronta")));
                }
                String esitoFo = rs.getString("fo_esito");
                if (esitoFo != null) {
                    v.impostaOrdineTrasporto(new OrdineTrasporto(rs.getString("fo_numero"), rs.getString("fo_uuid"),
                            OrdineTrasporto.Esito.valueOf(esitoFo), rs.getString("fo_nota")));
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico_core.bpm WHERE id_viaggio = ? ORDER BY sequenza, id_bpm")) {
            ps.setLong(1, idViaggio);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Bpm b = new Bpm(rs.getString("societa"), rs.getString("committente"), rs.getString("destinatario"));
                    b.assegnaId(rs.getLong("id_bpm"));
                    b.assegnaViaggio(idViaggio);
                    b.impostaStatoComposizione(StatoComposizione.valueOf(rs.getString("stato_composizione")));
                    b.ripristinaStatoPreparazione(StatoPreparazione.daCodice(rs.getInt("stato_preparazione")));
                    b.impostaNote(rs.getString("nota1"), rs.getString("nota2"));
                    b.ripristinaConsegna(rs.getString("consegna"), rs.getBoolean("uscita_merci"));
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
        Map<Integer, Object[]> eccezioniDaLeggere = new java.util.HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico_core.bpm_riga WHERE id_bpm = ? ORDER BY riga")) {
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
                        } else if ("E".equals(esito)) {
                            e = null;   // le parti si leggono dopo, da bpm_riga_imballo
                        } else {
                            e = new EsitoImballo.Mancante(rs.getString("imballo_motivo"));
                        }
                        StimaCarico st = null;
                        BigDecimal netto = rs.getBigDecimal("stima_netto_kg");
                        if (netto != null) {
                            st = new StimaCarico(rs.getInt("stima_imballi"), rs.getInt("stima_pallet"), netto,
                                    Optional.ofNullable(rs.getBigDecimal("stima_lordo_kg")));
                        }
                        if (e != null) {
                            r.impostaImballo(e, st);
                        } else {
                            eccezioniDaLeggere.put(r.riga(), new Object[] {r, st});
                        }
                    }
                    b.righe().add(r);
                }
            }
        }
        if (!eccezioniDaLeggere.isEmpty()) {
            leggiPartiImballo(c, idBpm, eccezioniDaLeggere);
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico_core.bpm_partita WHERE id_bpm = ? ORDER BY riga, partita")) {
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

    /** Imballi di eccezione delle righe del BPM (0.3). */
    private void leggiPartiImballo(Connection c, long idBpm, Map<Integer, Object[]> righe) throws SQLException {
        Map<Integer, List<EsitoImballo.Parte>> parti = new java.util.HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico_core.bpm_riga_imballo WHERE id_bpm = ? ORDER BY riga, parte")) {
            ps.setLong(1, idBpm);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String collo = rs.getString("collo");
                    String bancale = rs.getString("bancale");
                    Imballo i = new Imballo(collo + bancale, rs.getBigDecimal("quantita_per_collo"),
                            rs.getInt("colli_per_bancale"), bancale, rs.getBigDecimal("tara_collo_kg"),
                            rs.getBigDecimal("tara_bancale_kg"), collo);
                    parti.computeIfAbsent(rs.getInt("riga"), k -> new ArrayList<>())
                            .add(new EsitoImballo.Parte(i, rs.getBigDecimal("quantita")));
                }
            }
        }
        righe.forEach((riga, rs) -> {
            RigaBpm r = (RigaBpm) rs[0];
            List<EsitoImballo.Parte> p = parti.get(riga);
            r.impostaImballo(p == null || p.isEmpty()
                    ? new EsitoImballo.Mancante("Parti dell'imballo di eccezione non trovate")
                    : new EsitoImballo.Eccezione(p), (StimaCarico) rs[1]);
        });
    }

    private void leggiColli(Connection c, Viaggio v) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM carico_core.collo WHERE id_viaggio = ? ORDER BY caricato_il, id_collo")) {
            ps.setLong(1, v.id().orElseThrow());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp ts = rs.getTimestamp("caricato_il");
                    v.colli().add(new Collo(rs.getString("id_collo"), rs.getLong("id_bpm"), rs.getInt("riga"),
                            rs.getString("partita"), rs.getBigDecimal("quantita"), rs.getBigDecimal("peso_lordo_kg"),
                            ts == null ? null : ts.toInstant(), rs.getBoolean("peso_dichiarato")));
                }
            }
        }
    }
}
