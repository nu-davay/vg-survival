package ru.vgsurvival.events.judgment;

import org.bukkit.Sound;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import ru.vgsurvival.api.event.EventContext;
import ru.vgsurvival.shard.ShardService;
import ru.vgsurvival.util.ColorUtil;

/**
 * Bukkit event listener active only while a Judgment Hour session is running.
 *
 * Registered on {@link JudgmentHourEvent#onStart} and unregistered on
 * {@link JudgmentHourEvent#onFinish} / {@link JudgmentHourEvent#onForceStop}.
 */
public final class JudgmentEventListener implements Listener {

    private static final String PREFIX = ColorUtil.colorize("&8[&c&lСудный час&8] ");

    private final ShardService      shardService;
    private final KillTracker       killTracker;
    private final EventSessionStats sessionStats;
    private final EventContext      ctx;
    private final BossBar           bossBar;

    private final long shardsPerKill;
    private final long shardsOnDeath;

    public JudgmentEventListener(ShardService shardService,
                                  KillTracker killTracker,
                                  EventSessionStats sessionStats,
                                  EventContext ctx,
                                  BossBar bossBar,
                                  long shardsPerKill,
                                  long shardsOnDeath) {
        this.shardService  = shardService;
        this.killTracker   = killTracker;
        this.sessionStats  = sessionStats;
        this.ctx           = ctx;
        this.bossBar       = bossBar;
        this.shardsPerKill = shardsPerKill;
        this.shardsOnDeath = shardsOnDeath;
    }

    // =========================================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();

        ctx.addParticipant(victim.getUniqueId());

        // -- Victim: lose shards ---------------------------------------------
        shardService.addShardsAsync(victim, -shardsOnDeath, "смерть");
        sessionStats.addShards(victim.getUniqueId(), -shardsOnDeath);
        sessionStats.recordDeath(victim.getUniqueId());

        // -- Killer: earn shards (if applicable) -----------------------------
        if (killer == null || killer.equals(victim)) return;

        ctx.addParticipant(killer.getUniqueId());

        KillTracker.KillReward reward = killTracker.evaluate(
                killer.getUniqueId(), victim.getUniqueId());

        // Always record the kill (for future anti-farm checks)
        killTracker.recordKill(killer.getUniqueId(), victim.getUniqueId());
        sessionStats.recordKill(killer.getUniqueId());

        switch (reward) {
            case NONE -> {
                killer.sendMessage(PREFIX + ColorUtil.colorize(
                        "&7Убийство: &cосколки не начислены &8(антифарм)"));
                killer.playSound(killer.getLocation(),
                        Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.5f);
            }
            case HALF -> {
                long amount = shardsPerKill / 2;
                shardService.addShardsAsync(killer, amount,
                        "убийство " + victim.getName() + " &8(повтор, -50%)");
                sessionStats.addShards(killer.getUniqueId(), amount);
                killer.playSound(killer.getLocation(),
                        Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 0.8f);
            }
            case FULL -> {
                shardService.addShardsAsync(killer, shardsPerKill,
                        "убийство " + victim.getName());
                sessionStats.addShards(killer.getUniqueId(), shardsPerKill);
                killer.playSound(killer.getLocation(),
                        Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (bossBar != null) bossBar.addPlayer(event.getPlayer());
    }
}
