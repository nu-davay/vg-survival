package ru.vgsurvival.core.voting;

import ru.vgsurvival.api.voting.VoteOption;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Holds the current voting state — always open, no state machine.
 *
 * Voting is permanent while the orchestrator is in IDLE phase.
 * Votes from offline players are removed on quit; threshold is checked after each vote.
 *
 * Thread-safety: all calls must be made on the main server thread.
 */
public final class VotingSession {

    private List<VoteOption> options = List.of();

    /** playerId → eventId; preserves insertion order for reproducible tie-breaking. */
    private final Map<UUID, String> votes = new LinkedHashMap<>();

    // -------------------------------------------------------------------------

    /** Set the available options for this voting session. */
    public void setOptions(List<VoteOption> options) {
        this.options = List.copyOf(options);
    }

    /**
     * Cast (or attempt to cast) a vote for {@code eventId}.
     *
     * @return {@code true} if the vote was accepted;
     *         {@code false} if the player already voted or {@code eventId} is not on the ballot
     */
    public boolean castVote(UUID playerId, String eventId) {
        if (votes.containsKey(playerId)) return false;
        boolean valid = options.stream().anyMatch(o -> o.eventId().equals(eventId));
        if (!valid) return false;
        votes.put(playerId, eventId);
        return true;
    }

    /** Remove a single player's vote (e.g., on disconnect). */
    public void removeVote(UUID playerId) {
        votes.remove(playerId);
    }

    /** Prune votes from players whose UUIDs are not in {@code onlineIds}. */
    public void removeOfflineVotes(Collection<UUID> onlineIds) {
        votes.keySet().retainAll(onlineIds);
    }

    /**
     * Check if any option has reached the vote threshold.
     *
     * @param required minimum votes needed to win
     * @return the winning eventId (highest count ≥ required), or {@code null} if threshold not met
     */
    public String checkThreshold(int required) {
        final int threshold = required <= 0 ? 1 : required;
        Map<String, Integer> counts = buildCounts();
        return counts.entrySet().stream()
                .filter(e -> e.getValue() >= threshold)
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    /**
     * Returns the eventId with the most votes regardless of threshold,
     * or {@code null} if no votes have been cast.
     */
    public String getLeader() {
        return buildCounts().entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() > 0)
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    /**
     * Update the available options without clearing votes.
     * Votes for events no longer on the ballot are removed.
     */
    public void refreshOptions(List<VoteOption> newOptions) {
        this.options = List.copyOf(newOptions);
        Set<String> validIds = newOptions.stream()
                .map(VoteOption::eventId)
                .collect(java.util.stream.Collectors.toSet());
        votes.entrySet().removeIf(e -> !validIds.contains(e.getValue()));
    }

    /** Clear all votes but keep the options (for reuse after cooldown). */
    public void reset() {
        votes.clear();
    }

    // -------------------------------------------------------------------------

    public boolean          hasVoted(UUID playerId) { return votes.containsKey(playerId); }
    public List<VoteOption> getOptions()            { return options; }
    public int              getTotalVotes()         { return votes.size(); }

    public int getVoteCount(String eventId) {
        return (int) votes.values().stream().filter(eventId::equals).count();
    }

    // -------------------------------------------------------------------------

    private Map<String, Integer> buildCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (VoteOption opt : options) counts.put(opt.eventId(), 0);
        for (String v : votes.values()) counts.merge(v, 1, Integer::sum);
        return counts;
    }
}
