package ru.vgsurvival;

import org.bukkit.plugin.java.JavaPlugin;
import ru.vgsurvival.features.judgment.JudgmentHourManager;

public class VGSurvivalPlugin extends JavaPlugin {

    private JudgmentHourManager judgmentHourManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        judgmentHourManager = new JudgmentHourManager(this);

        // Delayed start to ensure worlds and WorldGuard regions are fully loaded
        getServer().getScheduler().runTaskLater(this, judgmentHourManager::start, 20L);

        getLogger().info("VGSurvival enabled.");
    }

    @Override
    public void onDisable() {
        if (judgmentHourManager != null) {
            judgmentHourManager.stop();
        }
        getLogger().info("VGSurvival disabled.");
    }

    public JudgmentHourManager getJudgmentHourManager() {
        return judgmentHourManager;
    }
}
