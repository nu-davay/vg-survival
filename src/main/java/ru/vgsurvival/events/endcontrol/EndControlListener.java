package ru.vgsurvival.events.endcontrol;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import ru.vgsurvival.api.event.EventContext;
import ru.vgsurvival.shard.ShardService;
import ru.vgsurvival.util.ColorUtil;

import java.util.Set;
import java.util.UUID;

/**
 * Bukkit event listener active only during an End Control session.
 *
 * Responsibilities:
 * <ul>
 *   <li>Handle kill/death events — apply kill bonuses, streak multipliers, death cooldown.</li>
 *   <li>Track player activity (movement + combat) for the activity gate.</li>
 *   <li>Add players who join mid-event to the BossBar.</li>
 * </ul>
 *
 * Registered in {@link EndControlEvent#onStart} and unregistered in
 * {@link EndControlEvent#onFinish} / {@link EndControlEvent#onForceStop}.
 */
public final class EndControlListener implements Listener {

    private static final String PREFIX = ColorUtil.colorize("&8[&5★&8] ");

    private final ShardService           shardService;
    private final ActivityTracker        activityTracker;
    private final KillStreakTracker      killStreakTracker;
    private final ZoneDeathCooldown      deathCooldown;
    private final KillCooldownTracker    killCooldown;
    private final EndControlSessionStats sessionStats;
    private final EventContext           ctx;
    private final BossBar                bossBar;
    private final Set<UUID>              inZone;

    private final Location zoneCenter;
    private final double   zoneRadius;
    private final long     killBonus;
    private final double   streak2Mult;
    private final double   streak3Mult;

    public EndControlListener(ShardService shardService,
                               ActivityTracker activityTracker,
                               KillStreakTracker killStreakTracker,
                               ZoneDeathCooldown deathCooldown,
                               KillCooldownTracker killCooldown,
                               EndControlSessionStats sessionStats,
                               EventContext ctx,
                               BossBar bossBar,
                               Set<UUID> inZone,
                               Location zoneCenter,
                               double zoneRadius,
                               long killBonus,
                               double streak2Mult,
                               double streak3Mult) {
        this.shardService     = shardService;
        this.activityTracker  = activityTracker;
        this.killStreakTracker = killStreakTracker;
        this.deathCooldown    = deathCooldown;
        this.killCooldown     = killCooldown;
        this.sessionStats     = sessionStats;
        this.ctx              = ctx;
        this.bossBar          = bossBar;
        this.inZone           = inZone;
        this.zoneCenter       = zoneCenter;
        this.zoneRadius       = zoneRadius;
        this.killBonus        = killBonus;
        this.streak2Mult      = streak2Mult;
        this.streak3Mult      = streak3Mult;
    }

    // =========================================================================
    // Kill / Death
    // =========================================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();

        // Check physical location — inZone excludes players on death cooldown,
        // but kill bonus should fire whenever the victim is physically in the zone
        boolean victimWasInZone = inZone.contains(victim.getUniqueId())
                || isInZone(victim.getLocation());

        // Record death — resets zone eligibility for cooldown duration
        deathCooldown.recordDeath(victim.getUniqueId());
        killStreakTracker.recordDeath(victim.getUniqueId());
        sessionStats.recordDeath(victim.getUniqueId());
        inZone.remove(victim.getUniqueId());
        ctx.addParticipant(victim.getUniqueId());

        if (killer == null || killer.equals(victim)) return;

        // Guard 1: killer must be in the zone
        if (!isInZone(killer.getLocation())) return;

        // Guard 2: victim must have been in the zone
        if (!victimWasInZone) {
            killer.sendMessage(PREFIX + ColorUtil.colorize(
                    "&7Убийство: &cбонус не начислен &8(жертва вне зоны)"));
            return;
        }

        // Guard 3: anti-farm cooldown check
        KillCooldownTracker.KillReward reward =
                killCooldown.evaluate(killer.getUniqueId(), victim.getUniqueId());
        killCooldown.recordKill(killer.getUniqueId(), victim.getUniqueId());

        if (reward == KillCooldownTracker.KillReward.NONE) {
            killStreakTracker.recordDeath(killer.getUniqueId()); // streak сбрасывается при фарме
            killer.sendMessage(PREFIX + ColorUtil.colorize(
                    "&7Убийство: &cосколки не начислены &8(антифарм)"));
            killer.playSound(killer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.5f);
            return;
        }

        int    streak     = killStreakTracker.recordKill(killer.getUniqueId());
        double multiplier = streakMultiplier(streak);
        double cdFactor   = reward == KillCooldownTracker.KillReward.HALF ? 0.5 : 1.0;
        long   bonus      = Math.round(killBonus * multiplier * cdFactor);

        sessionStats.recordKill(killer.getUniqueId(), bonus);
        sessionStats.updateMaxStreak(killer.getUniqueId(), streak);
        ctx.addParticipant(killer.getUniqueId());

        String reason = reward == KillCooldownTracker.KillReward.HALF
                ? "убийство " + victim.getName() + " &8(антифарм −50%)"
                : buildKillReason(streak, multiplier, victim.getName());
        shardService.addShardsAsync(killer, bonus, reason);
        killer.playSound(killer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);

        if (reward == KillCooldownTracker.KillReward.HALF) {
            killer.sendMessage(PREFIX + ColorUtil.colorize(
                    "&eУбийство &f" + victim.getName()
                    + " &8│ &c−50% антифарм &8│ &6+" + bonus + " ⬡"));
        } else if (streak >= 2) {
            killer.sendMessage(PREFIX + ColorUtil.colorize(
                    "&eСерия убийств &6×" + streak
                    + " &8│ &7множитель ×" + multiplier));
        }
    }

    // =========================================================================
    // Activity tracking
    // =========================================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to   = event.getTo();
        if (to == null) return;
        // Ignore pure head-rotation without position change
        if (from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) return;
        activityTracker.recordActivity(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        trackActivity(event.getDamager());
        trackActivity(event.getEntity());
    }

    // =========================================================================
    // Late-joining players
    // =========================================================================

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (bossBar != null) bossBar.addPlayer(event.getPlayer());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private boolean isInZone(Location loc) {
        if (loc.getWorld() == null || !loc.getWorld().equals(zoneCenter.getWorld())) return false;
        double dx = loc.getX() - zoneCenter.getX();
        double dz = loc.getZ() - zoneCenter.getZ();
        return (dx * dx + dz * dz) <= zoneRadius * zoneRadius;
    }

    private double streakMultiplier(int streak) {
        if (streak >= 3) return streak3Mult;
        if (streak == 2) return streak2Mult;
        return 1.0;
    }

    private String buildKillReason(int streak, double mult, String victimName) {
        if (streak >= 2) {
            return "убийство " + victimName + " &8(серия " + streak + ", ×" + mult + ")";
        }
        return "убийство в зоне: " + victimName;
    }

    private void trackActivity(Entity entity) {
        if (entity instanceof Player p) activityTracker.recordActivity(p.getUniqueId());
    }
}
