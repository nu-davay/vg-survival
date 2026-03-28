package ru.vgsurvival.api.storage;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;

/**
 * Read-only DTO for per-player event statistics loaded from MySQL.
 * Mutation happens directly in {@link ru.vgsurvival.core.storage.StorageService}.
 */
public final class PlayerEventStats {

    private final UUID                 playerId;
    private final int                  totalParticipations;
    private final int                  totalVotesCast;
    private final Map<String, Integer> participationsByEvent;

    public PlayerEventStats(UUID playerId,
                            int totalParticipations,
                            int totalVotesCast,
                            Map<String, Integer> participationsByEvent) {
        this.playerId              = playerId;
        this.totalParticipations   = totalParticipations;
        this.totalVotesCast        = totalVotesCast;
        this.participationsByEvent = Collections.unmodifiableMap(participationsByEvent);
    }

    public UUID                 getPlayerId()              { return playerId; }
    public int                  getTotalParticipations()   { return totalParticipations; }
    public int                  getTotalVotesCast()        { return totalVotesCast; }
    public Map<String, Integer> getParticipationsByEvent() { return participationsByEvent; }
}
