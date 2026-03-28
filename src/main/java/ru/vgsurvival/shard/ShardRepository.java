package ru.vgsurvival.shard;

import ru.vgsurvival.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * MySQL-backed persistence for player shard balances.
 *
 * Schema:
 * <pre>
 *   player_shards (player_id VARCHAR(36) PK, balance BIGINT DEFAULT 0)
 * </pre>
 *
 * Balance is floored at 0 on every write — players can never go below zero.
 */
public final class ShardRepository {

    private final DatabaseManager db;
    private final Logger          log;

    public ShardRepository(DatabaseManager db, Logger log) {
        this.db  = db;
        this.log = log;
        initialize();
    }

    // -- Schema ---------------------------------------------------------------

    private void initialize() {
        try (Connection conn = db.getConnection();
             Statement  stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS player_shards (
                        player_id VARCHAR(36)  NOT NULL,
                        balance   BIGINT       NOT NULL DEFAULT 0,
                        PRIMARY KEY (player_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS shard_transactions (
                        id         INT          NOT NULL AUTO_INCREMENT,
                        player_id  VARCHAR(36)  NOT NULL,
                        amount     BIGINT       NOT NULL,
                        reason     VARCHAR(255) NOT NULL,
                        created_at BIGINT       NOT NULL,
                        PRIMARY KEY (id),
                        INDEX idx_st_player (player_id),
                        INDEX idx_st_time   (created_at DESC)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
        } catch (SQLException e) {
            log.severe("[Shards] Failed to initialize tables: " + e.getMessage());
        }
    }

    // -- Read -----------------------------------------------------------------

    public long getBalance(UUID playerId) {
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT balance FROM player_shards WHERE player_id = ?")) {
            ps.setString(1, playerId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong("balance") : 0L;
            }
        } catch (SQLException e) {
            log.warning("[Shards] getBalance error: " + e.getMessage());
            return 0L;
        }
    }

    // -- Write ----------------------------------------------------------------

    /**
     * Add {@code delta} to the player's balance and log the transaction.
     * Balance is clamped to ≥ 0 in the database.
     *
     * @param reason human-readable description (stored in transaction log)
     * @return the new balance after the change
     */
    public long addBalance(UUID playerId, long delta, String reason) {
        String id = playerId.toString();
        try (Connection conn = db.getConnection()) {
            // 1. Upsert balance
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO player_shards (player_id, balance) VALUES (?, 0) "
                    + "ON DUPLICATE KEY UPDATE "
                    + "balance = GREATEST(0, balance + ?)")) {
                ps.setString(1, id);
                ps.setLong(2, delta);
                ps.executeUpdate();
            }
            // 2. Log transaction
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO shard_transactions (player_id, amount, reason, created_at) "
                    + "VALUES (?, ?, ?, ?)")) {
                ps.setString(1, id);
                ps.setLong  (2, delta);
                ps.setString(3, reason != null ? reason : "");
                ps.setLong  (4, Instant.now().toEpochMilli());
                ps.executeUpdate();
            }
            return getBalanceOn(conn, id);
        } catch (SQLException e) {
            log.warning("[Shards] addBalance error: " + e.getMessage());
            return getBalance(playerId);
        }
    }

    // -- Leaderboard ----------------------------------------------------------

    /**
     * Returns up to {@code limit} players sorted by balance descending.
     */
    public List<Map.Entry<UUID, Long>> getTopPlayers(int limit) {
        List<Map.Entry<UUID, Long>> result = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT player_id, balance FROM player_shards "
                     + "ORDER BY balance DESC LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new AbstractMap.SimpleEntry<>(
                            UUID.fromString(rs.getString("player_id")),
                            rs.getLong("balance")));
                }
            }
        } catch (SQLException e) {
            log.warning("[Shards] getTopPlayers error: " + e.getMessage());
        }
        return result;
    }

    // -- Transaction history --------------------------------------------------

    /**
     * Returns the last {@code limit} transactions for {@code playerId},
     * newest first.
     */
    public List<ShardTransaction> getTransactions(UUID playerId, int limit) {
        List<ShardTransaction> result = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT amount, reason, created_at FROM shard_transactions "
                     + "WHERE player_id = ? ORDER BY created_at DESC LIMIT ?")) {
            ps.setString(1, playerId.toString());
            ps.setInt   (2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new ShardTransaction(
                            rs.getLong  ("amount"),
                            rs.getString("reason"),
                            Instant.ofEpochMilli(rs.getLong("created_at"))));
                }
            }
        } catch (SQLException e) {
            log.warning("[Shards] getTransactions error: " + e.getMessage());
        }
        return result;
    }

    // -- Helpers --------------------------------------------------------------

    private long getBalanceOn(Connection conn, String playerId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT balance FROM player_shards WHERE player_id = ?")) {
            ps.setString(1, playerId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong("balance") : 0L;
            }
        }
    }
}
