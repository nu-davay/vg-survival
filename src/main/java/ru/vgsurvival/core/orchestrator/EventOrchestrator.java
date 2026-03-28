package ru.vgsurvival.core.orchestrator;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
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
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Central engine that drives the full event lifecycle.
 *
 * Voting is always active while in IDLE phase — no timer, no periodic announcements.
 * An event launches when {@code threshold-percent} of online players vote for one option.
 * After an event finishes there is a short cooldown, then voting resets.
 *
 * <pre>
 *   IDLE (voting active) → (threshold reached) → PREPARING → RUNNING → COOLDOWN → IDLE …
 * </pre>
 */
public final class EventOrchestrator {

    private final VGSurvivalPlugin plugin;
    private final EventRegistry    registry;
    private final StorageService   storage;
    private final RewardService    rewardService;
    private final Logger           log;

    private OrchestratorPhase phase         = OrchestratorPhase.IDLE;
    private Instant            cooldownEndsAt;
    private VotingSession      currentVoting;
    private EventRunner        currentRunner;
    private String             lastEventId;
    private BukkitTask         scheduledTask;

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
        if (phase == OrchestratorPhase.IDLE) {
            initVotingSession();
        }
        log.info("[Orchestrator] Started. Voting is always active via /event vote.");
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
    // Voting
    // =========================================================================

    /**
     * Cast a vote on behalf of a player.
     * Removes offline votes, then checks the threshold — if met, the event starts immediately.
     *
     * @return {@code true} if the vote was accepted
     */
    public boolean castVote(UUID playerId, String eventId) {
        if (currentVoting == null || phase != OrchestratorPhase.IDLE) return false;
        boolean accepted = currentVoting.castVote(playerId, eventId);
        if (!accepted) return false;

        Bukkit.getScheduler().runTaskAsynchronously(plugin,
                () -> storage.recordVote(playerId, eventId));

        // Remove votes from players who went offline
        Set<UUID> online = Bukkit.getOnlinePlayers().stream()
                .map(Player::getUniqueId)
                .collect(Collectors.toSet());
        currentVoting.removeOfflineVotes(online);

        // Check threshold
        int required = getRequiredVotes();
        String winner = currentVoting.checkThreshold(required);
        if (winner != null) {
            GameEvent event = registry.get(winner).orElse(null);
            if (event != null) {
                currentVoting = null;
                startEvent(event);
                return true;
            }
        }
        return true;
    }

    /**
     * Refresh voting session options based on current online count and cooldowns.
     * Preserves existing votes for events still on the ballot.
     * Call this before opening the voting menu so eligibility is always up-to-date.
     */
    public void refreshVotingSession() {
        if (phase != OrchestratorPhase.IDLE) return;
        int online = Bukkit.getOnlinePlayers().size();
        List<GameEvent> eligible = registry.getEligible(online, lastEventId);

        if (eligible.isEmpty()) {
            currentVoting = null;
            return;
        }

        int optCount = plugin.getConfig().getInt("events.voting.options-count", 3);

        if (currentVoting == null) {
            // No session yet — create fresh
            initVotingSession();
            return;
        }

        // Update options, keeping existing votes intact
        List<GameEvent> options = pickRandom(eligible, optCount);
        List<VoteOption> voteOptions = options.stream()
                .map(e -> new VoteOption(
                        e.getMeta().getId(),
                        e.getMeta().getDisplayName(),
                        e.getMeta().getDescription(),
                        e.getMeta().getIcon()))
                .toList();
        currentVoting.refreshOptions(voteOptions);
    }

    /**
     * Remove a player's vote (called when they disconnect).
     * Does NOT re-check the threshold — only vote casts trigger launches.
     */
    public void removeOfflineVote(UUID playerId) {
        if (currentVoting != null) {
            currentVoting.removeVote(playerId);
        }
    }

    /** Seconds remaining in the post-event cooldown, or 0 if not in cooldown. */
    public long getCooldownRemainingSeconds() {
        if (cooldownEndsAt == null) return 0;
        return Math.max(0, Duration.between(Instant.now(), cooldownEndsAt).getSeconds());
    }

    /**
     * Number of votes required to launch an event, based on online player count
     * and the {@code events.voting.threshold-percent} config value.
     */
    public int getRequiredVotes() {
        double threshold = plugin.getConfig().getDouble("events.voting.threshold-percent", 0.5);
        int online = Bukkit.getOnlinePlayers().size();
        return Math.max(1, (int) Math.ceil(online * threshold));
    }

    // =========================================================================
    // Event execution phase
    // =========================================================================

    private void startEvent(GameEvent event) {
        phase = OrchestratorPhase.PREPARING;
        currentVoting = null;
        saveSnapshotAsync();

        EventContext ctx = new EventContext(plugin, event);
        currentRunner   = new EventRunner(plugin, event, ctx);
        currentRunner.run(() -> onEventComplete(event, ctx, false));

        log.info("[Orchestrator] Starting event: " + event.getMeta().getId());
    }

    private void onEventComplete(GameEvent event, EventContext ctx, boolean forceStopped) {
        currentRunner = null;

        if (!forceStopped) {
            rewardService.distribute(event.buildRewards(ctx));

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

        // Set per-event cooldown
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
        currentVoting = null;
        saveSnapshotAsync();

        int cooldownSecs = plugin.getConfig().getInt(
                "events.voting.cooldown-between-events-seconds", 30);
        cooldownEndsAt = Instant.now().plusSeconds(cooldownSecs);

        scheduleTask(cooldownSecs * 20L, () -> {
            phase          = OrchestratorPhase.IDLE;
            cooldownEndsAt = null;
            initVotingSession();
        });

        log.info("[Orchestrator] Cooldown started (" + cooldownSecs + "s). Voting will reset after cooldown.");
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
        currentVoting = null;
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
     * Reset all votes and reinitialize the voting session immediately.
     * Stops any running event or cooldown first.
     */
    public void adminForceVoting() {
        cancelScheduled();
        if (currentRunner != null) {
            currentRunner.forceStop();
            currentRunner = null;
        }
        currentVoting  = null;
        cooldownEndsAt = null;
        phase          = OrchestratorPhase.IDLE;
        initVotingSession();
    }

    /**
     * Force-launch the event with the most votes right now (bypasses threshold).
     * Falls back to a random eligible event if no votes have been cast.
     *
     * @return {@code false} if no event can be launched
     */
    public boolean adminCloseVoting() {
        if (phase != OrchestratorPhase.IDLE) return false;

        String leaderId = currentVoting != null ? currentVoting.getLeader() : null;

        if (leaderId == null) {
            // No votes — pick a random eligible event
            int online = Bukkit.getOnlinePlayers().size();
            List<GameEvent> eligible = registry.getEligible(online, lastEventId);
            if (eligible.isEmpty()) return false;
            Collections.shuffle(eligible);
            leaderId = eligible.get(0).getMeta().getId();
        }

        GameEvent event = registry.get(leaderId).orElse(null);
        if (event == null) return false;

        currentVoting = null;
        startEvent(event);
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

    /**
     * Build a new voting session from eligible events.
     * Picks up to {@code events.voting.options-count} random options.
     * Sets {@code currentVoting} to {@code null} if no eligible events exist.
     */
    private void initVotingSession() {
        int online   = Bukkit.getOnlinePlayers().size();
        List<GameEvent> eligible = registry.getEligible(online, lastEventId);

        if (eligible.isEmpty()) {
            currentVoting = null;
            log.info("[Orchestrator] No eligible events for voting session.");
            return;
        }

        int optCount = plugin.getConfig().getInt("events.voting.options-count", 3);
        List<GameEvent> options = pickRandom(eligible, optCount);

        VotingSession session = new VotingSession();
        List<VoteOption> voteOptions = options.stream()
                .map(e -> new VoteOption(
                        e.getMeta().getId(),
                        e.getMeta().getDisplayName(),
                        e.getMeta().getDescription(),
                        e.getMeta().getIcon()))
                .toList();
        session.setOptions(voteOptions);
        currentVoting = session;

        log.info("[Orchestrator] Voting session ready. Options: "
                + voteOptions.stream().map(VoteOption::eventId).toList());
    }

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
                            + "' — expires in " + Duration.between(now, expiry).toSeconds() + "s");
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

    private static <T> List<T> pickRandom(List<T> source, int count) {
        List<T> copy = new ArrayList<>(source);
        Collections.shuffle(copy);
        return copy.subList(0, Math.min(count, copy.size()));
    }
}
