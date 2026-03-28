package ru.vgsurvival.api.event;

/**
 * Lifecycle states of a single game event execution.
 *
 * Valid transitions:
 *   IDLE → PREPARING → ACTIVE → FINISHING → IDLE
 *   IDLE → ACTIVE           (force-start skips prepare)
 *   PREPARING → FINISHING   (force-stop during prepare)
 *   ACTIVE    → FINISHING   (normal end or force-stop)
 */
public enum EventState {
    IDLE, PREPARING, ACTIVE, FINISHING;

    public boolean canTransitionTo(EventState target) {
        return switch (this) {
            case IDLE      -> target == PREPARING || target == ACTIVE;
            case PREPARING -> target == ACTIVE    || target == FINISHING;
            case ACTIVE    -> target == FINISHING;
            case FINISHING -> target == IDLE;
        };
    }
}
