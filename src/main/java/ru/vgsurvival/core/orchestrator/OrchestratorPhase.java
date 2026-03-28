package ru.vgsurvival.core.orchestrator;

/** High-level phase of the event engine cycle. */
public enum OrchestratorPhase {
    /** Engine is idle; voting is always active — players can vote via /event vote. */
    IDLE,
    /** Winning event is preparing (countdown before going live). */
    PREPARING,
    /** Event is live and running. */
    RUNNING,
    /** Post-event cooldown before voting resets and becomes available again. */
    COOLDOWN
}
