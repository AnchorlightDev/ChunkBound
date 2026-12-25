package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.loot.LootTable;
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
 * <p>The obvious placement is {@code getHighestBlockAt(x, z) + 1}, and on a superflat world that is
 * always correct. On generated terrain it lands the crate in the sea, in the canopy of a tree, or
 * on a one-block spire - often enough to be the thing players notice.
 *
 * <p>So placement goes through {@code Terrain}, which resolves the column ignoring leaves,
 * rejects liquid and unstable footing, and samples uniformly by area so drops do not cluster near
 * the hub. If nothing standable can be found the drop is <em>skipped</em> rather than forced: a
 * crate at the bottom of the ocean is worse than no crate.
 *
 * <p>Note which blocks are tracked and which are not. The marker (a glowstone block under the
 * chest, switched by the {@code marker_beam} setting) is tracked, so it is removed when the event
 * ends - it is scenery this event imposed. The chest is deliberately <em>not</em>
 * tracked: someone may be two hundred blocks away and walking toward it, and a crate that
 * evaporates on a timer is worse than a looted chest left standing.
 */
public final class SupplyDropEvent extends WorldEvent {

    /** Set when a purchase asked for a drop, so the broadcast can name the buyer. */
    private String buyer;

    public SupplyDropEvent(ChunkBoundPlugin plugin) {
        super(plugin, "supply_drop");
    }

    /**
     * Drops at a specific place, for a shop purchase.
     *
     * @return true only when a crate really landed. The shop refunds the buyer on false.
     */
    public boolean dropAt(Location requested, String source) {
        this.buyer = source;
        boolean started = start(requested);
        this.buyer = null;
        // A drop with nowhere to land stops itself, and start() still returns true for that.
        return started && running();
    }

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        Location at = resolvePlacement(world, where);
        if (at == null) {
            plugin.getLogger().info("Supply drop skipped - no standable ground found. "
                    + "On a mostly-water ring this is expected.");
            stop();
            return;
        }
        LootTable loot = LootTable.fromSection(config(), "loot", plugin.getLogger());
        if (loot.isEmpty()) {
            plugin.getLogger().warning("Supply drop has an empty loot table - nothing to drop.");
            stop();
            return;
        }
        Block block = at.getWorld().getBlockAt(at.getBlockX(), at.getBlockY(), at.getBlockZ());
        // Untracked on purpose - see the class note. The crate stays.
        block.setType(Material.CHEST, false);
        if (!(block.getState() instanceof Chest chest)) {
            plugin.getLogger().warning("Supply drop could not place a chest at "
                    + Terrain.describe(at) + ".");
            stop();
            return;
        }
        List<ItemStack> items = loot.roll(Math.max(1, config().getInt("rolls", 6)));
        items.forEach(item -> chest.getInventory().addItem(item));

        // Tracked, so it goes when the event does. A chest on uneven ground is genuinely hard to
        // spot, so it gets a light under it.
        if (config().getBoolean("marker_beam", true)) {
            // Directly under the chest. One lower is beneath the ground, where nobody sees it.
            setTracked(at.getWorld().getBlockAt(at.getBlockX(), at.getBlockY() - 1, at.getBlockZ()),
                    Material.GLOWSTONE);
        }
        sound("sound", "entity.firework_rocket.launch");
        announce(buyer == null ? "event.supply_drop" : "event.supply_drop_bought",
                "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ(),
                "player", buyer == null ? "" : buyer);
        plugin.getLogger().info("Supply drop at " + Terrain.describe(at)
                + " with " + items.size() + " item stack(s).");

        track(Bukkit.getScheduler().runTaskLater(plugin, this::finish,
                Math.max(200L, config().getLong("marker_seconds", 300) * 20L)));
    }

    private Location resolvePlacement(World world, Location where) {
        if (where == null) {
            return Terrain.randomInsideBorder(world,
                    config().getDouble("min_distance_from_hub", 20.0),
                    config().getInt("placement_attempts", 40));
        }
        World target = where.getWorld() == null ? world : where.getWorld();
        return Terrain.nearestStandable(target, where.getBlockX(), where.getBlockZ(),
                config().getInt("bought_search_radius", 12));
    }

    @Override
    protected void end() {
        // The base class takes the marker away. The chest was never tracked, so it stays.
    }
}
