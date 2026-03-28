package ru.vgsurvival.core.voting;

import java.util.Map;

/**
 * Immutable result of a closed {@link VotingSession}.
 *
 * @param winner     eventId of the most-voted option; {@code null} if nobody voted
 * @param voteCounts map of eventId → vote count for every option that was on the ballot
 * @param totalVotes total number of votes cast
 */
public record VotingResult(
        String winner,
        Map<String, Integer> voteCounts,
        int totalVotes
) {
    public int voteCount(String eventId) {
        return voteCounts.getOrDefault(eventId, 0);
    }
}
