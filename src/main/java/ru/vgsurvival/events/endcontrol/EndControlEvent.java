package ru.vgsurvival.events.endcontrol;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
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
import ru.vgsurvival.util.TimeUtil;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Контроль Энда (FFA) — players compete to control a zone in the End.
 *
 * <b>Core mechanics:</b>
 * <ul>
 *   <li>Every {@code score-interval-seconds} seconds, eligible players in the zone earn points.</li>
 *   <li>If one player is alone in the zone they earn full points; otherwise points are split
 *       proportionally (linear reduction: {@code base / n}).</li>
 *   <li>Only <em>active</em> players (moved or fought within {@code activity-timeout-seconds})
 *       receive zone points.</li>
 *   <li>Killing a player inside the zone grants a configurable bonus with a streak multiplier.</li>
 *   <li>After death, a player cannot score zone points for {@code death-cooldown-seconds}.</li>
 *   <li>Scoring requires at least {@code min-zone-participants} eligible players in the zone.</li>
 * </ul>
 *
 * All runtime state is stored in {@link EventContext}; this class is stateless between runs.
 */
public final class EndControlEvent implements GameEvent {

    // -- Context keys ---------------------------------------------------------
    private static final String CTX_LISTENER   = "ec.listener";
    private static final String CTX_STATS      = "ec.stats";
    private static final String CTX_ACTIVITY   = "ec.activity";
    private static final String CTX_STREAK     = "ec.streak";
    private static final String CTX_DEATH_CD   = "ec.deathCd";
    private static final String CTX_KILL_CD    = "ec.killCd";
    private static final String CTX_BORDER     = "ec.border";
    private static final String CTX_HOLOGRAM   = "ec.hologram";
    private static final String CTX_BOSS_BAR   = "ec.bossBar";
    private static final String CTX_IN_ZONE    = "ec.inZone";
    private static final String CTX_TICK       = "ec.tick";
    private static final String CTX_START_TIME = "ec.startTime";

    // -------------------------------------------------------------------------

    private final VGSurvivalPlugin plugin;
    private final ShardService     shardService;
    private final EventMeta        meta;
    private final Logger           log;

    // Config cached at construction
    private final String zoneWorldName;
    private final double zoneX, zoneY, zoneZ, zoneRadius;
    private final int    minZoneParticipants;
    private final long   pointsPerCycle;
    private final int    scoreIntervalSeconds;
    private final long   killBonus;
    private final double streak2Mult;
    private final double streak3Mult;
    private final long   activityTimeoutSeconds;
    private final long   deathCooldownSeconds;

    // =========================================================================
    // Constructor
    // =========================================================================

    public EndControlEvent(VGSurvivalPlugin plugin, ShardService shardService) {
        this.plugin       = plugin;
        this.shardService = shardService;
        this.log          = plugin.getLogger();
        this.meta         = buildMeta(plugin);

        var    cfg = plugin.getConfig();
        String p   = "events.end-control.";

        zoneWorldName         = cfg.getString("events.end-control.zone.world", "world_the_end");
        zoneX                 = cfg.getDouble (p + "zone.x",                    0.5);
        zoneY                 = cfg.getDouble (p + "zone.y",                   64.0);
        zoneZ                 = cfg.getDouble (p + "zone.z",                    0.5);
        zoneRadius            = cfg.getDouble (p + "zone.radius",              20.0);
        minZoneParticipants   = cfg.getInt    (p + "min-zone-participants",      1);
        pointsPerCycle        = cfg.getLong   (p + "points-per-cycle",          10L);
        scoreIntervalSeconds  = cfg.getInt    (p + "score-interval-seconds",    30);
        killBonus             = cfg.getLong   (p + "kill-bonus",                 5L);
        streak2Mult           = cfg.getDouble (p + "kill-streak.2",              1.5);
        streak3Mult           = cfg.getDouble (p + "kill-streak.3",              2.0);
        activityTimeoutSeconds= cfg.getLong   (p + "activity-timeout-seconds",  10L);
        deathCooldownSeconds  = cfg.getLong   (p + "death-cooldown-seconds",    15L);
    }

    // =========================================================================
    // GameEvent
    // =========================================================================

    @Override public EventMeta getMeta() { return meta; }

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
        Location zoneCenter = zoneCenter();
        if (zoneCenter == null) {
            log.severe("[EndControl] Zone world '" + zoneWorldName + "' not found — event aborted.");
            return;
        }

        // -- Trackers --
        EndControlSessionStats stats   = new EndControlSessionStats();
        ActivityTracker        activity= new ActivityTracker(activityTimeoutSeconds);
        KillStreakTracker       streaks = new KillStreakTracker();
        ZoneDeathCooldown      deathCd = new ZoneDeathCooldown(deathCooldownSeconds);
        KillCooldownTracker    killCd  = new KillCooldownTracker();
        Set<UUID>              inZone  = ConcurrentHashMap.newKeySet();

        ctx.put(CTX_STATS,      stats);
        ctx.put(CTX_ACTIVITY,   activity);
        ctx.put(CTX_STREAK,     streaks);
        ctx.put(CTX_DEATH_CD,   deathCd);
        ctx.put(CTX_KILL_CD,    killCd);
        ctx.put(CTX_IN_ZONE,    inZone);
        ctx.put(CTX_TICK,       new AtomicInteger(0));
        ctx.put(CTX_START_TIME, Instant.now());

        // -- Hologram / flag --
        FlagHologram hologram = new FlagHologram(zoneCenter);
        hologram.spawn();
        ctx.put(CTX_HOLOGRAM, hologram);

        // -- Zone border blocks --
        ZoneBorderMarker border = new ZoneBorderMarker(zoneCenter, zoneRadius, log);
        border.spawn();
        ctx.put(CTX_BORDER, border);

        // -- BossBar --
        BossBar bossBar = Bukkit.createBossBar(
                ColorUtil.colorize("&5★ КОНТРОЛЬ ЭНДА &7│ &fзагрузка..."),
                BarColor.PURPLE, BarStyle.SOLID);
        bossBar.setProgress(1.0);
        Bukkit.getOnlinePlayers().forEach(bossBar::addPlayer);
        ctx.put(CTX_BOSS_BAR, bossBar);

        // -- Listener --
        EndControlListener listener = new EndControlListener(
                shardService, activity, streaks, deathCd, killCd, stats, ctx,
                bossBar, inZone, zoneCenter, zoneRadius,
                killBonus, streak2Mult, streak3Mult);
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
        ctx.put(CTX_LISTENER, listener);

        // -- Announce --
        globalBroadcast(cfg("messages.announce-start"));
        globalSound(Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.0f);

        log.info("[EndControl] Event started. Zone: " + zoneWorldName
                + " @ (" + zoneX + ", " + zoneY + ", " + zoneZ + ") r=" + zoneRadius);
    }

    // -- Tick (every second) --------------------------------------------------

    @Override
    public void onTick(EventContext ctx) {
        AtomicInteger tick = ctx.get(CTX_TICK, AtomicInteger.class).orElse(null);
        if (tick == null) return;
        int t = tick.incrementAndGet();

        Location zoneCenter = zoneCenter();
        if (zoneCenter == null) return;

        // Update zone membership (entry/exit detection)
        updateZoneMembership(ctx, zoneCenter);

        // Update BossBar and hologram info
        updateDisplay(ctx, t);

        // Draw zone border particles every 3 seconds
        if (t % 3 == 0) drawZoneParticles(zoneCenter);

        // Score eligible players every scoreIntervalSeconds
        if (t % scoreIntervalSeconds == 0) handleScoring(ctx);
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
        return ctx.get(CTX_STATS, EndControlSessionStats.class)
                .map(stats -> buildTopRewards(stats.getLeaderboard()))
                .orElse(List.of());
    }

    private List<PlayerReward> buildTopRewards(List<EndControlSessionStats.PlayerResult> board) {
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
        return ctx.get(CTX_STATS, EndControlSessionStats.class)
                .map(stats -> stats.getLeaderboard().stream()
                        .map(r -> new PlayerSessionStat(
                                r.playerId(),
                                r.points(),
                                r.kills(),
                                r.deaths(),
                                r.maxStreak()))
                        .toList())
                .orElse(List.of());
    }

    // =========================================================================
    // Zone management
    // =========================================================================

    @SuppressWarnings("unchecked")
    private void updateZoneMembership(EventContext ctx, Location zoneCenter) {
        Set<UUID>         inZone  = (Set<UUID>) ctx.get(CTX_IN_ZONE, Set.class).orElse(null);
        ZoneDeathCooldown deathCd = ctx.get(CTX_DEATH_CD, ZoneDeathCooldown.class).orElse(null);
        if (inZone == null) return;

        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID uuid = p.getUniqueId();

            // Wrong world — force-exit
            if (!p.getWorld().equals(zoneCenter.getWorld())) {
                if (inZone.remove(uuid)) notifyExit(p);
                continue;
            }

            boolean nowIn  = isInZone(p.getLocation(), zoneCenter);
            boolean wasIn  = inZone.contains(uuid);
            boolean onCd   = deathCd != null && deathCd.isOnCooldown(uuid);

            if (nowIn && !wasIn) {
                if (onCd) {
                    // Blocked — notify with remaining cooldown
                    long remaining = deathCd.getRemainingSeconds(uuid);
                    p.sendMessage(ColorUtil.colorize(
                            cfg("messages.death-cooldown")
                                    .replace("{time}", String.valueOf(remaining))));
                } else {
                    inZone.add(uuid);
                    notifyEnter(p);
                }
            } else if (!nowIn && wasIn) {
                inZone.remove(uuid);
                notifyExit(p);
            } else if (wasIn && onCd) {
                // Was in zone but now on death cooldown — force-remove
                inZone.remove(uuid);
            }
        }

        // Remove disconnected players
        inZone.removeIf(uuid -> Bukkit.getPlayer(uuid) == null);
    }

    // =========================================================================
    // Scoring
    // =========================================================================

    @SuppressWarnings("unchecked")
    private void handleScoring(EventContext ctx) {
        Set<UUID>              inZone  = (Set<UUID>) ctx.get(CTX_IN_ZONE, Set.class).orElse(null);
        EndControlSessionStats stats   = ctx.get(CTX_STATS,    EndControlSessionStats.class).orElse(null);
        ActivityTracker        activity= ctx.get(CTX_ACTIVITY, ActivityTracker.class).orElse(null);
        ZoneDeathCooldown      deathCd = ctx.get(CTX_DEATH_CD, ZoneDeathCooldown.class).orElse(null);

        if (inZone == null || stats == null) return;

        // Filter: online + active + not on death cooldown
        List<Player> eligible = inZone.stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(p -> activity == null || activity.isActive(p.getUniqueId()))
                .filter(p -> deathCd  == null || !deathCd.isOnCooldown(p.getUniqueId()))
                .toList();

        if (eligible.size() < minZoneParticipants) {
            if (!eligible.isEmpty()) {
                eligible.forEach(p -> p.sendMessage(ColorUtil.colorize(
                        "&8[&5✦&8] &7Недостаточно активных игроков в зоне для начисления очков.")));
            }
            return;
        }

        // Linear point split: alone = full, multiple = base / n (floor 1)
        int  n      = eligible.size();
        long points = n == 1 ? pointsPerCycle : Math.max(1L, pointsPerCycle / n);

        for (Player p : eligible) {
            ctx.addParticipant(p.getUniqueId());
            stats.addPoints(p.getUniqueId(), points);
            shardService.addShardsAsync(p, points, "контроль зоны &7(+" + points + " очков)");
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.6f);
        }
    }

    // =========================================================================
    // Display
    // =========================================================================

    @SuppressWarnings("unchecked")
    private void updateDisplay(EventContext ctx, int tickSeconds) {
        Instant startTime = ctx.get(CTX_START_TIME, Instant.class).orElse(Instant.now());
        long totalSecs    = meta.getActiveDuration().getSeconds();
        long elapsed      = Duration.between(startTime, Instant.now()).getSeconds();
        long remaining    = Math.max(0, totalSecs - elapsed);

        String timer = TimeUtil.formatCountdown(remaining);
        double progress = totalSecs > 0 ? (double) remaining / totalSecs : 0.0;

        // Current leader
        EndControlSessionStats stats = ctx.get(CTX_STATS, EndControlSessionStats.class).orElse(null);
        String leaderStr = "&7—";
        if (stats != null) {
            Optional<UUID> leader = stats.getLeader();
            if (leader.isPresent()) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(leader.get());
                String name = op.getName() != null ? op.getName() : "?";
                leaderStr = "&a" + name + " &f" + stats.getPoints(leader.get()) + " &7очков";
            }
        }

        // In-zone count
        Set<UUID> inZone = (Set<UUID>) ctx.get(CTX_IN_ZONE, Set.class).orElse(null);
        int inZoneCount  = inZone != null ? inZone.size() : 0;

        // BossBar
        BossBar bossBar = ctx.get(CTX_BOSS_BAR, BossBar.class).orElse(null);
        if (bossBar != null) {
            bossBar.setTitle(ColorUtil.colorize(
                    "&5★ КОНТРОЛЬ ЭНДА "
                    + "&8│ &f⏱ " + timer
                    + " &8│ &7" + inZoneCount + " в зоне"
                    + " &8│ " + leaderStr));
            bossBar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
        }

        // Hologram info line
        final String finalLeaderStr  = leaderStr;
        final int    finalZoneCount  = inZoneCount;
        ctx.get(CTX_HOLOGRAM, FlagHologram.class).ifPresent(h ->
                h.updateInfo("&f⏱ " + timer + " &8│ &7" + finalZoneCount + " игр. &8│ &e" + finalLeaderStr));
    }

    private static final Particle.DustOptions ZONE_DUST =
            new Particle.DustOptions(Color.fromRGB(154, 108, 196), 1.5f);

    private void drawZoneParticles(Location center) {
        World world = center.getWorld();
        if (world == null) return;

        // One point per block of circumference — no visible gaps
        int points = (int) Math.ceil(2 * Math.PI * zoneRadius);
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            double x     = center.getX() + zoneRadius * Math.cos(angle);
            double z     = center.getZ() + zoneRadius * Math.sin(angle);

            // Match actual ground height (same logic as ZoneBorderMarker)
            int bx = (int) Math.floor(x);
            int bz = (int) Math.floor(z);
            org.bukkit.block.Block surface = world.getHighestBlockAt(bx, bz);
            double y = surface.getY() + 1.1;

            world.spawnParticle(Particle.REDSTONE,
                    new Location(world, x, y, z), 2, 0, 0.1, 0, 0, ZONE_DUST);
        }
    }

    // =========================================================================
    // Summary
    // =========================================================================

    private void broadcastSummary(EventContext ctx) {
        ctx.get(CTX_STATS, EndControlSessionStats.class).ifPresent(stats -> {
            List<EndControlSessionStats.PlayerResult> board = stats.getLeaderboard();
            if (board.isEmpty()) return;

            String line = ColorUtil.colorize("&8&m━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            Bukkit.broadcastMessage(line);
            Bukkit.broadcastMessage(ColorUtil.colorize(
                    "   &5&l★  КОНТРОЛЬ ЭНДА — ИТОГИ  ★"));
            Bukkit.broadcastMessage(line);

            int rank = 1;
            for (EndControlSessionStats.PlayerResult r
                    : board.subList(0, Math.min(5, board.size()))) {
                OfflinePlayer op   = Bukkit.getOfflinePlayer(r.playerId());
                String        name = op.getName() != null ? op.getName() : r.playerId().toString();

                Bukkit.broadcastMessage(ColorUtil.colorize(String.format(
                        "  &7#%d  &f%-16s  &e%d очков  &8│ &7%d☠  %d✝  &dСерия: %d",
                        rank, name, r.points(), r.kills(), r.deaths(), r.maxStreak())));
                rank++;
            }

            Bukkit.broadcastMessage(line);

            // Announce winner
            if (!board.isEmpty()) {
                EndControlSessionStats.PlayerResult winner = board.get(0);
                OfflinePlayer op   = Bukkit.getOfflinePlayer(winner.playerId());
                String        name = op.getName() != null ? op.getName() : "?";
                globalBroadcast("&5&l[КОНТРОЛЬ ЭНДА] &dПобедил &f" + name
                        + " &7с &e" + winner.points() + " &7очками!");
            }
        });
    }

    // =========================================================================
    // Teardown
    // =========================================================================

    private void teardown(EventContext ctx) {
        ctx.get(CTX_LISTENER, EndControlListener.class)
           .ifPresent(HandlerList::unregisterAll);

        ctx.get(CTX_HOLOGRAM, FlagHologram.class)
           .ifPresent(FlagHologram::remove);

        ctx.get(CTX_BORDER, ZoneBorderMarker.class)
           .ifPresent(ZoneBorderMarker::remove);

        ctx.get(CTX_BOSS_BAR, BossBar.class).ifPresent(bar -> {
            bar.removeAll();
            bar.setVisible(false);
        });

        ctx.get(CTX_ACTIVITY, ActivityTracker.class)     .ifPresent(ActivityTracker::clear);
        ctx.get(CTX_STREAK,   KillStreakTracker.class)  .ifPresent(KillStreakTracker::clear);
        ctx.get(CTX_DEATH_CD, ZoneDeathCooldown.class)  .ifPresent(ZoneDeathCooldown::clear);
        ctx.get(CTX_KILL_CD,  KillCooldownTracker.class).ifPresent(KillCooldownTracker::clear);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private boolean isInZone(Location loc, Location center) {
        if (loc.getWorld() == null || !loc.getWorld().equals(center.getWorld())) return false;
        double dx = loc.getX() - center.getX();
        double dz = loc.getZ() - center.getZ();
        return (dx * dx + dz * dz) <= zoneRadius * zoneRadius;
    }

    private Location zoneCenter() {
        World w = Bukkit.getWorld(zoneWorldName);
        return w == null ? null : new Location(w, zoneX, zoneY, zoneZ);
    }

    private void notifyEnter(Player p) {
        p.sendMessage(ColorUtil.colorize(cfg("messages.zone-enter")));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.4f);
    }

    private void notifyExit(Player p) {
        p.sendMessage(ColorUtil.colorize(cfg("messages.zone-exit")));
    }

    private void globalBroadcast(String message) {
        if (message == null || message.isEmpty()) return;
        String colored = ColorUtil.colorize(message);
        try {
            Bukkit.getServer().dispatchCommand(
                    Bukkit.getServer().getConsoleSender(), "cmi broadcast " + colored);
        } catch (Exception e) {
            Bukkit.broadcastMessage(colored);
        }
    }

    private void globalSound(Sound sound, float volume, float pitch) {
        Bukkit.getOnlinePlayers().forEach(p ->
                p.playSound(p.getLocation(), sound, volume, pitch));
    }

    private String cfg(String subKey) {
        return plugin.getConfig().getString("events.end-control." + subKey, "");
    }

    // =========================================================================
    // Meta
    // =========================================================================

    private static EventMeta buildMeta(VGSurvivalPlugin plugin) {
        var    cfg = plugin.getConfig();
        String p   = "events.end-control.";

        Material icon;
        try {
            icon = Material.valueOf(cfg.getString(p + "icon", "END_CRYSTAL").toUpperCase());
        } catch (IllegalArgumentException e) {
            icon = Material.END_CRYSTAL;
        }

        return new EventMeta.Builder("end-control")
                .displayName(ColorUtil.colorize(
                        cfg.getString(p + "display-name", "&5&lКонтроль Энда")))
                .description(ColorUtil.colorize(
                        cfg.getString(p + "description", "&7FFA: удержите зону в Энде")))
                .icon(icon)
                .minPlayers(cfg.getInt(p + "min-players", 3))
                .prepareDuration(Duration.ofSeconds(cfg.getInt(p + "prepare-seconds", 30)))
                .activeDuration(Duration.ofMinutes(cfg.getInt(p + "active-minutes", 15)))
                .cooldownDuration(Duration.ofHours(cfg.getInt(p + "cooldown-hours", 1)))
                .allowConsecutive(cfg.getBoolean(p + "consecutive", false))
                .build();
    }
}
