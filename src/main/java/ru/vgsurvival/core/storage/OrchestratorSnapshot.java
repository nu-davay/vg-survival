package ru.vgsurvival.core.storage;

import java.util.HashMap;
import java.util.Map;

/**
 * JSON-serialisable snapshot of orchestrator state saved on every phase
 * transition and on plugin disable. Used to restore state after a restart.
 */
public final class OrchestratorSnapshot {

    /** ID of the last event that completed; {@code null} if none. */
    public String lastEventId;

    /** eventId → cooldown-expiry epoch-milliseconds. */
    public Map<String, Long> cooldownExpiry = new HashMap<>();

    public OrchestratorSnapshot() {}

    public OrchestratorSnapshot(String lastEventId, Map<String, Long> cooldownExpiry) {
        this.lastEventId    = lastEventId;
        this.cooldownExpiry = cooldownExpiry;
    }
}
