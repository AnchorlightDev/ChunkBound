package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.world.Ground;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.TileState;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Random;

/**
 * A meteor: a telegraphed strike that leaves a scorched crater with ore in it.
 *
 * <p>Dropping one on generated terrain, in a world people have built in, raises three problems.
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
 * refuses to break anything it should not. The reward is what it brought down, not the hole -
 * and that arrives in a container rather than loose on the ground, for the reason set out on
 * {@link #placePayload}.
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

    /** How far debris is thrown, as a multiple of the crater radius. */
    private static final double EJECTA_REACH = 2.5;

    public MeteorEvent(ChunkBoundPlugin plugin) {
        super(plugin, "meteor");
    }

    /**
     * Blocks the crater will never remove, whatever the radius.
     *
     * <p>Anything with a tile state counts: that covers every container there is, including dyed
     * shulker boxes and copper chests, and the crater deletes blocks without dropping what they
     * hold.
     */
    static boolean protectedBlock(Block block) {
        return switch (block.getType()) {
            case BEDROCK, END_PORTAL, END_PORTAL_FRAME, OBSIDIAN, CRYING_OBSIDIAN,
                 REINFORCED_DEEPSLATE, CHEST, TRAPPED_CHEST, BARREL, SHULKER_BOX,
                 ENDER_CHEST, SPAWNER, BEACON, WATER, LAVA -> true;
            default -> block.getState() instanceof TileState;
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
        // Reach, not radius: the debris goes well past the crater, and that is what would land on
        // the hub.
        double footprint = Math.max(1, config().getInt("crater_radius", 5)) * EJECTA_REACH;
        if (where == null && !borderHasRoomFor(minFromHub, footprint)) {
            declineForSpace(minFromHub, footprint);
            return;
        }
        Location target = where != null ? nudgeOffThinGround(where, depth)
                : Terrain.randomInsideBorder(world,
                        minFromHub,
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
                World targetWorld = target.getWorld();
                if (targetWorld != null) {
                    targetWorld.spawnParticle(Particle.FLAME, target.clone().add(0, 1, 0),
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
     * Steps a requested impact point off ice or water onto real ground nearby.
     *
     * <p>Only used when the caller passed a location. A point on a frozen lake would otherwise get
     * the pit-in-the-ice result. The caller's intent was "put it near here", so this keeps that and
     * only moves it as far as it has to.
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
        LootTable scorch = scorchMaterials();

        world.spawnParticle(Particle.EXPLOSION_EMITTER, target, 5, 1.5, 0.5, 1.5, 0.0);
        world.spawnParticle(Particle.LARGE_SMOKE, target, 120, radius, 2.0, radius, 0.06);
        Sounds.atLocation(config().getString("impact_sound", "entity.generic.explode"),
                target, 1.6f, 0.6f);

        int removed = carveBowl(world, target, radius, depth, scorch);
        raiseRim(world, target, radius, scorch);
        placeCore(world, target, depth);
        // Before the fires, not after - see placePayload.
        int delivered = placePayload(world, target, depth);
        lightFires(world, target, radius);
        scatterEjecta(world, target, radius, scorch);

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
                + ": " + removed + " blocks removed, " + delivered + " stack(s) in the payload.");
    }

    /**
     * The hole itself: a round bowl, deepest at the centre and feathering out to nothing.
     *
     * <p>The simpler test, {@code x*x + y*y + z*z <= r*r}, gives a sphere clipped by the ground - at
     * a radius of 3 that is a straight-sided pit two blocks deep, and it reads as an abandoned dig.
     * Depth falling off with the square of the distance gives a dish, which is the
     * shape an impact actually leaves.
     *
     * @return how many blocks were removed
     */
    private int carveBowl(World world, Location target, int radius, int depth,
                          LootTable scorch) {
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
                    if (block.getType().isAir() || protectedBlock(block)) {
                        continue;
                    }
                    block.setType(Material.AIR, false);
                    removed++;
                }
                // Scorch the floor of the bowl. Clean dirt at the bottom of a crater is what made
                // the first version look dug rather than struck.
                Block floor = world.getBlockAt(blockX, target.getBlockY() - columnDepth - 1, blockZ);
                if (!protectedBlock(floor) && !floor.getType().isAir()) {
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
    private void raiseRim(World world, Location target, int radius, LootTable scorch) {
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
                    if (!protectedBlock(block)) {
                        block.setType(core, false);
                    }
                }
            }
        }
    }

    /**
     * The payload: a container in the bottom of the crater holding what came down with the meteor.
     *
     * <p>This used to be loose item drops, and for an entire event nobody got a single one -
     * players reported meteors as giving nothing but the blackstone and magma the crater is built
     * from, which is an exact description of what was left. The event lights fires in its own bowl,
     * because fire still burning in it is part of what makes the scar read as an impact rather than
     * a dig, and then dropped the loot into that same bowl. Item entities burn. The loot table was
     * fine; it was being destroyed a second after it existed.
     *
     * <p>A container fixes that outright rather than by degree. Nothing in one can burn, nothing
     * can be washed or knocked into a hole, and nothing runs out on the five-minute item timer
     * while the crater is still a long walk away on the far side of the ring. It is also a shape
     * players already know from the supply drop, which is worth more than novelty here.
     *
     * <p><strong>Placed before the fires are lit, not after.</strong> {@code lightFires} refuses to
     * put fire next to anything burnable, and a barrel is wood - but that check can only see blocks
     * that exist when it runs. A payload placed afterwards would have fires burning against it.
     *
     * <p>Untracked, like the crater and for the same reason as the supply drop's chest: someone may
     * be two hundred blocks away and walking toward it, and a container that evaporates on a timer
     * is worse than one that has been emptied.
     *
     * @return how many stacks it holds, or 0 if there was nothing to deliver
     */
    private int placePayload(World world, Location target, int depth) {
        LootTable loot = LootTable.fromSection(config(), "loot", plugin.getLogger());
        if (loot.isEmpty()) {
            plugin.getLogger().warning("Meteor has an empty loot table - the crater will be bare.");
            return 0;
        }
        List<ItemStack> items = loot.roll(Math.max(1, config().getInt("rolls", 4)));
        Material material = Material.matchMaterial(
                config().getString("payload_material", "BARREL"));
        Block block = payloadBlock(world, target, depth);
        if (material == null || block == null) {
            // Better a pile that might burn than a crater with nothing in it at all. Loud, because
            // a mistyped payload_material would otherwise reproduce the exact bug this replaced.
            plugin.getLogger().warning("Meteor could not place a payload container at "
                    + Terrain.describe(target) + " - falling back to loose drops, which the"
                    + " crater's fires may destroy.");
            items.forEach(item -> world.dropItemNaturally(target.clone().add(0, 1, 0), item));
            return items.size();
        }
        block.setType(material, false);
        if (!(block.getState() instanceof Container named)) {
            plugin.getLogger().warning("Meteor payload_material '" + material
                    + "' is not a container - falling back to loose drops.");
            items.forEach(item -> world.dropItemNaturally(target.clone().add(0, 1, 0), item));
            return items.size();
        }
        // NAME FIRST, THEN FILL, AND DO NOT SWAP THESE.
        //
        // A BlockState is a snapshot taken when getState() was called, but getInventory() on a
        // PLACED one reaches through to the real block. update() then writes the snapshot back -
        // including the inventory it captured, which was empty. Filling before naming therefore
        // loses the entire payload, silently, with every log line still reading as a success.
        // That is the same shape of failure this method was written to end, so it is worth the
        // second getState() to stay out of it.
        named.customName(MiniMessages.parse(plugin.messages().raw("event.meteor_payload")));
        named.update();

        if (!(block.getState() instanceof Container container)) {
            plugin.getLogger().warning("Meteor payload container vanished at "
                    + Terrain.describe(target) + " - falling back to loose drops.");
            items.forEach(item -> world.dropItemNaturally(target.clone().add(0, 1, 0), item));
            return items.size();
        }
        items.forEach(item -> container.getInventory().addItem(item));
        return items.size();
    }

    /**
     * Where the payload sits: the first clear block above the impactor lump, at the centre.
     *
     * <p>Scanned rather than computed from {@code crater_depth} and {@code core_radius}. Those are
     * both config, and an offset derived from them by hand is a sum that goes wrong silently the
     * first time either is retuned - the symptom being a barrel buried inside the core.
     */
    private Block payloadBlock(World world, Location target, int depth) {
        for (int y = target.getBlockY() - depth; y <= target.getBlockY() + 1; y++) {
            Block block = world.getBlockAt(target.getBlockX(), y, target.getBlockZ());
            if (block.getType().isAir() && block.getRelative(0, -1, 0).getType().isSolid()) {
                return block;
            }
        }
        return null;
    }

    /**
     * A few fires still burning in the bowl. Most go out on their own and that is fine; one that
     * lands on a magma block keeps burning, as magma does in vanilla.
     */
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
    private void scatterEjecta(World world, Location target, int radius, LootTable scorch) {
        int count = Math.max(0, config().getInt("ejecta_count", 14));
        double reach = radius * EJECTA_REACH;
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

    /**
     * The mix the crater is built from. A single material for the whole scar looks like a texture
     * swap; a weighted mix looks like the ground got cooked.
     *
     * <p>StoneLib's {@link LootTable} is already a weighted table over materials, and the payload's
     * loot uses it too. A second weighted picker here would have meant two different config shapes
     * for the same idea inside one event block.
     *
     * @return the mix, or null when none of the configured materials are usable
     */
    private LootTable scorchMaterials() {
        LootTable table = LootTable.fromSection(config(), "scorch", plugin.getLogger());
        if (!table.isEmpty()) {
            return table;
        }
        plugin.getLogger().warning("Meteor: no usable scorch materials - the crater will be"
                + " blackstone only.");
        return null;
    }

    /** One weighted material from the mix, or blackstone when the table is unusable. */
    private Material pick(LootTable scorch) {
        return scorch == null ? Material.BLACKSTONE : scorch.pick().material();
    }
}
