package ru.vgsurvival.events.judgment;

import org.bukkit.configuration.file.YamlConfiguration;
import ru.vgsurvival.VGSurvivalPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Persistent store for the WorldGuard region IDs used by {@link JudgmentHourEvent}.
 *
 * <p>Data is kept in {@code <dataFolder>/judgment_regions.yml}.
 * On first run the list is seeded from {@code events.judgment-hour.regions} in the
 * main config so existing servers don't need to re-configure anything.
 */
public final class JudgmentRegionRepository {

    private static final String FILE_NAME = "judgment_regions.yml";
    private static final String KEY       = "regions";

    private final File             file;
    private final LinkedHashSet<String> regions = new LinkedHashSet<>();

    public JudgmentRegionRepository(VGSurvivalPlugin plugin) {
        this.file = new File(plugin.getDataFolder(), FILE_NAME);

        if (file.exists()) {
            load();
        } else {
            // First run: seed from main config
            List<String> fromConfig = plugin.getConfig()
                    .getStringList("events.judgment-hour.regions");
            regions.addAll(fromConfig);
            save();
            plugin.getLogger().info("[JudgmentRegions] Created " + FILE_NAME
                    + " with " + regions.size() + " region(s) from config.yml.");
        }
    }

    // -------------------------------------------------------------------------

    /** Returns an unmodifiable snapshot of current region IDs. */
    public Set<String> getAll() {
        return Collections.unmodifiableSet(regions);
    }

    /**
     * Adds a region ID.
     * @return {@code false} if it was already present
     */
    public boolean add(String regionId) {
        if (!regions.add(regionId)) return false;
        save();
        return true;
    }

    /**
     * Removes a region ID.
     * @return {@code false} if it was not present
     */
    public boolean remove(String regionId) {
        if (!regions.remove(regionId)) return false;
        save();
        return true;
    }

    // -------------------------------------------------------------------------

    private void load() {
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        regions.addAll(cfg.getStringList(KEY));
    }

    private void save() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set(KEY, new ArrayList<>(regions));
        try {
            cfg.save(file);
        } catch (IOException e) {
            // Non-fatal; in-memory state is still correct
            throw new RuntimeException("Failed to save " + FILE_NAME, e);
        }
    }
}
