package ru.vgsurvival.events.judgment;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Tracks cumulative seconds each player spends inside any of the configured
 * active WorldGuard regions. When a player accumulates 60 seconds they are
 * returned by {@link #tick} so the caller can award shards.
 *
 * Time accumulates across region exits — leaving and re-entering does not
 * reset the counter. The counter is simply paused while the player is outside.
 */
public final class RegionPresenceTracker {

    private static final int SECONDS_PER_SHARD = 60;

    private final Set<String> activeRegionIds;
    /** player UUID → accumulated seconds currently in region. */
    private final Map<UUID, Integer> accumulatedSeconds = new HashMap<>();

    public RegionPresenceTracker(Set<String> activeRegionIds) {
        this.activeRegionIds = activeRegionIds;
    }

    // -------------------------------------------------------------------------

    /**
     * Must be called once per second (from {@code onTick}).
     *
     * @return players who just completed another full minute in an active region
     */
    public List<Player> tick(Collection<? extends Player> players) {
        List<Player> rewarded = new ArrayList<>();

        // Create query once per tick, not once per player
        RegionQuery query = activeRegionIds.isEmpty() ? null
                : WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();

        for (Player player : players) {
            if (!isInActiveRegion(player, query)) continue;

            int secs = accumulatedSeconds.merge(player.getUniqueId(), 1, Integer::sum);
            if (secs >= SECONDS_PER_SHARD) {
                // Subtract rather than zero so we don't lose fractional seconds
                accumulatedSeconds.put(player.getUniqueId(), secs - SECONDS_PER_SHARD);
                rewarded.add(player);
            }
        }

        return rewarded;
    }

    public boolean isInActiveRegion(Player player) {
        if (activeRegionIds.isEmpty()) return false;
        RegionQuery query = WorldGuard.getInstance()
                .getPlatform().getRegionContainer().createQuery();
        return isInActiveRegion(player, query);
    }

    private boolean isInActiveRegion(Player player, RegionQuery query) {
        if (query == null) return false;
        ApplicableRegionSet regions =
                query.getApplicableRegions(BukkitAdapter.adapt(player.getLocation()));
        for (ProtectedRegion region : regions) {
            if (activeRegionIds.contains(region.getId())) return true;
        }
        return false;
    }

    public void clear() { accumulatedSeconds.clear(); }
}
