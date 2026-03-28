package ru.vgsurvival.events.endcontrol;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Places a continuous ring of {@link Material#AMETHYST_BLOCK} along the
 * perimeter of the End Control zone, adapting to the terrain height at each point.
 *
 * <p>Original block data is saved before placement and fully restored when
 * {@link #remove()} is called.
 */
public final class ZoneBorderMarker {

    private final Location center;
    private final double   radius;
    private final Logger   log;

    /** Saved as insertion-ordered map to keep removal deterministic. */
    private final Map<Location, BlockData> saved = new LinkedHashMap<>();

    public ZoneBorderMarker(Location center, double radius, Logger log) {
        this.center = center;
        this.radius = radius;
        this.log    = log;
    }

    // -------------------------------------------------------------------------

    /**
     * Scan the perimeter and place amethyst blocks at ground level.
     * Must be called on the main server thread.
     */
    public void spawn() {
        World world = center.getWorld();
        if (world == null) return;

        // Number of points = circumference in blocks → no visible gaps
        int points = (int) Math.ceil(2 * Math.PI * radius);

        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            int bx = (int) Math.floor(center.getX() + radius * Math.cos(angle));
            int bz = (int) Math.floor(center.getZ() + radius * Math.sin(angle));

            Block surface = world.getHighestBlockAt(bx, bz);

            // Skip positions over void or air columns
            if (surface.getType() == Material.AIR
                    || surface.getType() == Material.VOID_AIR
                    || surface.getType() == Material.CAVE_AIR) {
                continue;
            }

            Location loc = surface.getLocation();
            // Only save + place once per block (different angles can map to same block)
            if (!saved.containsKey(loc)) {
                saved.put(loc, surface.getBlockData());
                surface.setType(Material.AMETHYST_BLOCK, false);
            }
        }

        log.info("[EndControl] Zone border: placed " + saved.size() + " amethyst blocks.");
    }

    /**
     * Restore all original blocks.
     * Must be called on the main server thread.
     */
    public void remove() {
        saved.forEach((loc, data) -> loc.getBlock().setBlockData(data, false));
        int count = saved.size();
        saved.clear();
        log.info("[EndControl] Zone border: restored " + count + " blocks.");
    }
}
