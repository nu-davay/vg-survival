package ru.vgsurvival.features.judgment;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;
import ru.vgsurvival.VGSurvivalPlugin;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class JudgmentHourManager {

    private final VGSurvivalPlugin plugin;
    private final List<BukkitTask> tasks = new ArrayList<>();
    // worldName -> (regionId -> saved pvp flag state)
    private final Map<String, Map<String, StateFlag.State>> savedFlags = new HashMap<>();
    private boolean active = false;

    public JudgmentHourManager(VGSurvivalPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (!plugin.getConfig().getBoolean("judgment-hour.enabled", true)) {
            plugin.getLogger().info("[JudgmentHour] Disabled in config.");
            return;
        }
        scheduleEvents();
    }

    public void stop() {
        cancelAllTasks();
        if (active) {
            restorePvpFlags();
            active = false;
        }
    }

    // -------------------------------------------------------------------------

    private void scheduleEvents() {
        cancelAllTasks();

        String tzId = plugin.getConfig().getString("judgment-hour.timezone", "Europe/Moscow");
        String startTimeStr = plugin.getConfig().getString("judgment-hour.start-time", "20:00");
        int durationMinutes = plugin.getConfig().getInt("judgment-hour.duration-minutes", 60);

        ZoneId zone;
        try {
            zone = ZoneId.of(tzId);
        } catch (Exception e) {
            plugin.getLogger().warning("[JudgmentHour] Invalid timezone '" + tzId + "', falling back to UTC.");
            zone = ZoneId.of("UTC");
        }

        LocalTime startTime;
        try {
            startTime = LocalTime.parse(startTimeStr, DateTimeFormatter.ofPattern("HH:mm"));
        } catch (Exception e) {
            plugin.getLogger().warning("[JudgmentHour] Invalid start-time '" + startTimeStr + "'. Expected HH:mm format.");
            return;
        }

        ZonedDateTime now = ZonedDateTime.now(zone);
        ZonedDateTime judgmentStart = now.toLocalDate().atTime(startTime).atZone(zone);
        ZonedDateTime judgmentEnd = judgmentStart.plusMinutes(durationMinutes);

        // Today's event is fully over — move to tomorrow
        if (!now.isBefore(judgmentEnd)) {
            judgmentStart = judgmentStart.plusDays(1);
            judgmentEnd = judgmentEnd.plusDays(1);
        }

        // Currently inside judgment hour
        if (!now.isBefore(judgmentStart) && now.isBefore(judgmentEnd)) {
            if (!active) {
                active = true;
                savePvpFlags();
                enablePvpInAllRegions();
                plugin.getLogger().info("[JudgmentHour] Server started mid-hour. PVP enabled.");
            }
            final ZonedDateTime endRef = judgmentEnd;
            scheduleDelayed(Duration.between(now, endRef), this::onEnd);
            return;
        }

        // Schedule upcoming events
        ZonedDateTime warn5 = judgmentStart.minusMinutes(5);
        ZonedDateTime warn1 = judgmentStart.minusMinutes(1);

        Duration until5 = Duration.between(now, warn5);
        Duration until1 = Duration.between(now, warn1);
        Duration untilStart = Duration.between(now, judgmentStart);
        Duration untilEnd = Duration.between(now, judgmentEnd);

        String msg5 = plugin.getConfig().getString("judgment-hour.messages.announce-5min", "");
        String msg1 = plugin.getConfig().getString("judgment-hour.messages.announce-1min", "");

        if (!until5.isNegative()) {
            scheduleDelayed(until5, () -> broadcast(msg5));
        }
        if (!until1.isNegative()) {
            scheduleDelayed(until1, () -> broadcast(msg1));
        }
        scheduleDelayed(untilStart, this::onStart);
        scheduleDelayed(untilEnd, this::onEnd);

        plugin.getLogger().info("[JudgmentHour] Next start: " + judgmentStart
                + " | End: " + judgmentEnd);
    }

    private void onStart() {
        active = true;
        savePvpFlags();
        enablePvpInAllRegions();
        broadcast(plugin.getConfig().getString("judgment-hour.messages.announce-start", ""));
    }

    private void onEnd() {
        active = false;
        restorePvpFlags();
        broadcast(plugin.getConfig().getString("judgment-hour.messages.announce-end", ""));
        // Reschedule for the next day
        Bukkit.getScheduler().runTaskLater(plugin, this::scheduleEvents, 20L);
    }

    // -------------------------------------------------------------------------

    private void savePvpFlags() {
        savedFlags.clear();
        WorldGuard wg = WorldGuard.getInstance();
        for (World world : Bukkit.getWorlds()) {
            RegionManager rm = wg.getPlatform().getRegionContainer()
                    .get(BukkitAdapter.adapt(world));
            if (rm == null) continue;
            Map<String, StateFlag.State> worldMap = new HashMap<>();
            for (Map.Entry<String, ProtectedRegion> entry : rm.getRegions().entrySet()) {
                worldMap.put(entry.getKey(), entry.getValue().getFlag(Flags.PVP));
            }
            savedFlags.put(world.getName(), worldMap);
        }
    }

    private void enablePvpInAllRegions() {
        WorldGuard wg = WorldGuard.getInstance();
        int count = 0;
        for (World world : Bukkit.getWorlds()) {
            RegionManager rm = wg.getPlatform().getRegionContainer()
                    .get(BukkitAdapter.adapt(world));
            if (rm == null) continue;
            for (ProtectedRegion region : rm.getRegions().values()) {
                region.setFlag(Flags.PVP, StateFlag.State.ALLOW);
                count++;
            }
        }
        plugin.getLogger().info("[JudgmentHour] PVP ENABLED in " + count + " regions.");
    }

    private void restorePvpFlags() {
        WorldGuard wg = WorldGuard.getInstance();
        int count = 0;
        for (World world : Bukkit.getWorlds()) {
            RegionManager rm = wg.getPlatform().getRegionContainer()
                    .get(BukkitAdapter.adapt(world));
            if (rm == null) continue;
            Map<String, StateFlag.State> worldMap = savedFlags.get(world.getName());
            for (Map.Entry<String, ProtectedRegion> entry : rm.getRegions().entrySet()) {
                StateFlag.State original = worldMap != null
                        ? worldMap.get(entry.getKey())
                        : null;
                entry.getValue().setFlag(Flags.PVP, original);
                count++;
            }
        }
        savedFlags.clear();
        plugin.getLogger().info("[JudgmentHour] PVP RESTORED in " + count + " regions.");
    }

    // -------------------------------------------------------------------------

    private void broadcast(String message) {
        if (message == null || message.isEmpty()) return;
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "cmi broadcast " + message);
    }

    private void scheduleDelayed(Duration delay, Runnable action) {
        long ticks = Math.max(1L, delay.getSeconds() * 20L);
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, action, ticks);
        tasks.add(task);
    }

    private void cancelAllTasks() {
        for (BukkitTask task : tasks) {
            if (!task.isCancelled()) task.cancel();
        }
        tasks.clear();
    }

    public boolean isActive() {
        return active;
    }
}
