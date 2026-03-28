package ru.vgsurvival.core.reward;

import org.bukkit.entity.Player;
import ru.vgsurvival.VGSurvivalPlugin;
import ru.vgsurvival.api.reward.Reward;

/**
 * Executes a console command as a reward, replacing {@code {player}} with the
 * player's name. This covers virtually any reward scenario: give items, money,
 * experience, custom plugin rewards, etc.
 *
 * Example: {@code "eco give {player} 500"}
 */
public final class CommandReward implements Reward {

    private final String command;

    public CommandReward(String command) {
        this.command = command;
    }

    @Override
    public void grant(VGSurvivalPlugin plugin, Player player) {
        String cmd = command.replace("{player}", player.getName());
        plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), cmd);
    }

    @Override
    public String describe() { return "command: " + command; }
}
