package ru.vgsurvival.events.endcontrol;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-session leaderboard tracker for the End Control event.
 * Tracks points, kills, deaths and max kill streak per player.
 *
 * Points here represent only the delta earned during this event run,
 * not the player's total shard balance.
 */
public final class EndControlSessionStats {

    private final Map<UUID, Long>    points    = new LinkedHashMap<>();
    private final Map<UUID, Integer> kills     = new HashMap<>();
    private final Map<UUID, Integer> deaths    = new HashMap<>();
    private final Map<UUID, Integer> maxStreak = new HashMap<>();

    // -------------------------------------------------------------------------

    public void addPoints(UUID uuid, long pts) {
        if (pts != 0) points.merge(uuid, pts, Long::sum);
    }

    /**
     * Record a kill that earned {@code bonus} points for the killer.
     * Also adds the bonus to the point total.
     */
    public void recordKill(UUID killer, long bonus) {
        kills.merge(killer, 1, Integer::sum);
        addPoints(killer, bonus);
    }

    public void recordDeath(UUID uuid) {
        deaths.merge(uuid, 1, Integer::sum);
        points.putIfAbsent(uuid, 0L);
    }

    public void updateMaxStreak(UUID uuid, int streak) {
        maxStreak.merge(uuid, streak, Integer::max);
    }

    // -------------------------------------------------------------------------

    public long getPoints(UUID uuid) {
        return points.getOrDefault(uuid, 0L);
    }

    /**
     * Returns the UUID of the current leader (most points), or empty if nobody
     * has scored yet.
     */
    public Optional<UUID> getLeader() {
        return points.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() > 0)
                .map(Map.Entry::getKey);
    }

    public boolean isEmpty() { return points.isEmpty(); }

    /**
     * Returns all participants sorted by points descending.
     */
    public List<PlayerResult> getLeaderboard() {
        return points.entrySet().stream()
                .map(e -> new PlayerResult(
                        e.getKey(),
                        e.getValue(),
                        kills    .getOrDefault(e.getKey(), 0),
                        deaths   .getOrDefault(e.getKey(), 0),
                        maxStreak.getOrDefault(e.getKey(), 0)))
                .sorted(Comparator.comparingLong(PlayerResult::points).reversed())
                .toList();
    }

    // -------------------------------------------------------------------------

    public record PlayerResult(
            UUID playerId,
            long points,
            int  kills,
            int  deaths,
            int  maxStreak
    ) {}
}
