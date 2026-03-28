package ru.vgsurvival.events.judgment;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.event.EventContext;
import ru.vgsurvival.api.event.EventMeta;
import ru.vgsurvival.api.event.GameEvent;
import ru.vgsurvival.api.reward.PlayerReward;
import ru.vgsurvival.api.storage.PlayerSessionStat;
import ru.vgsurvival.core.reward.CommandReward;
import ru.vgsurvival.shard.ShardService;
import ru.vgsurvival.util.ColorUtil;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Судный Час — a timed PvP event.
 *
 * <b>Mechanics:</b>
 * <ul>
 *   <li>PvP is enabled in the configured WorldGuard regions for the duration.</li>
 *   <li>Players earn 1 shard per continuous minute inside an active region.</li>
 *   <li>Killing another player earns {@code shards-per-kill} shards (anti-farm applies).</li>
 *   <li>Dying loses {@code shards-on-death} shards.</li>
 * </ul>
 *
 * All runtime state (saved WG flags, trackers, listener reference) is stored
 * in the {@link EventContext} so the event class itself is stateless between runs.
 */
public final class JudgmentHourEvent implements GameEvent {

    // Context attribute keys
    private static final String CTX_SAVED_FLAGS  = "jh.savedFlags";
    private static final String CTX_LISTENER     = "jh.listener";
    private static final String CTX_PRESENCE     = "jh.presence";
    private static final String CTX_KILL_TRACKER = "jh.killTracker";
    private static final String CTX_SESSION_STATS= "jh.sessionStats";
    private static final String CTX_BOSS_BAR     = "jh.bossBar";

    private final VGSurvivalPlugin        plugin;
    private final ShardService            shardService;
    private final JudgmentRegionRepository regionRepo;
    private final EventMeta               meta;
    private final Logger                  log;

    // Config values cached at construction time
    private final long shardsPerMinute;
    private final long shardsPerKill;
    private final long shardsOnDeath;

    public JudgmentHourEvent(VGSurvivalPlugin plugin,
                             ShardService shardService,
                             JudgmentRegionRepository regionRepo) {
        this.plugin      = plugin;
        this.shardService = shardService;
        this.regionRepo  = regionRepo;
        this.log         = plugin.getLogger();
        this.meta        = buildMeta(plugin);

        var cfg = plugin.getConfig();
        shardsPerMinute = cfg.getLong("events.judgment-hour.shards.per-minute-in-region", 1L);
        shardsPerKill   = cfg.getLong("events.judgment-hour.shards.per-kill", 6L);
        shardsOnDeath   = cfg.getLong("events.judgment-hour.shards.on-death", 3L);
    }

    // =========================================================================
    // GameEvent
    // =========================================================================

    @Override
    public EventMeta getMeta() { return meta; }

    // -- Prepare --------------------------------------------------------------

    @Override
    public void onPrepare(EventContext ctx) {
        String msg = cfg("messages.announce-prepare");
        if (!msg.isEmpty()) {
            globalBroadcast(msg);
            globalSound(Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.5f);
        }
    }

    // -- Start ----------------------------------------------------------------

    @Override
    public void onStart(EventContext ctx) {
        // 1. Save and enable PvP flags
        Set<String> regions = regionRepo.getAll();
        if (regions.isEmpty()) {
            log.warning("[JudgmentHour] No active regions configured — presence rewards disabled.");
        }
        savePvpFlags(ctx, regions);
        enablePvpInRegions(regions);

        // 2. Create per-session objects
        KillTracker killTracker         = new KillTracker();
        RegionPresenceTracker presence  = new RegionPresenceTracker(regions);
        EventSessionStats sessionStats  = new EventSessionStats();

        ctx.put(CTX_KILL_TRACKER, killTracker);
        ctx.put(CTX_PRESENCE,     presence);
        ctx.put(CTX_SESSION_STATS, sessionStats);

        // 3. BossBar
        BossBar bossBar = Bukkit.createBossBar(
                ColorUtil.colorize("&c☠ СУДНЫЙ ЧАС &7│ &f⏱ загрузка..."),
                BarColor.RED, BarStyle.SOLID);
        bossBar.setProgress(1.0);
        Bukkit.getOnlinePlayers().forEach(bossBar::addPlayer);
        ctx.put(CTX_BOSS_BAR, bossBar);

        // 4. Register Bukkit listener
        JudgmentEventListener listener = new JudgmentEventListener(
                shardService, killTracker, sessionStats, ctx, bossBar,
                shardsPerKill, shardsOnDeath);
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
        ctx.put(CTX_LISTENER, listener);

        // 4. Announce
        globalBroadcast(cfg("messages.announce-start"));
        globalSound(Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.0f);

        log.info("[JudgmentHour] Event started. Active regions: " + regions);
    }

    // -- Tick (every second) --------------------------------------------------

    @Override
    public void onTick(EventContext ctx) {
        // Presence rewards
        ctx.get(CTX_PRESENCE, RegionPresenceTracker.class).ifPresent(tracker -> {
            List<Player> rewarded = tracker.tick(Bukkit.getOnlinePlayers());
            EventSessionStats stats = ctx.get(CTX_SESSION_STATS, EventSessionStats.class)
                    .orElse(null);

            for (Player p : rewarded) {
                ctx.addParticipant(p.getUniqueId());
                shardService.addShardsAsync(p, shardsPerMinute, "нахождение в зоне");
                if (stats != null) stats.addShards(p.getUniqueId(), shardsPerMinute);
            }
        });

        // BossBar update
        ctx.get(CTX_BOSS_BAR, BossBar.class).ifPresent(bar -> {
            long totalSecs   = meta.getActiveDuration().getSeconds();
            long elapsed     = Duration.between(ctx.getStartedAt(), Instant.now()).getSeconds();
            long remaining   = Math.max(0, totalSecs - elapsed);
            double progress  = totalSecs > 0 ? (double) remaining / totalSecs : 0.0;

            bar.setTitle(ColorUtil.colorize(
                    "&c☠ СУДНЫЙ ЧАС &7│ &f⏱ " + ru.vgsurvival.util.TimeUtil.formatCountdown(remaining)));
            bar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
        });
    }

    // -- Finish ---------------------------------------------------------------

    @Override
    public void onFinish(EventContext ctx) {
        teardown(ctx);
        globalBroadcast(cfg("messages.announce-end"));
        globalSound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f);
        broadcastSummary(ctx);
    }

    // -- Force stop -----------------------------------------------------------

    @Override
    public void onForceStop(EventContext ctx) {
        teardown(ctx);
        globalBroadcast(cfg("messages.announce-end"));
    }

    // -- Rewards --------------------------------------------------------------

    @Override
    public List<PlayerReward> buildRewards(EventContext ctx) {
        return ctx.get(CTX_SESSION_STATS, EventSessionStats.class)
                .map(stats -> buildTopRewards(stats.getLeaderboard()))
                .orElse(List.of());
    }

    private List<PlayerReward> buildTopRewards(List<EventSessionStats.PlayerResult> board) {
        List<PlayerReward> rewards = new ArrayList<>();
        for (int place = 1; place <= 3 && place <= board.size(); place++) {
            String cmd = cfg("top-rewards." + place);
            if (cmd.isEmpty()) continue;
            UUID playerId = board.get(place - 1).playerId();
            rewards.add(new PlayerReward(playerId, List.of(new CommandReward(cmd))));
        }
        return rewards;
    }

    // -- Session stats --------------------------------------------------------

    @Override
    public List<PlayerSessionStat> buildSessionStats(EventContext ctx) {
        return ctx.get(CTX_SESSION_STATS, EventSessionStats.class)
                .map(stats -> stats.getLeaderboard().stream()
                        .map(r -> new PlayerSessionStat(
                                r.playerId(),
                                r.shardsNet(),
                                r.kills(),
                                r.deaths(),
                                0)) // JudgmentHour doesn't track streaks
                        .toList())
                .orElse(List.of());
    }

    // =========================================================================
    // Internals
    // =========================================================================

    private void teardown(EventContext ctx) {
        // Unregister Bukkit listener
        ctx.get(CTX_LISTENER, JudgmentEventListener.class)
           .ifPresent(HandlerList::unregisterAll);

        // Restore WorldGuard PvP flags
        restorePvpFlags(ctx);

        // Remove BossBar
        ctx.get(CTX_BOSS_BAR, BossBar.class).ifPresent(bar -> {
            bar.removeAll();
            bar.setVisible(false);
        });

        // Clean up trackers
        ctx.get(CTX_PRESENCE, RegionPresenceTracker.class)
           .ifPresent(RegionPresenceTracker::clear);
        ctx.get(CTX_KILL_TRACKER, KillTracker.class)
           .ifPresent(KillTracker::clear);
    }

    // -- WorldGuard -----------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void savePvpFlags(EventContext ctx, Set<String> regionIds) {
        // worldName → (regionId → original state)
        Map<String, Map<String, StateFlag.State>> saved = new HashMap<>();
        WorldGuard wg = WorldGuard.getInstance();

        for (World world : Bukkit.getWorlds()) {
            RegionManager rm = regionManager(wg, world);
            if (rm == null) continue;

            Map<String, StateFlag.State> worldMap = new HashMap<>();
            for (var entry : rm.getRegions().entrySet()) {
                if (regionIds.contains(entry.getKey())) {
                    worldMap.put(entry.getKey(), entry.getValue().getFlag(Flags.PVP));
                }
            }
            if (!worldMap.isEmpty()) saved.put(world.getName(), worldMap);
        }

        ctx.put(CTX_SAVED_FLAGS, saved);
        int count = saved.values().stream().mapToInt(Map::size).sum();
        log.info("[JudgmentHour] Saved PVP flags for " + count + " regions.");
    }

    private void enablePvpInRegions(Set<String> regionIds) {
        int count = 0;
        WorldGuard wg = WorldGuard.getInstance();
        for (World world : Bukkit.getWorlds()) {
            RegionManager rm = regionManager(wg, world);
            if (rm == null) continue;
            for (var entry : rm.getRegions().entrySet()) {
                if (regionIds.contains(entry.getKey())) {
                    entry.getValue().setFlag(Flags.PVP, StateFlag.State.ALLOW);
                    count++;
                }
            }
        }
        log.info("[JudgmentHour] PVP ENABLED in " + count + " regions.");
    }

    @SuppressWarnings("unchecked")
    private void restorePvpFlags(EventContext ctx) {
        Map<String, Map<String, StateFlag.State>> saved =
                (Map<String, Map<String, StateFlag.State>>) ctx.get(CTX_SAVED_FLAGS, Map.class)
                        .orElse(null);

        // Restore only the regions that were active when the event started
        Set<String> savedIds = saved != null
                ? saved.values().stream().flatMap(m -> m.keySet().stream())
                       .collect(java.util.stream.Collectors.toSet())
                : Set.of();

        WorldGuard wg = WorldGuard.getInstance();
        int count = 0;
        for (World world : Bukkit.getWorlds()) {
            RegionManager rm = regionManager(wg, world);
            if (rm == null) continue;
            Map<String, StateFlag.State> worldMap =
                    saved != null ? saved.get(world.getName()) : null;

            for (var entry : rm.getRegions().entrySet()) {
                if (!savedIds.contains(entry.getKey())) continue;
                StateFlag.State original =
                        worldMap != null ? worldMap.get(entry.getKey()) : null;
                entry.getValue().setFlag(Flags.PVP, original);
                count++;
            }
        }
        log.info("[JudgmentHour] PVP RESTORED in " + count + " regions.");
    }

    private static RegionManager regionManager(WorldGuard wg, World world) {
        return wg.getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world));
    }

    // -- Summary --------------------------------------------------------------

    private void broadcastSummary(EventContext ctx) {
        ctx.get(CTX_SESSION_STATS, EventSessionStats.class).ifPresent(stats -> {
            List<EventSessionStats.PlayerResult> board = stats.getLeaderboard();
            if (board.isEmpty()) return;

            String line = ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            Bukkit.broadcastMessage(line);
            Bukkit.broadcastMessage(ColorUtil.colorize("   &c&l★  СУДНЫЙ ЧАС — ИТОГИ  ★"));
            Bukkit.broadcastMessage(line);

            int rank = 1;
            for (EventSessionStats.PlayerResult r : board.subList(0, Math.min(5, board.size()))) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(r.playerId());
                String name = op.getName() != null ? op.getName() : r.playerId().toString();

                String shardsStr = r.shardsNet() >= 0
                        ? ColorUtil.colorize("&a+" + r.shardsNet() + " ⬡")
                        : ColorUtil.colorize("&c"  + r.shardsNet() + " ⬡");

                Bukkit.broadcastMessage(ColorUtil.colorize(
                        "  &7#" + rank + "  &f" + name
                        + "  " + shardsStr
                        + "  &8│ &7" + r.kills() + "☠  " + r.deaths() + "✝"));
                rank++;
            }

            Bukkit.broadcastMessage(line);
        });
    }

    // -- Announcements --------------------------------------------------------

    private void globalBroadcast(String message) {
        if (message == null || message.isEmpty()) return;
        String colored = ColorUtil.colorize(message);
        // Use CMI broadcast if available for fancy formatting, fall back to standard
        try {
            Bukkit.getServer().dispatchCommand(
                    Bukkit.getServer().getConsoleSender(), "cmi broadcast " + colored);
        } catch (Exception e) {
            Bukkit.broadcastMessage(colored);
        }
    }

    private void globalSound(Sound sound, float volume, float pitch) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), sound, volume, pitch);
        }
    }

    // -- Config helpers -------------------------------------------------------

    private String cfg(String subKey) {
        return plugin.getConfig().getString(
                "events.judgment-hour." + subKey, "");
    }

    // =========================================================================
    // Meta
    // =========================================================================

    private static EventMeta buildMeta(VGSurvivalPlugin plugin) {
        var cfg  = plugin.getConfig();
        String p = "events.judgment-hour.";

        Material icon;
        try {
            icon = Material.valueOf(cfg.getString(p + "icon", "IRON_SWORD").toUpperCase());
        } catch (IllegalArgumentException e) {
            icon = Material.IRON_SWORD;
        }

        return new EventMeta.Builder("judgment-hour")
                .displayName(ColorUtil.colorize(
                        cfg.getString(p + "display-name", "&c&lСудный час")))
                .description(ColorUtil.colorize(
                        cfg.getString(p + "description", "&7PVP включается в зонах ивента")))
                .icon(icon)
                .minPlayers(cfg.getInt(p + "min-players", 0))
                .prepareDuration(Duration.ofSeconds(cfg.getInt(p + "prepare-seconds", 30)))
                .activeDuration(Duration.ofMinutes(cfg.getInt(p + "active-minutes", 60)))
                .cooldownDuration(Duration.ofHours(cfg.getInt(p + "cooldown-hours", 2)))
                .allowConsecutive(cfg.getBoolean(p + "consecutive", false))
                .build();
    }
}
