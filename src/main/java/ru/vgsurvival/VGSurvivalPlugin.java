package ru.vgsurvival;

import org.bukkit.plugin.java.JavaPlugin;
import ru.vgsurvival.command.AdminCommand;
import ru.vgsurvival.command.PlayerCommand;
import ru.vgsurvival.core.orchestrator.EventOrchestrator;
import ru.vgsurvival.core.registry.EventRegistry;
import ru.vgsurvival.core.reward.RewardService;
import ru.vgsurvival.core.schedule.ScheduleService;
import ru.vgsurvival.core.storage.StorageService;
import ru.vgsurvival.database.DatabaseManager;
import ru.vgsurvival.events.endcontrol.EndControlEvent;
import ru.vgsurvival.events.judgment.JudgmentHourEvent;
import ru.vgsurvival.events.judgment.JudgmentRegionRepository;
import ru.vgsurvival.gui.GuiListener;
import ru.vgsurvival.papi.VGSPapiExpansion;
import ru.vgsurvival.shard.ShardRepository;
import ru.vgsurvival.shard.ShardService;

import java.util.Objects;

public final class VGSurvivalPlugin extends JavaPlugin {

    private DatabaseManager          databaseManager;
    private ShardRepository          shardRepository;
    private ShardService             shardService;
    private StorageService           storageService;
    private EventRegistry            eventRegistry;
    private RewardService            rewardService;
    private EventOrchestrator        orchestrator;
    private ScheduleService          scheduleService;
    private GuiListener              guiListener;
    private JudgmentRegionRepository judgmentRegionRepo;

    // =========================================================================
    // Lifecycle
    // =========================================================================

    @Override
    public void onEnable() {
        saveDefaultConfig();

        // 1. Database (shared connection pool for the whole plugin)
        try {
            databaseManager = new DatabaseManager(getConfig(), getLogger());
        } catch (Exception e) {
            getLogger().severe("Failed to connect to MySQL: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // 2. Persistence services (all backed by the same MySQL pool)
        shardRepository = new ShardRepository(databaseManager, getLogger());
        shardService    = new ShardService(shardRepository, getLogger(), this);
        storageService  = new StorageService(databaseManager, getLogger());

        // 3. Core services
        eventRegistry        = new EventRegistry();
        rewardService        = new RewardService(this);
        judgmentRegionRepo   = new JudgmentRegionRepository(this);
        orchestrator    = new EventOrchestrator(this, eventRegistry, storageService, rewardService);
        scheduleService = new ScheduleService(this, databaseManager, orchestrator);

        // 4. Register game events
        registerGameEvents();

        // 5. Register GUI listener
        guiListener = new GuiListener(orchestrator);
        getServer().getPluginManager().registerEvents(guiListener, this);

        // 6. Register commands
        AdminCommand adminCmd = new AdminCommand(this, orchestrator, eventRegistry, storageService, scheduleService, judgmentRegionRepo);
        Objects.requireNonNull(getCommand("vgevent")).setExecutor(adminCmd);
        Objects.requireNonNull(getCommand("vgevent")).setTabCompleter(adminCmd);

        PlayerCommand playerCmd = new PlayerCommand(
                this, orchestrator, guiListener, shardService, storageService);
        Objects.requireNonNull(getCommand("event")).setExecutor(playerCmd);
        Objects.requireNonNull(getCommand("event")).setTabCompleter(playerCmd);

        // 7. Start orchestrator and schedule service one tick after enable
        getServer().getScheduler().runTaskLater(this, () -> {
            orchestrator.start();
            scheduleService.start();
        }, 20L);

        // 8. Register PlaceholderAPI expansion if available
        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new VGSPapiExpansion(this, orchestrator, shardService).register();
            getLogger().info("[PAPI] Placeholders registered.");
        }

        getLogger().info("VGSurvival enabled.");
    }

    @Override
    public void onDisable() {
        if (scheduleService  != null) scheduleService.stop();
        if (orchestrator     != null) orchestrator.stop();
        if (databaseManager  != null) databaseManager.close();
        getLogger().info("VGSurvival disabled.");
    }

    // =========================================================================
    // Event registration
    // =========================================================================

    private void registerGameEvents() {
        if (getConfig().getBoolean("events.judgment-hour.enabled", true)) {
            eventRegistry.register(new JudgmentHourEvent(this, shardService, judgmentRegionRepo));
            getLogger().info("[Events] Registered: judgment-hour");
        }
        if (getConfig().getBoolean("events.end-control.enabled", true)) {
            eventRegistry.register(new EndControlEvent(this, shardService));
            getLogger().info("[Events] Registered: end-control");
        }
    }

    // =========================================================================
    // Accessors
    // =========================================================================

    /**
     * Reloads config.yml and re-registers all game events with fresh values.
     * Safe to call while an event is running — the running event keeps its
     * existing object; the registry is only consulted for the next voting round.
     */
    public void reloadPlugin() {
        reloadConfig();
        eventRegistry.clearEvents();
        registerGameEvents();
        getLogger().info("VGSurvival config reloaded.");
    }

    public DatabaseManager   getDatabaseManager() { return databaseManager; }
    public ShardService      getShardService()    { return shardService; }
    public EventRegistry     getEventRegistry()   { return eventRegistry; }
    public StorageService    getStorageService()  { return storageService; }
    public EventOrchestrator getOrchestrator()    { return orchestrator; }
}
