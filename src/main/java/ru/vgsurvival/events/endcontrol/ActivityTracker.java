package ru.vgsurvival.events.endcontrol;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks the timestamp of each player's last "activity" (movement or combat).
 *
 * A player is considered active if they performed an activity within
 * {@code timeoutSeconds} seconds. Inactive/AFK players do not receive
 * zone control points.
 */
public final class ActivityTracker {

    private final long                 timeoutSeconds;
    private final Map<UUID, Instant>   lastActivity = new ConcurrentHashMap<>();

    public ActivityTracker(long timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    // -------------------------------------------------------------------------

    /** Record an activity event for {@code uuid} (movement or combat hit). */
    public void recordActivity(UUID uuid) {
        lastActivity.put(uuid, Instant.now());
    }

    /**
     * Returns {@code true} if the player performed an activity within
     * the configured timeout window.
     */
    public boolean isActive(UUID uuid) {
        Instant last = lastActivity.get(uuid);
        if (last == null) return false;
        return Duration.between(last, Instant.now()).getSeconds() < timeoutSeconds;
    }

    public void clear() { lastActivity.clear(); }
}
