package ru.vgsurvival.core.storage;

import ru.vgsurvival.api.storage.EventRecord;
import ru.vgsurvival.api.storage.PlayerAggregateStat;
import ru.vgsurvival.api.storage.PlayerEventStats;
import ru.vgsurvival.api.storage.PlayerSessionStat;
import ru.vgsurvival.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * MySQL-backed persistence for:
 * <ul>
 *   <li><b>event_history</b>       — ordered log of completed event runs</li>
 *   <li><b>player_event_stats</b>  — per-player participation and vote counts</li>
 *   <li><b>orchestrator_state</b>  — key/value snapshot (last event, cooldowns)</li>
 * </ul>
 *
 * All methods are synchronous and safe to call on the main server thread via
 * HikariCP's efficient connection pool.
 */
public final class StorageService {

    private final DatabaseManager db;
    private final Logger          log;

    public StorageService(DatabaseManager db, Logger log) {
        this.db  = db;
        this.log = log;
        initialize();
    }

    // =========================================================================
    // Schema
    // =========================================================================

    private void initialize() {
        try (Connection conn = db.getConnection();
             Statement  stmt = conn.createStatement()) {

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS event_history (
                        id                INT          NOT NULL AUTO_INCREMENT,
                        event_id          VARCHAR(64)  NOT NULL,
                        display_name      VARCHAR(255) NOT NULL,
                        started_at        BIGINT       NOT NULL,
                        finished_at       BIGINT       NOT NULL,
                        participant_count INT          NOT NULL DEFAULT 0,
                        force_stopped     TINYINT(1)   NOT NULL DEFAULT 0,
                        PRIMARY KEY (id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS player_event_stats (
                        player_id     VARCHAR(36) NOT NULL,
                        event_id      VARCHAR(64) NOT NULL,
                        participations INT        NOT NULL DEFAULT 0,
                        votes_cast     INT        NOT NULL DEFAULT 0,
                        PRIMARY KEY (player_id, event_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS orchestrator_state (
                        state_key   VARCHAR(128) NOT NULL,
                        state_value TEXT         NOT NULL,
                        PRIMARY KEY (state_key)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);

            // Index for ORDER BY started_at DESC used in getLastRecords()
            stmt.execute("""
                    CREATE INDEX IF NOT EXISTS idx_event_history_started
                        ON event_history (started_at DESC)
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS event_session_stats (
                        id         INT          NOT NULL AUTO_INCREMENT,
                        history_id INT          NOT NULL,
                        event_id   VARCHAR(64)  NOT NULL,
                        player_id  VARCHAR(36)  NOT NULL,
                        kills      INT          NOT NULL DEFAULT 0,
                        deaths     INT          NOT NULL DEFAULT 0,
                        points     BIGINT       NOT NULL DEFAULT 0,
                        max_streak INT          NOT NULL DEFAULT 0,
                        PRIMARY KEY (id),
                        INDEX idx_ess_history (history_id),
                        INDEX idx_ess_player  (player_id),
                        INDEX idx_ess_event   (event_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);

        } catch (SQLException e) {
            log.severe("[Storage] Failed to initialize tables: " + e.getMessage());
        }
    }

    // =========================================================================
    // Event history
    // =========================================================================

    /**
     * Insert an event history record and return the generated {@code id}.
     * Returns {@code -1} on failure.
     */
    public long addRecord(EventRecord record) {
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO event_history "
                     + "(event_id, display_name, started_at, finished_at, participant_count, force_stopped) "
                     + "VALUES (?, ?, ?, ?, ?, ?)",
                     java.sql.Statement.RETURN_GENERATED_KEYS)) {
            ps.setString (1, record.eventId());
            ps.setString (2, record.displayName());
            ps.setLong   (3, record.startedAt().toEpochMilli());
            ps.setLong   (4, record.finishedAt().toEpochMilli());
            ps.setInt    (5, record.participantCount());
            ps.setBoolean(6, record.forceStopped());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : -1L;
            }
        } catch (SQLException e) {
            log.warning("[Storage] addRecord error: " + e.getMessage());
            return -1L;
        }
    }

    /**
     * Persist per-player session statistics for a completed event run.
     * Uses batch insert for efficiency.
     *
     * @param historyId the {@code id} returned by {@link #addRecord}
     * @param eventId   the event identifier
     * @param stats     one entry per participant
     */
    public void saveSessionStats(long historyId, String eventId, List<PlayerSessionStat> stats) {
        if (historyId < 0 || stats.isEmpty()) return;
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO event_session_stats "
                     + "(history_id, event_id, player_id, kills, deaths, points, max_streak) "
                     + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            for (PlayerSessionStat s : stats) {
                ps.setLong  (1, historyId);
                ps.setString(2, eventId);
                ps.setString(3, s.playerId().toString());
                ps.setInt   (4, s.kills());
                ps.setInt   (5, s.deaths());
                ps.setLong  (6, s.points());
                ps.setInt   (7, s.maxStreak());
                ps.addBatch();
            }
            ps.executeBatch();
        } catch (SQLException e) {
            log.warning("[Storage] saveSessionStats error: " + e.getMessage());
        }
    }

    public List<EventRecord> getLastRecords(int n) {
        List<EventRecord> result = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT event_id, display_name, started_at, finished_at, "
                     + "participant_count, force_stopped "
                     + "FROM event_history ORDER BY started_at DESC LIMIT ?")) {
            ps.setInt(1, n);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new EventRecord(
                            rs.getString("event_id"),
                            rs.getString("display_name"),
                            Instant.ofEpochMilli(rs.getLong("started_at")),
                            Instant.ofEpochMilli(rs.getLong("finished_at")),
                            rs.getInt("participant_count"),
                            rs.getBoolean("force_stopped")));
                }
            }
        } catch (SQLException e) {
            log.warning("[Storage] getLastRecords error: " + e.getMessage());
        }
        // getLastRecords returns newest-first; reverse for chronological order
        Collections.reverse(result);
        return result;
    }

    // =========================================================================
    // Player event stats
    // =========================================================================

    /** Increment the participation counter for a player+event combination. */
    public void recordParticipation(UUID playerId, String eventId) {
        upsertStats(playerId.toString(), eventId,
                "participations = participations + 1");
    }

    /** Increment the votes-cast counter for a player+event combination. */
    public void recordVote(UUID playerId, String eventId) {
        upsertStats(playerId.toString(), eventId,
                "votes_cast = votes_cast + 1");
    }

    /**
     * Load full stats for one player.
     * Returns an empty stats object if the player has no records.
     */
    public PlayerEventStats getPlayerStats(UUID playerId) {
        String id = playerId.toString();
        int totalParticipations = 0;
        int totalVotesCast      = 0;
        Map<String, Integer> byEvent = new HashMap<>();

        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT event_id, participations, votes_cast "
                     + "FROM player_event_stats WHERE player_id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int p = rs.getInt("participations");
                    int v = rs.getInt("votes_cast");
                    totalParticipations += p;
                    totalVotesCast      += v;
                    byEvent.put(rs.getString("event_id"), p);
                }
            }
        } catch (SQLException e) {
            log.warning("[Storage] getPlayerStats error: " + e.getMessage());
        }

        return new PlayerEventStats(playerId, totalParticipations, totalVotesCast, byEvent);
    }

    // =========================================================================
    // Aggregate player stats
    // =========================================================================

    /**
     * Returns per-event aggregated statistics for {@code playerId} from
     * {@code event_session_stats}, sorted by total points descending.
     */
    public List<PlayerAggregateStat> getAggregateStats(UUID playerId) {
        List<PlayerAggregateStat> result = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT event_id, "
                     + "COUNT(*)         AS sessions, "
                     + "SUM(kills)       AS total_kills, "
                     + "SUM(deaths)      AS total_deaths, "
                     + "SUM(points)      AS total_points, "
                     + "MAX(max_streak)  AS best_streak "
                     + "FROM event_session_stats "
                     + "WHERE player_id = ? "
                     + "GROUP BY event_id "
                     + "ORDER BY total_points DESC")) {
            ps.setString(1, playerId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new PlayerAggregateStat(
                            rs.getString("event_id"),
                            rs.getInt   ("sessions"),
                            rs.getLong  ("total_points"),
                            rs.getInt   ("total_kills"),
                            rs.getInt   ("total_deaths"),
                            rs.getInt   ("best_streak")));
                }
            }
        } catch (SQLException e) {
            log.warning("[Storage] getAggregateStats error: " + e.getMessage());
        }
        return result;
    }

    // =========================================================================
    // Orchestrator snapshot
    // =========================================================================

    /**
     * Save the orchestrator snapshot.
     * Uses a simple key/value approach:
     * <ul>
     *   <li>{@code last_event_id}         → event ID string</li>
     *   <li>{@code cooldown.<eventId>}    → expiry epoch-millis string</li>
     * </ul>
     */
    public void saveSnapshot(OrchestratorSnapshot snapshot) {
        try (Connection conn = db.getConnection()) {
            // Clear existing snapshot keys
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM orchestrator_state "
                    + "WHERE state_key = 'last_event_id' OR state_key LIKE 'cooldown.%'")) {
                ps.executeUpdate();
            }

            if (snapshot.lastEventId != null) {
                stateSet(conn, "last_event_id", snapshot.lastEventId);
            }

            if (snapshot.cooldownExpiry != null) {
                for (var entry : snapshot.cooldownExpiry.entrySet()) {
                    stateSet(conn, "cooldown." + entry.getKey(),
                            String.valueOf(entry.getValue()));
                }
            }
        } catch (SQLException e) {
            log.warning("[Storage] saveSnapshot error: " + e.getMessage());
        }
    }

    /** Load the orchestrator snapshot. Returns a blank snapshot if none exists. */
    public OrchestratorSnapshot loadSnapshot() {
        OrchestratorSnapshot snap = new OrchestratorSnapshot();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT state_key, state_value FROM orchestrator_state "
                     + "WHERE state_key = 'last_event_id' OR state_key LIKE 'cooldown.%'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String key = rs.getString("state_key");
                String val = rs.getString("state_value");
                if ("last_event_id".equals(key)) {
                    snap.lastEventId = val;
                } else if (key.startsWith("cooldown.")) {
                    String eventId = key.substring("cooldown.".length());
                    try {
                        snap.cooldownExpiry.put(eventId, Long.parseLong(val));
                    } catch (NumberFormatException ignored) {}
                }
            }
        } catch (SQLException e) {
            log.warning("[Storage] loadSnapshot error: " + e.getMessage());
        }
        return snap;
    }

    // =========================================================================
    // Internals
    // =========================================================================

    private void upsertStats(String playerId, String eventId, String onDuplicate) {
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO player_event_stats (player_id, event_id, participations, votes_cast) "
                     + "VALUES (?, ?, 0, 0) ON DUPLICATE KEY UPDATE " + onDuplicate)) {
            ps.setString(1, playerId);
            ps.setString(2, eventId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warning("[Storage] upsertStats error: " + e.getMessage());
        }
    }

    private void stateSet(Connection conn, String key, String value) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO orchestrator_state (state_key, state_value) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE state_value = VALUES(state_value)")) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        }
    }
}
