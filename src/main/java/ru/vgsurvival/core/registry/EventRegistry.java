package ru.vgsurvival.core.registry;

import ru.vgsurvival.api.event.GameEvent;

import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Central registry for all {@link GameEvent} implementations.
 *
 * Responsibilities:
 * <ul>
 *   <li>Register and look up events by ID.</li>
 *   <li>Track per-event cooldown expiry timestamps.</li>
 *   <li>Produce the list of events eligible for a given voting round,
 *       respecting cooldowns, online-player minimums and the
 *       consecutive-run restriction.</li>
 * </ul>
 */
public final class EventRegistry {

    /** Registration order is preserved for stable iteration. */
    private final Map<String, GameEvent> events         = new LinkedHashMap<>();
    private final Map<String, Instant>   cooldownExpiry = new HashMap<>();

    // -- Registration ---------------------------------------------------------

    public void register(GameEvent event) {
        String id = event.getMeta().getId();
        if (events.containsKey(id)) {
            throw new IllegalArgumentException("Event already registered: " + id);
        }
        events.put(id, event);
    }

    /** Remove all registered events (cooldowns are preserved). Used during config reload. */
    public void clearEvents() {
        events.clear();
    }

    // -- Lookup ---------------------------------------------------------------

    public Optional<GameEvent> get(String id)  { return Optional.ofNullable(events.get(id)); }
    public Collection<GameEvent> getAll()       { return Collections.unmodifiableCollection(events.values()); }

    // -- Eligibility ----------------------------------------------------------

    /**
     * Return every event that can participate in the next voting round.
     *
     * An event is excluded when:
     * <ul>
     *   <li>Its cooldown has not yet expired.</li>
     *   <li>The server has fewer online players than {@code minPlayers}.</li>
     *   <li>{@code allowConsecutive == false} and this event was the last one run.</li>
     * </ul>
     *
     * @param onlinePlayers current number of online players
     * @param lastEventId   ID of the event that ran most recently, or {@code null}
     */
    public List<GameEvent> getEligible(int onlinePlayers, String lastEventId) {
        return events.values().stream()
                .filter(e -> !isOnCooldown(e.getMeta().getId()))
                .filter(e -> e.getMeta().getMinPlayers() <= onlinePlayers)
                .filter(e -> e.getMeta().isAllowConsecutive()
                          || !e.getMeta().getId().equals(lastEventId))
                .toList();
    }

    // -- Cooldowns ------------------------------------------------------------

    public boolean isOnCooldown(String eventId) {
        Instant expiry = cooldownExpiry.get(eventId);
        return expiry != null && Instant.now().isBefore(expiry);
    }

    public Optional<Instant> getCooldownExpiry(String eventId) {
        return Optional.ofNullable(cooldownExpiry.get(eventId));
    }

    public void setCooldownUntil(String eventId, Instant expiry) {
        cooldownExpiry.put(eventId, expiry);
    }

    public void clearCooldown(String eventId) { cooldownExpiry.remove(eventId); }

    /** Snapshot of all active cooldowns for persistence. */
    public Map<String, Instant> getCooldowns() {
        return Collections.unmodifiableMap(cooldownExpiry);
    }
}
