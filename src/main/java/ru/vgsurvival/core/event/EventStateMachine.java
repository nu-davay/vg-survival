package ru.vgsurvival.core.event;

import ru.vgsurvival.api.event.EventState;

/**
 * Guards all state transitions for a single event execution.
 * Throws {@link IllegalStateException} on invalid transitions so
 * callers never silently end up in an inconsistent state.
 */
public final class EventStateMachine {

    private EventState state = EventState.IDLE;

    public void transition(EventState next) {
        if (!state.canTransitionTo(next)) {
            throw new IllegalStateException(
                    "Invalid event state transition: " + state + " → " + next);
        }
        state = next;
    }

    public EventState getState()          { return state; }
    public boolean    is(EventState s)    { return state == s; }
    public boolean    isNot(EventState s) { return state != s; }
}
