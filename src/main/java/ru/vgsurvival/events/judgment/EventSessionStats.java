package ru.vgsurvival.events.judgment;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks per-player shard gains/losses, kills and deaths within a single
 * Judgment Hour session. Used to build the end-of-event leaderboard.
 *
 * Shard changes recorded here reflect only the delta earned/lost during
 * this event — not the player's total balance.
 */
public final class EventSessionStats {

    private final Map<UUID, Long>    shardsNet = new LinkedHashMap<>();
    private final Map<UUID, Integer> kills     = new HashMap<>();
    private final Map<UUID, Integer> deaths    = new HashMap<>();

    // -------------------------------------------------------------------------

    public void addShards(UUID playerId, long amount) {
        shardsNet.merge(playerId, amount, Long::sum);
    }

    public void recordKill(UUID playerId) {
        kills.merge(playerId, 1, Integer::sum);
    }

    public void recordDeath(UUID playerId) {
        deaths.merge(playerId, 1, Integer::sum);
        // Ensure the player appears in the standings even with 0 shard changes
        shardsNet.putIfAbsent(playerId, 0L);
    }

    // -------------------------------------------------------------------------

    /**
     * Returns the per-player results sorted by shards earned descending.
     */
    public List<PlayerResult> getLeaderboard() {
        return shardsNet.entrySet().stream()
                .map(e -> new PlayerResult(
                        e.getKey(),
                        e.getValue(),
                        kills.getOrDefault(e.getKey(), 0),
                        deaths.getOrDefault(e.getKey(), 0)))
                .sorted(Comparator.comparingLong(PlayerResult::shardsNet).reversed())
                .toList();
    }

    public boolean isEmpty() { return shardsNet.isEmpty(); }

    // -------------------------------------------------------------------------

    public record PlayerResult(UUID playerId, long shardsNet, int kills, int deaths) {}
}
