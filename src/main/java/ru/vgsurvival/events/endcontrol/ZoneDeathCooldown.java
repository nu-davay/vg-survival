package ru.vgsurvival.events.endcontrol;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Prevents players from instantly rejoining the control zone after death.
 *
 * A player is "on cooldown" for {@code cooldownSeconds} after their last
 * recorded death. While on cooldown they cannot earn zone control points
 * and receive a notification when they attempt to enter the zone.
 */
public final class ZoneDeathCooldown {

    private final long               cooldownSeconds;
    private final Map<UUID, Instant> deathTimes = new ConcurrentHashMap<>();

    public ZoneDeathCooldown(long cooldownSeconds) {
        this.cooldownSeconds = cooldownSeconds;
    }

    // -------------------------------------------------------------------------

    public void recordDeath(UUID uuid) {
        deathTimes.put(uuid, Instant.now());
    }

    public boolean isOnCooldown(UUID uuid) {
        Instant dt = deathTimes.get(uuid);
        if (dt == null) return false;
        return Duration.between(dt, Instant.now()).getSeconds() < cooldownSeconds;
    }

    /** Seconds remaining before the cooldown expires; 0 if not on cooldown. */
    public long getRemainingSeconds(UUID uuid) {
        Instant dt = deathTimes.get(uuid);
        if (dt == null) return 0;
        long elapsed = Duration.between(dt, Instant.now()).getSeconds();
        return Math.max(0, cooldownSeconds - elapsed);
    }

    public void clear() { deathTimes.clear(); }
}
