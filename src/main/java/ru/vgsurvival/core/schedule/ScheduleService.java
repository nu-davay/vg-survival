package ru.vgsurvival.core.schedule;

import org.bukkit.scheduler.BukkitTask;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.core.orchestrator.EventOrchestrator;
import ru.vgsurvival.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Logger;

/**
 * Manages the event auto-start schedule.
 *
 * <p>Schedules are persisted in the {@code event_schedule} table.
 * An in-memory cache is kept for the hot path (checked every second).
 *
 * <p>Every second the service compares the current {@code HH:mm} string
 * against all cached entries. When the minute changes and a matching
 * entry is found, {@link EventOrchestrator#adminForceStart} is called
 * on the main thread.
 *
 * <p>Call {@link #start()} after the orchestrator is ready,
 * and {@link #stop()} on plugin disable.
 */
public final class ScheduleService {

    private final VGSurvivalPlugin  plugin;
    private final DatabaseManager   db;
    private final EventOrchestrator orchestrator;
    private final Logger            log;

    /** In-memory snapshot — rebuilt after every mutation. */
    private volatile List<ScheduleEntry> cache = List.of();

    private BukkitTask timerTask;
    private String     lastFiredMinute = "";

    // =========================================================================

    public ScheduleService(VGSurvivalPlugin plugin,
                           DatabaseManager db,
                           EventOrchestrator orchestrator) {
        this.plugin       = plugin;
        this.db           = db;
        this.orchestrator = orchestrator;
        this.log          = plugin.getLogger();
        initialize();
    }

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    /** Start the per-second tick that fires scheduled events. */
    public void start() {
        refreshCache();
        // Run every 20 ticks (1 s) on the main thread
        timerTask = plugin.getServer().getScheduler()
                .runTaskTimer(plugin, this::tick, 20L, 20L);
        log.info("[Schedule] Service started (" + cache.size() + " entries loaded).");
    }

    /** Cancel the ticker task. Safe to call even if never started. */
    public void stop() {
        if (timerTask != null && !timerTask.isCancelled()) {
            timerTask.cancel();
        }
    }

    // -------------------------------------------------------------------------
    // Mutations  (all DB writes go async; cache refreshed afterward)
    // -------------------------------------------------------------------------

    /**
     * Add a new scheduled trigger. Silently ignored if the same
     * (eventId, time) pair already exists.
     *
     * @param eventId event identifier
     * @param time    time-of-day to fire
     */
    public void addEntry(String eventId, LocalTime time) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Connection conn = db.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "INSERT IGNORE INTO event_schedule (event_id, time_hm) VALUES (?, ?)")) {
                ps.setString(1, eventId);
                ps.setString(2, time.format(ScheduleEntry.FMT));
                ps.executeUpdate();
            } catch (SQLException e) {
                log.warning("[Schedule] addEntry error: " + e.getMessage());
            }
            refreshCache();
        });
    }

    /**
     * Remove a specific (eventId, time) entry.
     * @return {@code true} if a row was deleted (found)
     */
    public boolean removeEntry(String eventId, LocalTime time) {
        // We need to know if something was deleted to give feedback to the admin.
        // Run sync for the return value, then update cache async.
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM event_schedule WHERE event_id = ? AND time_hm = ?")) {
            ps.setString(1, eventId);
            ps.setString(2, time.format(ScheduleEntry.FMT));
            int deleted = ps.executeUpdate();
            if (deleted > 0) refreshCacheAsync();
            return deleted > 0;
        } catch (SQLException e) {
            log.warning("[Schedule] removeEntry error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Remove all scheduled entries for {@code eventId}.
     * @return number of removed entries
     */
    public int clearEvent(String eventId) {
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM event_schedule WHERE event_id = ?")) {
            ps.setString(1, eventId);
            int deleted = ps.executeUpdate();
            if (deleted > 0) refreshCacheAsync();
            return deleted;
        } catch (SQLException e) {
            log.warning("[Schedule] clearEvent error: " + e.getMessage());
            return 0;
        }
    }

    // -------------------------------------------------------------------------
    // Queries
    // -------------------------------------------------------------------------

    /** Returns a snapshot of all schedules (safe to iterate). */
    public List<ScheduleEntry> getAll() {
        return cache; // immutable list
    }

    /** Returns schedules for a specific event. */
    public List<ScheduleEntry> getForEvent(String eventId) {
        return cache.stream()
                .filter(e -> e.eventId().equals(eventId))
                .toList();
    }

    // -------------------------------------------------------------------------
    // Internals
    // -------------------------------------------------------------------------

    private void initialize() {
        try (Connection conn = db.getConnection();
             Statement  stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS event_schedule (
                        id       INT         NOT NULL AUTO_INCREMENT,
                        event_id VARCHAR(64) NOT NULL,
                        time_hm  CHAR(5)     NOT NULL,
                        PRIMARY KEY (id),
                        UNIQUE KEY uq_event_time (event_id, time_hm),
                        INDEX idx_es_event (event_id)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
        } catch (SQLException e) {
            log.severe("[Schedule] Failed to initialize table: " + e.getMessage());
        }
    }

    /** Rebuild the in-memory cache from the DB (synchronous). */
    private void refreshCache() {
        List<ScheduleEntry> fresh = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT id, event_id, time_hm FROM event_schedule ORDER BY event_id, time_hm")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String timeStr = rs.getString("time_hm");
                    try {
                        LocalTime t = LocalTime.parse(timeStr, ScheduleEntry.FMT);
                        fresh.add(new ScheduleEntry(rs.getInt("id"), rs.getString("event_id"), t));
                    } catch (DateTimeParseException ex) {
                        log.warning("[Schedule] Skipping malformed time '" + timeStr + "' in DB.");
                    }
                }
            }
        } catch (SQLException e) {
            log.warning("[Schedule] refreshCache error: " + e.getMessage());
        }
        cache = Collections.unmodifiableList(fresh);
    }

    /** Refresh cache from an async thread after a mutation. */
    private void refreshCacheAsync() {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, this::refreshCache);
    }

    /** Called every second on the main thread. */
    private void tick() {
        String currentMinute = LocalTime.now().format(ScheduleEntry.FMT);

        // Only act on the first tick of each new minute
        if (currentMinute.equals(lastFiredMinute)) return;
        lastFiredMinute = currentMinute;

        for (ScheduleEntry entry : cache) {
            if (!entry.timeFormatted().equals(currentMinute)) continue;

            boolean started = orchestrator.adminForceStart(entry.eventId());
            if (started) {
                log.info("[Schedule] Auto-started '" + entry.eventId()
                        + "' at " + currentMinute + ".");
            } else {
                log.info("[Schedule] Skipped auto-start for '" + entry.eventId()
                        + "' at " + currentMinute + " — another event is running.");
            }
        }
    }
}
