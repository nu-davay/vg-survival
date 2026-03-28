package ru.vgsurvival.shard;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.util.ColorUtil;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * High-level service for the shard (осколок) currency.
 *
 * Use {@link #addShardsAsync} for calls from game event handlers and tick
 * callbacks — the database write runs off the main thread, and the player
 * notification is posted back to the main thread.
 *
 * The synchronous {@link #addShards(Player, long, String)} overloads exist only
 * for startup/shutdown paths where scheduling is unavailable.
 */
public final class ShardService {

    private static final String PREFIX = ColorUtil.colorize("&8[&6⬡&8] ");

    private final ShardRepository  repo;
    private final Logger           log;
    private final VGSurvivalPlugin plugin;

    public ShardService(ShardRepository repo, Logger log, VGSurvivalPlugin plugin) {
        this.repo   = repo;
        this.log    = log;
        this.plugin = plugin;
    }

    // -- Balance queries ------------------------------------------------------

    public long getBalance(UUID playerId) {
        return repo.getBalance(playerId);
    }

    // -- Async mutations (preferred for gameplay code) ------------------------

    /**
     * Add {@code amount} shards off the main thread.
     * The DB write is async; the player notification is delivered on the main thread.
     */
    public void addShardsAsync(Player player, long amount, String reason) {
        UUID uuid = player.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long newBalance = repo.addBalance(uuid, amount, reason);
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) notifyPlayer(online, amount, reason, newBalance);
            });
        });
    }

    /**
     * UUID variant — resolves the online player for notification on the main thread.
     */
    public void addShardsAsync(UUID playerId, long amount, String reason) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long newBalance = repo.addBalance(playerId, amount, reason);
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player online = Bukkit.getPlayer(playerId);
                if (online != null) notifyPlayer(online, amount, reason, newBalance);
            });
        });
    }

    // -- Synchronous mutations (startup / shutdown only) ----------------------

    /**
     * Synchronous add — blocks the calling thread for the DB round-trip.
     * Only use when the Bukkit scheduler is unavailable (e.g. onDisable).
     */
    public long addShards(Player player, long amount, String reason) {
        long newBalance = repo.addBalance(player.getUniqueId(), amount, reason);
        notifyPlayer(player, amount, reason, newBalance);
        return newBalance;
    }

    /** @see #addShards(Player, long, String) */
    public long addShards(UUID playerId, long amount, String reason) {
        long newBalance = repo.addBalance(playerId, amount, reason);
        Player online = Bukkit.getPlayer(playerId);
        if (online != null) notifyPlayer(online, amount, reason, newBalance);
        return newBalance;
    }

    // -- Transaction history --------------------------------------------------

    public List<ShardTransaction> getTransactions(UUID playerId, int limit) {
        return repo.getTransactions(playerId, limit);
    }

    // -- Leaderboard ----------------------------------------------------------

    public List<Map.Entry<UUID, Long>> getTopPlayers(int limit) {
        return repo.getTopPlayers(limit);
    }

    // -- Internals ------------------------------------------------------------

    private void notifyPlayer(Player player, long amount, String reason, long newBalance) {
        if (amount >= 0) {
            player.sendMessage(PREFIX
                    + ColorUtil.colorize("&a+" + amount + " ⬡  &7" + reason
                    + "  &8│ &fБаланс: &e" + newBalance + " ⬡"));
            player.playSound(player.getLocation(),
                    Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.3f);
        } else {
            long abs = Math.abs(amount);
            player.sendMessage(PREFIX
                    + ColorUtil.colorize("&c-" + abs + " ⬡  &7" + reason
                    + "  &8│ &fБаланс: &e" + newBalance + " ⬡"));
            player.playSound(player.getLocation(),
                    Sound.BLOCK_GLASS_BREAK, 0.6f, 0.8f);
        }
        log.fine("[Shards] " + player.getName() + " "
                + (amount >= 0 ? "+" : "") + amount + " → " + newBalance + " (" + reason + ")");
    }
}
