package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.world.Ground;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A meteor: a telegraphed strike that leaves a scorched crater with ore in it.
 *
 * <p>The other event reworked for normal terrain. Three problems had to be solved that a superflat
 * map does not have.
 *
 * <p><strong>Where it lands.</strong> Resolved through {@code Terrain}, plus a check of this
 * event's own. {@code Terrain.standable} asks whether a <em>player</em> could stand somewhere, and
 * a frozen lake passes that test perfectly well - ice is solid. It is not a place to put a crater:
 * the impact carves out the ice sheet, hits protected water underneath and stops, and what is left
 * is a square hole in a lake with one magma block at the bottom. So the impact point additionally
 * needs real ground under it, deep enough to hold the crater.
 *
 * <p><strong>How much it destroys.</strong> Here the terrain inside the ring is the resource supply
 * for the next tier and quite possibly somebody has built on it, so the crater stays modest and
 * refuses to break anything it should not. The reward is the ore it drops, not the hole.
 *
 * <p><strong>Whether it reads as a meteor.</strong> A bowl scooped out of the ground is a hole -
 * players called the first version a pit, and they were right. What makes a crater legible is
 * everything around the hole: something visibly falling, a raised rim of thrown-up material, a
 * scorched floor rather than clean dirt, fire still burning in it, and debris scattered past the
 * lip. The hole is the least of it.
 *
 * <p>The crater is <em>not</em> tracked for restoration: it is meant to be a permanent mark, and a
 * meteor scar that healed itself five minutes later would be a strange thing to look at.
 */
public final class MeteorEvent extends WorldEvent {

    private static final Random RANDOM = new Random();

    public MeteorEvent(ChunkBoundPlugin plugin) {
        super(plugin, "meteor");
    }

    /** Blocks the crater will never remove, whatever the radius. */
    private static boolean protectedBlock(Material material) {
        return switch (material) {
            case BEDROCK, END_PORTAL, END_PORTAL_FRAME, OBSIDIAN, CRYING_OBSIDIAN,
                 REINFORCED_DEEPSLATE, CHEST, TRAPPED_CHEST, BARREL, SHULKER_BOX,
                 ENDER_CHEST, SPAWNER, BEACON, WATER, LAVA -> true;
            default -> false;
        };
    }

    /**
     * Ground that will hold a crater: not a liquid, and not a thin lid over one.
     *
     * <p>Ice is the case that actually bit. It is solid, so it is standable, so a snowy map hands
     * back frozen lakes as perfectly good impact points - and the crater then consists entirely of
     * removed ice, because the water beneath it is protected. Shared with the hub siting, which
     * failed the same way over an ocean - see {@link Ground}.
     */
    private boolean solidEnough(Location candidate, int depth) {
        // One deeper than the crater, so the floor it leaves behind is ground too rather than the
        // lid of whatever is below.
        return Ground.solidBelow(candidate, depth + 1);
    }

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        int depth = Math.max(1, config().getInt("crater_depth", 3));
        double minFromHub = config().getDouble("min_distance_from_hub", 32.0);
        // Reach, not radius: the ejecta throws debris two and a half times the crater radius, and
        // that is what would land on the hub.
        double footprint = Math.max(1, config().getInt("crater_radius", 5)) * 2.5;
        if (where == null && !borderHasRoomFor(minFromHub, footprint)) {
            declineForSpace(minFromHub, footprint);
            return;
        }
        Location target = where != null ? nudgeOffThinGround(where, depth)
                : Terrain.randomInsideBorder(world,
                        config().getDouble("min_distance_from_hub", 32.0),
                        config().getInt("placement_attempts", 40),
                        candidate -> solidEnough(candidate, depth));
        if (target == null) {
            plugin.getLogger().info("Meteor skipped - no impact point inside the border with"
                    + " ground deep enough to hold a crater.");
            stop();
            return;
        }
        int warningSeconds = Math.max(3, config().getInt("warning_seconds", 10));
        announce("event.meteor_incoming",
                "x", target.getBlockX(), "z", target.getBlockZ(), "seconds", warningSeconds);
        sound("warning_sound", "entity.wither.spawn");

        // Telegraphed, so anyone standing there can move. An unavoidable strike on a world people
        // have built in is a grief with extra steps.
        for (int i = 0; i < warningSeconds; i++) {
            track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World w = target.getWorld();
                if (w != null) {
                    w.spawnParticle(Particle.FLAME, target.clone().add(0, 1, 0),
                            40, 1.5, 0.5, 1.5, 0.01);
                }
            }, i * 20L));
        }
        scheduleDescent(target, warningSeconds);
        track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            impact(target);
            finish();
        }, warningSeconds * 20L));
    }

    /**
     * Steps a staff-chosen impact point off ice or water onto real ground nearby.
     *
     * <p>{@code /chunkbound event meteor} fires at whoever ran it, and somebody standing on a
     * frozen lake to watch would otherwise get the pit-in-the-ice result. Their intent was "put it
     * near me", so this keeps that and only moves it as far as it has to.
     */
    private Location nudgeOffThinGround(Location where, int depth) {
        if (solidEnough(where, depth)) {
            return where;
        }
        World world = where.getWorld();
        if (world == null) {
            return where;
        }
        for (int radius = 2; radius <= 16; radius += 2) {
            for (int attempt = 0; attempt < 12; attempt++) {
                double angle = RANDOM.nextDouble() * Math.PI * 2;
                Location candidate = Terrain.surface(world,
                        (int) Math.round(where.getX() + Math.cos(angle) * radius),
                        (int) Math.round(where.getZ() + Math.sin(angle) * radius));
                if (candidate != null && solidEnough(candidate, depth)) {
                    plugin.getLogger().info("Meteor impact point moved " + radius
                            + " blocks - the requested one was over ice or water.");
                    return candidate;
                }
            }
        }
        plugin.getLogger().warning("Meteor: nothing but ice or water within 16 blocks of the"
                + " requested impact point. Firing there anyway; the crater will be shallow.");
        return where;
    }

    /**
     * The visible fall.
     *
     * <p>Without this the whole event is a patch of flame particles on the ground and then, with no
     * warning that reads as connected to it, a hole. A streak coming down out of the sky is what
     * tells a player at distance what just happened and where.
     */
    private void scheduleDescent(Location target, int warningSeconds) {
        int seconds = Math.clamp(config().getInt("descent_seconds", 3), 1, warningSeconds);
        double height = Math.max(8.0, config().getDouble("descent_height", 90.0));
        long totalTicks = seconds * 20L;
        long startAfter = (warningSeconds - seconds) * 20L;

        for (long tick = 0; tick < totalTicks; tick++) {
            double progress = (double) tick / totalTicks;
            // Squared, so it accelerates into the ground rather than drifting down at a constant
            // rate like a lift.
            double y = height * (1.0 - progress * progress);
            track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
                World world = target.getWorld();
                if (world == null) {
                    return;
                }
                Location at = target.clone().add(0, y, 0);
                world.spawnParticle(Particle.FLAME, at, 25, 0.6, 0.6, 0.6, 0.02);
                world.spawnParticle(Particle.LARGE_SMOKE, at, 15, 0.8, 0.8, 0.8, 0.01);
                world.spawnParticle(Particle.LAVA, at, 4, 0.4, 0.4, 0.4, 0.0);
            }, startAfter + tick));
        }
    }

    @Override
    protected void end() {
        // The crater stays on purpose - see the class note.
        keepBlocks();
    }

    // ------------------------------------------------------------------ impact

    private void impact(Location target) {
        World world = target.getWorld();
        if (world == null) {
            return;
        }
        int radius = Math.max(1, config().getInt("crater_radius", 5));
        int depth = Math.max(1, config().getInt("crater_depth", 3));
        List<Weighted> scorch = scorchMaterials();

        world.spawnParticle(Particle.EXPLOSION_EMITTER, target, 5, 1.5, 0.5, 1.5, 0.0);
        world.spawnParticle(Particle.LARGE_SMOKE, target, 120, radius, 2.0, radius, 0.06);
        Sounds.atLocation(config().getString("impact_sound", "entity.generic.explode"),
                target, 1.6f, 0.6f);

        int removed = carveBowl(world, target, radius, depth, scorch);
        raiseRim(world, target, radius, scorch);
        placeCore(world, target, depth);
        lightFires(world, target, radius);
        scatterEjecta(world, target, radius, scorch);

        LootTable loot = LootTable.fromSection(config(), "loot", plugin.getLogger());
        List<ItemStack> items = loot.isEmpty() ? List.of()
                : loot.roll(Math.max(1, config().getInt("rolls", 4)));
        items.forEach(item -> world.dropItemNaturally(target.clone().add(0, 1, 0), item));

        double damage = config().getDouble("damage", 6.0);
        double damageRadius = radius + 2.0;
        for (Player player : world.getPlayers()) {
            double distance = player.getLocation().distance(target);
            if (distance <= damageRadius) {
                player.damage(damage * Math.max(0.0, 1.0 - distance / damageRadius));
            }
        }
        announce("event.meteor_impact", "x", target.getBlockX(), "z", target.getBlockZ());
        plugin.getLogger().info("Meteor impact at " + Terrain.describe(target)
                + ": " + removed + " blocks removed, " + items.size() + " stack(s) dropped.");
    }

    /**
     * The hole itself: a round bowl, deepest at the centre and feathering out to nothing.
     *
     * <p>The old version tested {@code x*x + y*y + z*z <= r*r}, which is a sphere clipped by the
     * ground - at a radius of 3 that is a straight-sided pit two blocks deep, and it reads as an
     * abandoned dig. Depth falling off with the square of the distance gives a dish, which is the
     * shape an impact actually leaves.
     *
     * @return how many blocks were removed
     */
    private int carveBowl(World world, Location target, int radius, int depth,
                          List<Weighted> scorch) {
        int removed = 0;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                double distance = Math.sqrt(x * x + z * z);
                if (distance > radius) {
                    continue;
                }
                double falloff = 1.0 - (distance / radius) * (distance / radius);
                int columnDepth = (int) Math.round(depth * falloff);
                if (columnDepth <= 0) {
                    continue;
                }
                int blockX = target.getBlockX() + x;
                int blockZ = target.getBlockZ() + z;
                // Terrain.surface returns the block ABOVE the ground, so the surface block is
                // at targetY - 1 and removing columnDepth of actual ground means going down to
                // targetY - columnDepth. The two above it clear grass, snow layers and the like.
                for (int y = target.getBlockY() + 1; y >= target.getBlockY() - columnDepth; y--) {
                    Block block = world.getBlockAt(blockX, y, blockZ);
                    if (block.getType().isAir() || protectedBlock(block.getType())) {
                        continue;
                    }
                    block.setType(Material.AIR, false);
                    removed++;
                }
                // Scorch the floor of the bowl. Clean dirt at the bottom of a crater is what made
                // the first version look dug rather than struck.
                Block floor = world.getBlockAt(blockX, target.getBlockY() - columnDepth - 1, blockZ);
                if (!protectedBlock(floor.getType()) && !floor.getType().isAir()) {
                    floor.setType(pick(scorch), false);
                }
            }
        }
        return removed;
    }

    /**
     * The lip of thrown-up material around the hole.
     *
     * <p>This is the single thing that does most of the work. A bare hole is ambiguous; a hole with
     * a raised, blackened rim around it can only be an impact.
     */
    private void raiseRim(World world, Location target, int radius, List<Weighted> scorch) {
        int height = Math.max(0, config().getInt("rim_height", 2));
        if (height == 0) {
            return;
        }
        for (int x = -radius - 1; x <= radius + 1; x++) {
            for (int z = -radius - 1; z <= radius + 1; z++) {
                double distance = Math.sqrt(x * x + z * z);
                if (distance < radius * 0.8 || distance > radius + 1) {
                    continue;
                }
                // Ragged on purpose - an even ring of blocks looks built, not thrown.
                int stack = RANDOM.nextInt(height + 1);
                if (stack == 0) {
                    continue;
                }
                Location column = Terrain.surface(world,
                        target.getBlockX() + x, target.getBlockZ() + z);
                if (column == null) {
                    continue;
                }
                for (int y = 0; y < stack; y++) {
                    Block block = world.getBlockAt(column.getBlockX(),
                            column.getBlockY() + y, column.getBlockZ());
                    if (block.getType().isAir()) {
                        block.setType(pick(scorch), false);
                    }
                }
            }
        }
    }

    /** The impactor: a lump of it, still sitting in the bottom of the hole. */
    private void placeCore(World world, Location target, int depth) {
        Material core = Material.matchMaterial(config().getString("core_material", "MAGMA_BLOCK"));
        if (core == null) {
            return;
        }
        int size = Math.max(0, config().getInt("core_radius", 1));
        for (int x = -size; x <= size; x++) {
            for (int z = -size; z <= size; z++) {
                for (int y = 0; y <= size; y++) {
                    if (x * x + y * y + z * z > size * size + 1) {
                        continue;
                    }
                    // Sitting on the floor of the bowl, which carveBowl left at
                    // targetY - depth - 1, so the lump starts one above that.
                    Block block = world.getBlockAt(target.getBlockX() + x,
                            target.getBlockY() - depth + y, target.getBlockZ() + z);
                    if (!protectedBlock(block.getType())) {
                        block.setType(core, false);
                    }
                }
            }
        }
    }

    /** A few fires still burning in the bowl. They go out on their own; that is fine. */
    private void lightFires(World world, Location target, int radius) {
        int fires = Math.max(0, config().getInt("fires", 5));
        for (int i = 0; i < fires; i++) {
            double angle = RANDOM.nextDouble() * Math.PI * 2;
            double distance = RANDOM.nextDouble() * radius;
            Location spot = Terrain.surface(world,
                    (int) Math.round(target.getX() + Math.cos(angle) * distance),
                    (int) Math.round(target.getZ() + Math.sin(angle) * distance));
            if (spot == null) {
                continue;
            }
            Block block = world.getBlockAt(spot);
            Block below = block.getRelative(0, -1, 0);
            // Never over water, never on something that would carry the fire, and never next to
            // anything that would. A crater is a set piece; a forest fire in a sixteen-block
            // border is the event burning down the only trees the server has.
            if (block.getType().isAir() && below.getType().isSolid() && !below.isLiquid()
                    && !below.getType().isBurnable() && nothingBurnableAround(block)) {
                block.setType(Material.FIRE, false);
            }
        }
    }

    /** Whether a fire here would have nothing to spread into. */
    private static boolean nothingBurnableAround(Block block) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (block.getRelative(dx, dy, dz).getType().isBurnable()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** Debris thrown clear of the rim, so the mark is wider than the hole. */
    private void scatterEjecta(World world, Location target, int radius, List<Weighted> scorch) {
        int count = Math.max(0, config().getInt("ejecta_count", 14));
        double reach = radius * 2.5;
        for (int i = 0; i < count; i++) {
            double angle = RANDOM.nextDouble() * Math.PI * 2;
            double distance = radius + RANDOM.nextDouble() * (reach - radius);
            Location spot = Terrain.surface(world,
                    (int) Math.round(target.getX() + Math.cos(angle) * distance),
                    (int) Math.round(target.getZ() + Math.sin(angle) * distance));
            if (spot == null) {
                continue;
            }
            Block block = world.getBlockAt(spot);
            if (block.getType().isAir() && block.getRelative(0, -1, 0).getType().isSolid()) {
                block.setType(pick(scorch), false);
            }
        }
    }

    // ------------------------------------------------------------- materials

    /** One entry of the scorch mix. */
    private record Weighted(Material material, double weight) {
    }

    /**
     * The mix the crater is built from. A single material for the whole scar looks like a texture
     * swap; a weighted mix looks like the ground got cooked.
     */
    private List<Weighted> scorchMaterials() {
        List<Weighted> out = new ArrayList<>();
        ConfigurationSection section = config().getConfigurationSection("scorch");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                Material material = Material.matchMaterial(key);
                if (material == null) {
                    plugin.getLogger().warning("Meteor: scorch material '" + key
                            + "' is not a material - ignored.");
                    continue;
                }
                out.add(new Weighted(material, Math.max(0.0, section.getDouble(key))));
            }
        }
        out.removeIf(entry -> entry.weight() <= 0);
        if (out.isEmpty()) {
            out.add(new Weighted(Material.BLACKSTONE, 1.0));
        }
        return out;
    }

    private Material pick(List<Weighted> weighted) {
        double total = weighted.stream().mapToDouble(Weighted::weight).sum();
        double roll = RANDOM.nextDouble() * total;
        for (Weighted entry : weighted) {
            roll -= entry.weight();
            if (roll <= 0) {
                return entry.material();
            }
        }
        return weighted.get(weighted.size() - 1).material();
    }
}
