package ru.vgsurvival.api.voting;

/** State of a single voting round. */
public enum VotingState {
    /** Not yet started. */
    IDLE,
    /** Accepting player votes. */
    OPEN,
    /** Voting closed; result available. */
    CLOSED
}
