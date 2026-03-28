package ru.vgsurvival.api.event;

import ru.vgsurvival.api.reward.PlayerReward;
import ru.vgsurvival.api.storage.PlayerSessionStat;

import java.util.List;

/**
 * Contract for every game event.
 *
 * Lifecycle methods are called by {@link ru.vgsurvival.core.event.EventRunner}
 * in a guaranteed order on the main server thread:
 *
 *   onPrepare → onStart → onTick* → onFinish
 *                                 ↑ or onForceStop (skips onFinish)
 *
 * Implementations must be stateless between runs — all runtime state
 * must live in the provided {@link EventContext}.
 */
public interface GameEvent {

    /** Immutable descriptor of this event. */
    EventMeta getMeta();

    /**
     * Called at the start of the prepare window.
     * Use this for countdown announcements, world preparation, etc.
     */
    void onPrepare(EventContext ctx);

    /**
     * Called when the event goes live.
     * Register listeners, enable mechanics, broadcast start message.
     */
    void onStart(EventContext ctx);

    /**
     * Called every server tick (once per second by default).
     * Keep logic light — heavy work should be deferred.
     */
    void onTick(EventContext ctx);

    /**
     * Called when the active duration expires normally.
     * Clean up listeners, disable mechanics, broadcast end message.
     */
    void onFinish(EventContext ctx);

    /**
     * Called by an admin force-stop.
     * Must clean up exactly like {@link #onFinish} but may skip rewards.
     */
    void onForceStop(EventContext ctx);

    /**
     * Build the reward list after the event finishes normally.
     * Called by {@link ru.vgsurvival.core.reward.RewardService} before distribution.
     *
     * @return per-player reward bundles; empty list means no rewards
     */
    List<PlayerReward> buildRewards(EventContext ctx);

    /**
     * Build per-player session statistics to be persisted after the event ends.
     * Called on the main thread in {@link ru.vgsurvival.core.orchestrator.EventOrchestrator}
     * right before the async storage write.
     *
     * <p>Default implementation returns an empty list (no stats saved).
     * Override in any event that tracks kills, deaths, points, etc.
     *
     * @return one entry per participant; empty list means nothing is saved
     */
    default List<PlayerSessionStat> buildSessionStats(EventContext ctx) {
        return List.of();
    }
}
