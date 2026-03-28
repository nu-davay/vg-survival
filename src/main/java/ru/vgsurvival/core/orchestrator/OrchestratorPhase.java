package ru.vgsurvival.core.orchestrator;

/** High-level phase of the event engine cycle. */
public enum OrchestratorPhase {
    /** Engine is idle; waiting to start the next voting window. */
    IDLE,
    /** Players are voting for the next event. */
    VOTING,
    /** Winning event is preparing (countdown before going live). */
    PREPARING,
    /** Event is live and running. */
    RUNNING,
    /** Post-event cooldown before the next voting window opens. */
    COOLDOWN
}
