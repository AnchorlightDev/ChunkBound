package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * A crate of supplies dropped somewhere inside the border.
 *
 * <p>This is one of the two events §8 flagged for normal-terrain rework, and the reason is worth
 * stating: RuinRun places its drop at {@code getHighestBlockAt(x, z) + 1} on a superflat world,
 * where the surface is a constant and that is always correct. On generated terrain the same call
 * lands the crate in the sea, in the canopy of a tree, or on a one-block spire on a cliff face -
 * often enough that it is the thing players notice about the event.
 *
 * <p>Placement now goes through StoneLib's {@code Terrain}, which resolves the column ignoring
 * leaves, rejects liquid and unstable footing, and samples uniformly by area so drops do not
 * cluster near the hub. If nothing standable can be found the drop is <em>skipped</em> rather than
 * forced: a crate at the bottom of the ocean is worse than no crate.
 */
public final class SupplyDropEvent {

    private final ChunkBoundPlugin plugin;

    public SupplyDropEvent(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private org.bukkit.configuration.ConfigurationSection config() {
        var section = plugin.configs().events().getConfigurationSection("supply_drop");
        return section == null
                ? plugin.configs().events().createSection("supply_drop") : section;
    }

    /** Drops somewhere random inside the border. */
    public boolean dropSomewhere() {
        World world = plugin.overworld();
        if (world == null) {
            return false;
        }
        double minDistance = config().getDouble("min_distance_from_hub", 20.0);
        Location where = Terrain.randomInsideBorder(world, minDistance,
                config().getInt("placement_attempts", 40));
        if (where == null) {
            plugin.getLogger().info("Supply drop skipped - no standable ground found inside the"
                    + " border after " + config().getInt("placement_attempts", 40)
                    + " attempts. On a mostly-water ring this is expected.");
            return false;
        }
        return place(where, null);
    }

    /** Drops at a specific place, for a shop purchase. */
    public boolean dropAt(Location requested, String source) {
        if (requested == null || requested.getWorld() == null) {
            return false;
        }
        Location where = Terrain.nearestStandable(requested.getWorld(),
                requested.getBlockX(), requested.getBlockZ(),
                config().getInt("bought_search_radius", 12));
        if (where == null) {
            plugin.getLogger().warning("Bought supply drop found no standable ground near "
                    + Terrain.describe(requested) + ".");
            return false;
        }
        return place(where, source);
    }

    private boolean place(Location where, String source) {
        World world = where.getWorld();
        if (world == null) {
            return false;
        }
        LootTable loot = LootTable.fromSection(config(), "loot", plugin.getLogger());
        if (loot.isEmpty()) {
            plugin.getLogger().warning("Supply drop has an empty loot table - nothing to drop.");
            return false;
        }
        Block block = world.getBlockAt(where.getBlockX(), where.getBlockY(), where.getBlockZ());
        block.setType(Material.CHEST, false);
        if (!(block.getState() instanceof Chest chest)) {
            plugin.getLogger().warning("Supply drop could not place a chest at "
                    + Terrain.describe(where) + ".");
            return false;
        }
        List<ItemStack> items = loot.roll(Math.max(1, config().getInt("rolls", 6)));
        items.forEach(item -> chest.getInventory().addItem(item));

        // A beacon beam so it can be found. On generated terrain a chest on the ground is
        // genuinely hard to spot, which a flat map never has to solve for.
        if (config().getBoolean("marker_beam", true)) {
            markBeam(world, where);
        }
        Sounds.toAll(config().getString("sound", "entity.firework_rocket.launch"), 1.0f, 1.0f);
        plugin.messages().sendNamed(Bukkit.getServer(),
                source == null ? "event.supply_drop" : "event.supply_drop_bought",
                "x", where.getBlockX(), "y", where.getBlockY(), "z", where.getBlockZ(),
                "player", source == null ? "" : source);
        plugin.getLogger().info("Supply drop at " + Terrain.describe(where)
                + " with " + items.size() + " item stack(s).");
        return true;
    }

    /**
     * A short-lived beacon beam under the drop.
     *
     * <p>Removed on a timer so the map is not gradually littered with iron blocks - the crate is
     * meant to be a moment, not a landmark.
     */
    private void markBeam(World world, Location where) {
        Block base = world.getBlockAt(where.getBlockX(), where.getBlockY() - 2, where.getBlockZ());
        Material previous = base.getType();
        base.setType(Material.GLOWSTONE, false);
        long ticks = Math.max(200L, config().getLong("marker_seconds", 300) * 20L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (base.getType() == Material.GLOWSTONE) {
                base.setType(previous, false);
            }
        }, ticks);
    }
}
