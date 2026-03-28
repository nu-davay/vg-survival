package ru.vgsurvival.events.judgment;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-session anti-farm tracker for the Judgment Hour event.
 *
 * Priority of checks (highest to lowest):
 * <ol>
 *   <li><b>Consecutive</b> — last victim of this killer is the same player → NONE</li>
 *   <li><b>5-minute cooldown</b> — same victim killed less than 5 min ago → NONE</li>
 *   <li><b>15-minute penalty</b> — same victim killed between 5–15 min ago → HALF</li>
 *   <li>Otherwise → FULL reward</li>
 * </ol>
 */
public final class KillTracker {

    public enum KillReward { FULL, HALF, NONE }

    private static final Duration COOLDOWN_NONE = Duration.ofMinutes(5);
    private static final Duration COOLDOWN_HALF = Duration.ofMinutes(15);

    /** killer → last victim (for consecutive check). */
    private final Map<UUID, UUID>              lastVictim   = new HashMap<>();
    /** killer → (victim → time of last kill). */
    private final Map<UUID, Map<UUID, Instant>> killHistory = new HashMap<>();

    // -------------------------------------------------------------------------

    /**
     * Determine the reward type for a kill of {@code victim} by {@code killer}.
     * Call {@link #recordKill} <em>after</em> this to update history.
     */
    public KillReward evaluate(UUID killer, UUID victim) {
        // 1. Consecutive check
        if (victim.equals(lastVictim.get(killer))) {
            return KillReward.NONE;
        }

        // 2 & 3. Time-based checks
        Map<UUID, Instant> history = killHistory.get(killer);
        if (history != null) {
            Instant last = history.get(victim);
            if (last != null) {
                Duration since = Duration.between(last, Instant.now());
                if (since.compareTo(COOLDOWN_NONE) < 0) return KillReward.NONE;
                if (since.compareTo(COOLDOWN_HALF) < 0) return KillReward.HALF;
            }
        }

        return KillReward.FULL;
    }

    /** Record that {@code killer} killed {@code victim}. Must be called after {@link #evaluate}. */
    public void recordKill(UUID killer, UUID victim) {
        lastVictim.put(killer, victim);
        killHistory.computeIfAbsent(killer, k -> new HashMap<>())
                   .put(victim, Instant.now());
    }

    public void clear() {
        lastVictim.clear();
        killHistory.clear();
    }
}
