package ru.vgsurvival.core.reward;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.reward.PlayerReward;
import ru.vgsurvival.api.reward.Reward;

import java.util.List;
import java.util.logging.Logger;

/**
 * Distributes reward bundles built by the event after it finishes normally.
 * Only online players receive their rewards; offline players' rewards are silently skipped.
 */
public final class RewardService {

    private final VGSurvivalPlugin plugin;
    private final Logger           log;

    public RewardService(VGSurvivalPlugin plugin) {
        this.plugin = plugin;
        this.log    = plugin.getLogger();
    }

    /**
     * Grant all rewards from the provided list.
     * Must be called on the main server thread.
     */
    public void distribute(List<PlayerReward> rewards) {
        if (rewards == null || rewards.isEmpty()) return;

        for (PlayerReward bundle : rewards) {
            Player player = Bukkit.getPlayer(bundle.playerId());
            if (player == null || !player.isOnline()) continue;

            for (Reward reward : bundle.rewards()) {
                try {
                    reward.grant(plugin, player);
                    log.fine("[Rewards] Granted to " + player.getName() + ": " + reward.describe());
                } catch (Exception e) {
                    log.warning("[Rewards] Failed to grant '" + reward.describe()
                            + "' to " + player.getName() + ": " + e.getMessage());
                }
            }
        }
    }
}
