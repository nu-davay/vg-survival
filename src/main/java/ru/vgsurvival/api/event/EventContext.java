package ru.vgsurvival.api.event;

import ru.vgsurvival.VGSurvivalPlugin;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mutable runtime context shared between the engine and an event implementation
 * throughout the event's entire lifecycle.
 *
 * Events use {@link #put}/{@link #get} for arbitrary state storage and
 * {@link #addParticipant} to mark players who took part (required for
 * reward distribution and stats).
 */
public final class EventContext {

    private final VGSurvivalPlugin plugin;
    private final GameEvent event;
    private final Instant startedAt = Instant.now();

    private final Set<UUID>          participants = ConcurrentHashMap.newKeySet();
    private final Map<String, Object> data        = new ConcurrentHashMap<>();

    public EventContext(VGSurvivalPlugin plugin, GameEvent event) {
        this.plugin = plugin;
        this.event  = event;
    }

    // -- Accessors ------------------------------------------------------------

    public VGSurvivalPlugin getPlugin()    { return plugin; }
    public GameEvent        getEvent()     { return event; }
    public Instant          getStartedAt() { return startedAt; }

    // -- Participant tracking -------------------------------------------------

    public void addParticipant(UUID uuid) { participants.add(uuid); }

    public Set<UUID> getParticipants() {
        return Collections.unmodifiableSet(participants);
    }

    // -- Arbitrary data store -------------------------------------------------

    public void put(String key, Object value) { data.put(key, value); }

    @SuppressWarnings("unchecked")
    public <T> Optional<T> get(String key, Class<T> type) {
        Object val = data.get(key);
        if (type.isInstance(val)) return Optional.of(type.cast(val));
        return Optional.empty();
    }
}
