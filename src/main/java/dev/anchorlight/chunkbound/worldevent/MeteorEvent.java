package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * A meteor: a telegraphed strike that leaves a small crater with ore in it.
 *
 * <p>The other event §8 flagged for normal-terrain rework. Two problems had to be solved that a
 * superflat map does not have.
 *
 * <p><strong>Where it lands.</strong> Same as the supply drop - the impact point is resolved
 * through {@code Terrain} so it does not land in the sea or in a treetop.
 *
 * <p><strong>How much it destroys.</strong> On a disposable flat map a crater costs nothing. Here
 * the terrain inside the ring is the resource supply for the next tier and quite possibly somebody
 * has built on it, so the crater is small, shallow, and refuses to break anything it should not -
 * it carves through stone and dirt and stops at bedrock, water and player-placed blocks it cannot
 * distinguish from terrain. The reward is the ore seam it exposes, not the hole.
 */
public final class MeteorEvent {

    /** Blocks the crater will never remove, whatever the radius. */
    private static boolean protectedBlock(Material material) {
        return switch (material) {
            case BEDROCK, END_PORTAL, END_PORTAL_FRAME, OBSIDIAN, CRYING_OBSIDIAN,
                 REINFORCED_DEEPSLATE, CHEST, TRAPPED_CHEST, BARREL, SHULKER_BOX,
                 ENDER_CHEST, SPAWNER, BEACON, WATER, LAVA -> true;
            default -> false;
        };
    }

    private final ChunkBoundPlugin plugin;

    public MeteorEvent(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private org.bukkit.configuration.ConfigurationSection config() {
        var section = plugin.configs().events().getConfigurationSection("meteor");
        return section == null ? plugin.configs().events().createSection("meteor") : section;
    }

    /** Picks a point inside the border, warns, then strikes. */
    public boolean strikeSomewhere() {
        World world = plugin.overworld();
        if (world == null) {
            return false;
        }
        Location target = Terrain.randomInsideBorder(world,
                config().getDouble("min_distance_from_hub", 32.0),
                config().getInt("placement_attempts", 40));
        if (target == null) {
            plugin.getLogger().info("Meteor skipped - no standable impact point inside the border.");
            return false;
        }
        int warningSeconds = Math.max(3, config().getInt("warning_seconds", 10));
        plugin.messages().sendNamed(Bukkit.getServer(), "event.meteor_incoming",
                "x", target.getBlockX(), "z", target.getBlockZ(), "seconds", warningSeconds);
        Sounds.toAll(config().getString("warning_sound", "entity.wither.spawn"), 0.8f, 0.5f);

        // Telegraphed, so anyone standing there can move. An unavoidable strike on a world people
        // have built in is a grief with extra steps.
        for (int i = 0; i < warningSeconds; i++) {
            long delay = i * 20L;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World w = target.getWorld();
                if (w != null) {
                    w.spawnParticle(Particle.FLAME, target.clone().add(0, 1, 0),
                            40, 1.5, 0.5, 1.5, 0.01);
                }
            }, delay);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> impact(target),
                warningSeconds * 20L);
        return true;
    }

    private void impact(Location target) {
        World world = target.getWorld();
        if (world == null) {
            return;
        }
        int radius = Math.max(1, config().getInt("crater_radius", 3));
        int depth = Math.max(1, config().getInt("crater_depth", 2));

        world.spawnParticle(Particle.EXPLOSION_EMITTER, target, 3, 1.0, 0.5, 1.0, 0.0);
        Sounds.atLocation(config().getString("impact_sound", "entity.generic.explode"),
                target, 1.6f, 0.6f);

        int removed = 0;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                for (int y = -depth; y <= 1; y++) {
                    if (x * x + y * y + z * z > radius * radius) {
                        continue;
                    }
                    Block block = world.getBlockAt(target.getBlockX() + x,
                            target.getBlockY() + y, target.getBlockZ() + z);
                    if (block.getType().isAir() || protectedBlock(block.getType())) {
                        continue;
                    }
                    block.setType(Material.AIR, false);
                    removed++;
                }
            }
        }
        // The payload: the reason anyone walks to the crater.
        LootTable loot = LootTable.fromSection(config(), "loot", plugin.getLogger());
        List<ItemStack> items = loot.isEmpty() ? List.of()
                : loot.roll(Math.max(1, config().getInt("rolls", 4)));
        items.forEach(item -> world.dropItemNaturally(target.clone().add(0, 1, 0), item));

        Material core = Material.matchMaterial(config().getString("core_material", "MAGMA_BLOCK"));
        if (core != null) {
            world.getBlockAt(target.getBlockX(), target.getBlockY() - depth,
                    target.getBlockZ()).setType(core, false);
        }
        // Anyone still standing in it takes a hit, scaled by distance.
        double damage = config().getDouble("damage", 6.0);
        double damageRadius = radius + 2.0;
        for (Player player : world.getPlayers()) {
            double distance = player.getLocation().distance(target);
            if (distance <= damageRadius) {
                player.damage(damage * Math.max(0.0, 1.0 - distance / damageRadius));
            }
        }
        plugin.messages().sendNamed(Bukkit.getServer(), "event.meteor_impact",
                "x", target.getBlockX(), "z", target.getBlockZ());
        plugin.getLogger().info("Meteor impact at " + Terrain.describe(target)
                + ": " + removed + " blocks removed, " + items.size() + " stack(s) dropped.");
    }
}
