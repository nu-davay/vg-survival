package ru.vgsurvival.events.endcontrol;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks consecutive kill streaks per player within an event session.
 *
 * Streak resets to 0 when the player dies.
 * Call {@link #recordKill} after a kill and {@link #recordDeath} on death.
 */
public final class KillStreakTracker {

    private final Map<UUID, Integer> streaks = new HashMap<>();

    // -------------------------------------------------------------------------

    /**
     * Increment the kill streak for {@code killer}.
     *
     * @return the new streak value after this kill
     */
    public int recordKill(UUID killer) {
        return streaks.merge(killer, 1, Integer::sum);
    }

    /** Reset the streak for {@code player} (called on death). */
    public void recordDeath(UUID player) {
        streaks.remove(player);
    }

    public int getStreak(UUID uuid) {
        return streaks.getOrDefault(uuid, 0);
    }

    public void clear() { streaks.clear(); }
}
