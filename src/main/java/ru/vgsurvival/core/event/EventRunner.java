package ru.vgsurvival.core.event;

import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.event.EventContext;
import ru.vgsurvival.api.event.EventState;
import ru.vgsurvival.api.event.GameEvent;
import ru.vgsurvival.util.TimeUtil;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Drives one {@link GameEvent} through its full lifecycle:
 *
 * <pre>
 *   run() → onPrepare → [delay] → onStart → onTick* → [delay] → onFinish → callback
 *                                                     ↑ forceStop() → onForceStop (no callback)
 * </pre>
 *
 * All transitions are validated by an {@link EventStateMachine}.
 * All scheduling uses the Bukkit main-thread scheduler.
 */
public final class EventRunner {

    private final VGSurvivalPlugin   plugin;
    private final GameEvent          event;
    private final EventContext       context;
    private final EventStateMachine  stateMachine = new EventStateMachine();
    private final Logger             log;

    private BukkitTask tickTask;
    private BukkitTask stateTask;
    private Runnable   onFinishCallback;

    public EventRunner(VGSurvivalPlugin plugin, GameEvent event, EventContext context) {
        this.plugin  = plugin;
        this.event   = event;
        this.context = context;
        this.log     = plugin.getLogger();
    }

    // -------------------------------------------------------------------------

    /** Start the lifecycle. {@code onFinish} is invoked after normal completion. */
    public void run(Runnable onFinish) {
        this.onFinishCallback = onFinish;
        doPrepare();
    }

    /**
     * Immediately abort the event.
     * Calls {@link GameEvent#onForceStop}; does NOT invoke the finish callback.
     */
    public void forceStop() {
        cancelTasks();
        if (stateMachine.isNot(EventState.IDLE)) {
            try {
                event.onForceStop(context);
            } catch (Exception e) {
                log.log(Level.SEVERE,
                        "[EventRunner] onForceStop error (" + event.getMeta().getId() + ")", e);
            }
        }
    }

    // -------------------------------------------------------------------------

    private void doPrepare() {
        stateMachine.transition(EventState.PREPARING);
        safeCall("onPrepare", () -> event.onPrepare(context));
        long ticks = TimeUtil.toTicks(event.getMeta().getPrepareDuration());
        stateTask = Bukkit.getScheduler().runTaskLater(plugin, this::doStart, ticks);
    }

    private void doStart() {
        stateMachine.transition(EventState.ACTIVE);
        safeCall("onStart", () -> event.onStart(context));

        // Tick every second while event is active
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> safeCall("onTick", () -> event.onTick(context)),
                20L, 20L);

        // Schedule automatic finish
        long ticks = TimeUtil.toTicks(event.getMeta().getActiveDuration());
        stateTask = Bukkit.getScheduler().runTaskLater(plugin, this::doFinish, ticks);
    }

    private void doFinish() {
        cancelTasks();
        stateMachine.transition(EventState.FINISHING);
        safeCall("onFinish", () -> event.onFinish(context));
        stateMachine.transition(EventState.IDLE);
        if (onFinishCallback != null) onFinishCallback.run();
    }

    // -------------------------------------------------------------------------

    private void cancelTasks() {
        if (tickTask  != null && !tickTask.isCancelled())  tickTask.cancel();
        if (stateTask != null && !stateTask.isCancelled()) stateTask.cancel();
    }

    private void safeCall(String phase, Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.log(Level.SEVERE,
                    "[EventRunner] " + phase + " error (" + event.getMeta().getId() + ")", e);
        }
    }

    // -------------------------------------------------------------------------

    public EventState getState()     { return stateMachine.getState(); }
    public GameEvent  getEvent()     { return event; }
    public EventContext getContext() { return context; }
}
