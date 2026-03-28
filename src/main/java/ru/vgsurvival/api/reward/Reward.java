package ru.vgsurvival.api.reward;

import org.bukkit.entity.Player;
import ru.vgsurvival.VGSurvivalPlugin;

/**
 * A single reward that can be granted to a player.
 *
 * Built-in implementations: {@link ru.vgsurvival.core.reward.CommandReward}.
 * Custom implementations can be added without changing core code.
 */
public interface Reward {

    /**
     * Grant this reward to {@code player}.
     * Always called on the main thread.
     */
    void grant(VGSurvivalPlugin plugin, Player player);

    /** Human-readable description for logging/admin display. */
    String describe();
}
