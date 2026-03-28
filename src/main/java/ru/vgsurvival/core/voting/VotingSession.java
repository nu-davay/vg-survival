package ru.vgsurvival.core.voting;

import ru.vgsurvival.api.voting.VoteOption;
import ru.vgsurvival.api.voting.VotingState;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * State machine for a single voting round.
 *
 * <pre>
 *   IDLE ──open()──▶ OPEN ──close()──▶ CLOSED
 * </pre>
 *
 * Thread-safety: all calls must be made on the main server thread.
 */
public final class VotingSession {

    private VotingState state = VotingState.IDLE;
    private List<VoteOption> options = List.of();

    /** playerId → eventId; preserves insertion order for reproducible tie-breaking. */
    private final Map<UUID, String> votes = new LinkedHashMap<>();

    // -------------------------------------------------------------------------

    /**
     * Transition IDLE → OPEN and set the available options.
     *
     * @throws IllegalStateException if not currently IDLE
     */
    public void open(List<VoteOption> options) {
        requireState(VotingState.IDLE, "open");
        this.options = List.copyOf(options);
        this.state   = VotingState.OPEN;
    }

    /**
     * Cast (or attempt to cast) a vote for {@code eventId}.
     *
     * @return {@code true} if the vote was accepted;
     *         {@code false} if the session is not OPEN, the player already voted,
     *         or {@code eventId} is not on the ballot
     */
    public boolean castVote(UUID playerId, String eventId) {
        if (state != VotingState.OPEN) return false;
        if (votes.containsKey(playerId)) return false;
        boolean valid = options.stream().anyMatch(o -> o.eventId().equals(eventId));
        if (!valid) return false;
        votes.put(playerId, eventId);
        return true;
    }

    /**
     * Transition OPEN → CLOSED and return the voting result.
     *
     * @throws IllegalStateException if not currently OPEN
     */
    public VotingResult close() {
        requireState(VotingState.OPEN, "close");
        state = VotingState.CLOSED;

        // Initialize counts to zero for every option
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (VoteOption opt : options) counts.put(opt.eventId(), 0);
        for (String eventId : votes.values()) counts.merge(eventId, 1, Integer::sum);

        // Winner = option with most votes; null if no votes were cast
        String winner = counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .filter(e -> e.getValue() > 0)
                .map(Map.Entry::getKey)
                .orElse(null);

        return new VotingResult(winner, Collections.unmodifiableMap(counts), votes.size());
    }

    // -------------------------------------------------------------------------

    public boolean     hasVoted(UUID playerId) { return votes.containsKey(playerId); }
    public VotingState getState()              { return state; }
    public List<VoteOption> getOptions()       { return options; }

    public int getVoteCount(String eventId) {
        return (int) votes.values().stream().filter(eventId::equals).count();
    }

    public int getTotalVotes() { return votes.size(); }

    // -------------------------------------------------------------------------

    private void requireState(VotingState expected, String operation) {
        if (state != expected) {
            throw new IllegalStateException(
                    "VotingSession." + operation + "() requires state " + expected + " but was " + state);
        }
    }
}
