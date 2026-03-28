package ru.vgsurvival.events.endcontrol;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import ru.vgsurvival.util.ColorUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents the visual flag marker for the End Control zone.
 *
 * Structure (bottom to top):
 * <pre>
 *   y + 2.5  [invisible stand]  — event title line
 *   y + 2.0  [invisible stand]  — info line (timer / leader)
 *   y + 0.0  [visible stand]    — holds PURPLE_BANNER on head (the "flag")
 * </pre>
 *
 * All stands are gravity-free and invulnerable.
 * Call {@link #remove()} to clean up all entities on event end.
 */
public final class FlagHologram {

    private final Location       base;
    private final List<ArmorStand> stands = new ArrayList<>();

    private ArmorStand titleStand;
    private ArmorStand infoStand;

    public FlagHologram(Location base) {
        this.base = base.clone();
    }

    // -------------------------------------------------------------------------

    public void spawn() {
        World world = base.getWorld();
        if (world == null) return;

        // Visible flag stand — holds PURPLE_BANNER as "head" for visual effect
        ArmorStand flagStand = world.spawn(base, ArmorStand.class, as -> {
            as.setGravity(false);
            as.setInvulnerable(true);
            as.setCollidable(false);
            as.setVisible(true);
            as.setCustomNameVisible(false);
            EntityEquipment eq = as.getEquipment();
            if (eq != null) eq.setHelmet(new ItemStack(Material.PURPLE_BANNER));
        });
        stands.add(flagStand);

        // Info line — timer and leader, updated every tick
        infoStand = spawnTextStand(world, base.clone().add(0, 2.0, 0), "");

        // Title line — static event name
        titleStand = spawnTextStand(world, base.clone().add(0, 2.5, 0),
                ColorUtil.colorize("&5&l★ КОНТРОЛЬ ЭНДА ★"));
    }

    /**
     * Update the dynamic info line (timer, leader, player count in zone).
     * Safe to call every second.
     */
    public void updateInfo(String info) {
        if (infoStand != null && !infoStand.isDead()) {
            infoStand.setCustomName(ColorUtil.colorize(info));
            infoStand.setCustomNameVisible(true);
        }
    }

    public void remove() {
        stands.forEach(as -> { if (as != null && !as.isDead()) as.remove(); });
        stands.clear();
        titleStand = null;
        infoStand  = null;
    }

    public Location getBase() { return base.clone(); }

    // -------------------------------------------------------------------------

    private ArmorStand spawnTextStand(World world, Location loc, String name) {
        ArmorStand as = world.spawn(loc, ArmorStand.class, stand -> {
            stand.setVisible(false);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setCollidable(false);
            stand.setCustomNameVisible(!name.isEmpty());
            if (!name.isEmpty()) stand.setCustomName(name);
        });
        stands.add(as);
        return as;
    }
}
