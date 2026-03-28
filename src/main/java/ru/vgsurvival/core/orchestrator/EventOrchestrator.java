package ru.vgsurvival.core.orchestrator;

import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.event.EventContext;
import ru.vgsurvival.api.event.GameEvent;
import ru.vgsurvival.api.storage.EventRecord;
import ru.vgsurvival.api.voting.VoteOption;
import ru.vgsurvival.core.event.EventRunner;
import ru.vgsurvival.core.registry.EventRegistry;
import ru.vgsurvival.core.reward.RewardService;
import ru.vgsurvival.core.storage.OrchestratorSnapshot;
import ru.vgsurvival.core.storage.StorageService;
import ru.vgsurvival.core.voting.VotingResult;
import ru.vgsurvival.core.voting.VotingSession;
import ru.vgsurvival.api.storage.PlayerSessionStat;
import ru.vgsurvival.util.ColorUtil;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Central engine that drives the full event lifecycle.
 *
 * Cycle (repeats continuously):
 * <pre>
 *   IDLE → VOTING (players vote) → PREPARING (event prepares) →
 *   RUNNING (event active) → COOLDOWN → IDLE …
 * </pre>
 *
 * On plugin restart the orchestrator restores cooldowns from the saved snapshot
 * and starts a fresh voting window after the configured initial delay.
 */
public final class EventOrchestrator {

    private final VGSurvivalPlugin plugin;
    private final EventRegistry    registry;
    private final StorageService   storage;
    private final RewardService    rewardService;
    private final Logger           log;

    private OrchestratorPhase phase         = OrchestratorPhase.IDLE;
    private VotingSession     currentVoting;
    private EventRunner       currentRunner;
    private String            lastEventId;
    private BukkitTask        scheduledTask;

    public EventOrchestrator(VGSurvivalPlugin plugin,
                             EventRegistry    registry,
                             StorageService   storage,
                             RewardService    rewardService) {
        this.plugin        = plugin;
        this.registry      = registry;
        this.storage       = storage;
        this.rewardService = rewardService;
        this.log           = plugin.getLogger();
    }

    // =========================================================================
    // Lifecycle
    // =========================================================================

    /** Called once on plugin enable (after all events are registered). */
    public void start() {
        restoreFromSnapshot();
        long initialDelay = plugin.getConfig().getLong("events.initial-delay-seconds", 10L);
        scheduleTask(initialDelay * 20L, this::beginVoting);
        log.info("[Orchestrator] Started. First voting in " + initialDelay + "s.");
    }

    /** Called on plugin disable — stops all tasks and saves state. */
    public void stop() {
        cancelScheduled();
        if (currentRunner != null) {
            currentRunner.forceStop();
            currentRunner = null;
        }
        saveSnapshot();
        log.info("[Orchestrator] Stopped.");
    }

    // =========================================================================
    // Voting phase
    // =========================================================================

    private void beginVoting() {
        int onlinePlayers = Bukkit.getOnlinePlayers().size();
        List<GameEvent> eligible = registry.getEligible(onlinePlayers, lastEventId);

        if (eligible.isEmpty()) {
            log.info("[Orchestrator] No eligible events. Entering cooldown.");
            broadcast(plugin.getConfig().getString(
                    "events.voting.messages.no-eligible", ""));
            beginCooldown();
            return;
        }

        // Pick N random options
        int optCount = plugin.getConfig().getInt("events.voting.options-count", 3);
        List<GameEvent> options = pickRandom(eligible, optCount);

        currentVoting = new VotingSession();
        List<VoteOption> voteOptions = options.stream()
                .map(e -> new VoteOption(
                        e.getMeta().getId(),
                        e.getMeta().getDisplayName(),
                        e.getMeta().getDescription(),
                        e.getMeta().getIcon()))
                .toList();
        currentVoting.open(voteOptions);

        phase = OrchestratorPhase.VOTING;
        saveSnapshotAsync();

        broadcast(plugin.getConfig().getString(
                "events.voting.messages.announce-open", ""));

        int votingSecs = plugin.getConfig().getInt("events.voting.duration-seconds", 60);
        scheduleTask(votingSecs * 20L, this::endVoting);

        log.info("[Orchestrator] Voting opened. Options: " + voteOptions.stream()
                .map(VoteOption::eventId).toList());
    }

    private void endVoting() {
        if (currentVoting == null) return;

        VotingResult result = currentVoting.close();

        // Update vote stats
        currentVoting.getOptions().forEach(opt -> {
            // Stats per voter are updated in castVote path — nothing to do here
        });

        if (result.winner() == null) {
            log.info("[Orchestrator] No votes cast. Entering cooldown.");
            currentVoting = null;
            beginCooldown();
            return;
        }

        GameEvent winner = registry.get(result.winner()).orElse(null);
        if (winner == null) {
            log.warning("[Orchestrator] Winner event '" + result.winner() + "' not found. Entering cooldown.");
            currentVoting = null;
            beginCooldown();
            return;
        }

        // Announce winner
        String msg = plugin.getConfig().getString(
                "events.voting.messages.announce-result", "");
        if (!msg.isEmpty()) {
            msg = msg.replace("{event}", ColorUtil.colorize(winner.getMeta().getDisplayName()))
                     .replace("{votes}", String.valueOf(result.voteCount(result.winner())));
            broadcast(msg);
        }

        currentVoting = null;
        startEvent(winner);
    }

    // =========================================================================
    // Event execution phase
    // =========================================================================

    private void startEvent(GameEvent event) {
        phase = OrchestratorPhase.PREPARING;
        saveSnapshotAsync();

        EventContext ctx     = new EventContext(plugin, event);
        currentRunner        = new EventRunner(plugin, event, ctx);
        currentRunner.run(() -> onEventComplete(event, ctx, false));

        log.info("[Orchestrator] Starting event: " + event.getMeta().getId());
    }

    private void onEventComplete(GameEvent event, EventContext ctx, boolean forceStopped) {
        currentRunner = null;

        if (!forceStopped) {
            // Distribute rewards
            rewardService.distribute(event.buildRewards(ctx));

            // Collect session stats on main thread before going async
            List<PlayerSessionStat> sessionStats = event.buildSessionStats(ctx);

            EventRecord record = new EventRecord(
                    event.getMeta().getId(),
                    event.getMeta().getDisplayName(),
                    ctx.getStartedAt(),
                    Instant.now(),
                    ctx.getParticipants().size(),
                    false);
            String eventId = event.getMeta().getId();
            List<UUID> participants = List.copyOf(ctx.getParticipants());

            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                long historyId = storage.addRecord(record);
                for (UUID uuid : participants) {
                    storage.recordParticipation(uuid, eventId);
                }
                storage.saveSessionStats(historyId, eventId, sessionStats);
            });
        }

        // Set event cooldown
        Instant expiry = Instant.now().plus(event.getMeta().getCooldownDuration());
        registry.setCooldownUntil(event.getMeta().getId(), expiry);

        lastEventId = event.getMeta().getId();
        saveSnapshotAsync();

        beginCooldown();
    }

    // =========================================================================
    // Cooldown phase
    // =========================================================================

    private void beginCooldown() {
        phase = OrchestratorPhase.COOLDOWN;
        saveSnapshotAsync();
        int cooldownSecs = plugin.getConfig().getInt(
                "events.voting.cooldown-between-events-seconds", 300);
        scheduleTask(cooldownSecs * 20L, () -> {
            phase = OrchestratorPhase.IDLE;
            beginVoting();
        });
        log.info("[Orchestrator] Cooldown started (" + cooldownSecs + "s).");
    }

    // =========================================================================
    // Admin controls
    // =========================================================================

    /**
     * Force-start an event by ID, skipping voting.
     * @return {@code false} if the event is not registered or something is already running
     */
    public boolean adminForceStart(String eventId) {
        if (phase == OrchestratorPhase.RUNNING || phase == OrchestratorPhase.PREPARING) {
            return false;
        }
        GameEvent event = registry.get(eventId).orElse(null);
        if (event == null) return false;

        cancelScheduled();
        if (currentVoting != null) {
            try { currentVoting.close(); } catch (Exception ignored) {}
            currentVoting = null;
        }
        startEvent(event);
        return true;
    }

    /**
     * Force-stop the currently running event.
     * @return {@code false} if nothing is running
     */
    public boolean adminForceStop() {
        if (currentRunner == null) return false;
        GameEvent event = currentRunner.getEvent();
        EventContext ctx = currentRunner.getContext();
        currentRunner.forceStop();
        onEventComplete(event, ctx, true);
        return true;
    }

    /**
     * Skip current cooldown / waiting period and open voting immediately.
     */
    public void adminForceVoting() {
        cancelScheduled();
        if (currentRunner != null) {
            currentRunner.forceStop();
            currentRunner = null;
        }
        currentVoting = null;
        phase = OrchestratorPhase.IDLE;
        beginVoting();
    }

    /**
     * Cast a vote on behalf of a player. Returns VotingSession.castVote result.
     */
    public boolean castVote(UUID playerId, String eventId) {
        if (currentVoting == null) return false;
        boolean accepted = currentVoting.castVote(playerId, eventId);
        if (accepted) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin,
                    () -> storage.recordVote(playerId, eventId));
        }
        return accepted;
    }

    /**
     * Immediately close the current voting window and advance to event selection.
     * @return {@code false} if no voting is currently in progress
     */
    public boolean adminCloseVoting() {
        if (phase != OrchestratorPhase.VOTING || currentVoting == null) return false;
        cancelScheduled();
        endVoting();
        return true;
    }

    // =========================================================================
    // Accessors
    // =========================================================================

    public OrchestratorPhase getPhase()          { return phase; }
    public VotingSession     getCurrentVoting()  { return currentVoting; }
    public EventRunner       getCurrentRunner()  { return currentRunner; }
    public String            getLastEventId()    { return lastEventId; }

    /**
     * Seconds remaining in the currently active event, or 0 if no event is active.
     */
    public long getRemainingSeconds() {
        if (currentRunner == null) return 0;
        ru.vgsurvival.api.event.EventState state = currentRunner.getState();
        if (state != ru.vgsurvival.api.event.EventState.ACTIVE) return 0;
        long total   = currentRunner.getEvent().getMeta().getActiveDuration().getSeconds();
        long elapsed = Duration.between(
                currentRunner.getContext().getStartedAt(), Instant.now()).getSeconds();
        return Math.max(0, total - elapsed);
    }

    // =========================================================================
    // Internals
    // =========================================================================

    private void restoreFromSnapshot() {
        OrchestratorSnapshot snap = storage.loadSnapshot();
        if (snap == null) return;

        lastEventId = snap.lastEventId;

        if (snap.cooldownExpiry != null) {
            Instant now = Instant.now();
            snap.cooldownExpiry.forEach((id, epochMs) -> {
                Instant expiry = Instant.ofEpochMilli(epochMs);
                if (expiry.isAfter(now)) {
                    registry.setCooldownUntil(id, expiry);
                    log.info("[Orchestrator] Restored cooldown for '" + id
                            + "' — expires in " + java.time.Duration.between(now, expiry).toSeconds() + "s");
                }
            });
        }
    }

    /** Synchronous save — use only from {@link #stop()} where scheduler is unavailable. */
    private void saveSnapshot() {
        Map<String, Long> cooldowns = new HashMap<>();
        registry.getCooldowns().forEach((id, expiry) ->
                cooldowns.put(id, expiry.toEpochMilli()));
        storage.saveSnapshot(new OrchestratorSnapshot(lastEventId, cooldowns));
    }

    /** Async save — use from all normal gameplay paths. */
    private void saveSnapshotAsync() {
        Map<String, Long> cooldowns = new HashMap<>();
        registry.getCooldowns().forEach((id, expiry) ->
                cooldowns.put(id, expiry.toEpochMilli()));
        OrchestratorSnapshot snap = new OrchestratorSnapshot(lastEventId, cooldowns);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> storage.saveSnapshot(snap));
    }

    private void scheduleTask(long ticks, Runnable action) {
        cancelScheduled();
        scheduledTask = Bukkit.getScheduler().runTaskLater(plugin, action, Math.max(1L, ticks));
    }

    private void cancelScheduled() {
        if (scheduledTask != null && !scheduledTask.isCancelled()) {
            scheduledTask.cancel();
        }
        scheduledTask = null;
    }

    private void broadcast(String message) {
        if (message == null || message.isEmpty()) return;
        Bukkit.getServer().dispatchCommand(
                Bukkit.getServer().getConsoleSender(),
                "cmi broadcast " + message);
    }

    private static <T> List<T> pickRandom(List<T> source, int count) {
        List<T> copy = new ArrayList<>(source);
        Collections.shuffle(copy);
        return copy.subList(0, Math.min(count, copy.size()));
    }
}
