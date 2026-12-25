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
import org.bukkit.block.BlockFace;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Random;

/**
 * A tower rises, visible from a long way off, and the fight is a climb against the flow of mobs
 * pouring out of the base. A spawner at the top is the objective; breaking it ends the event and
 * collapses the tower.
 *
 * <p>The defences are all vanilla. Enchanted bows do the work for free: each skeleton carries
 * either Flame, to pressure the climb, or Punch, because being punted off a climb turns every hit
 * into a fall - that is the mechanic the whole tower is built around.
 *
 * <h2>Taking it down again</h2>
 *
 * <p>The simple demolition is to clear the box the tower stands in. On generated terrain that also
 * takes the hillside the tower was built into, any trees around it, and anything a player had
 * built nearby - and it does so at the most celebratory moment of the event.
 *
 * <p>So every block is placed through {@code setTracked}, and the collapse restores precisely
 * those and nothing else. That is also why the tower is built in code rather than pasted from a
 * structure file: a paste does not go through {@code setTracked}, so it could not be undone.
 */
public final class SpawnerTowerEvent extends WorldEvent {

    private final Random random = new Random();

    private Location base;
    private Location spawnerLocation;
    private int height;
    /** Half the tower's width: blocks from the centre column out to each wall. */
    private int half;
    private boolean collapsing;

    public SpawnerTowerEvent(ChunkBoundPlugin plugin) {
        super(plugin, "spawner_tower");
    }

    public Location spawnerLocation() {
        return spawnerLocation;
    }

    /** Whether a broken block is this event's spawner. */
    public boolean isSpawner(Location location) {
        return spawnerLocation != null && location != null
                && spawnerLocation.getWorld() != null
                && spawnerLocation.getWorld().equals(location.getWorld())
                && spawnerLocation.getBlockX() == location.getBlockX()
                && spawnerLocation.getBlockY() == location.getBlockY()
                && spawnerLocation.getBlockZ() == location.getBlockZ();
    }

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        double minFromHub = config().getDouble("min_distance_from_hub", 50.0);
        // A tower pouring hostiles out on top of the hub is the worst version of this event.
        double footprint = config().getDouble("radius", 8.0);
        if (where == null && !borderHasRoomFor(minFromHub, footprint)) {
            declineForSpace(minFromHub, footprint);
            return;
        }
        Location spot = where != null ? where : Terrain.randomInsideBorder(world,
                minFromHub, config().getInt("placement_attempts", 40));
        if (spot == null) {
            plugin.getLogger().info("Spawner tower skipped - no standable ground inside the border.");
            stop();
            return;
        }
        base = spot.getBlock().getLocation();
        height = Math.max(8, config().getInt("height", 24));
        half = Math.max(2, config().getInt("half_width", 3));

        buildTower(world);
        placeSpawner(world);

        announce("event.tower_broadcast",
                "x", base.getBlockX(), "y", base.getBlockY(), "z", base.getBlockZ());
        titleAll("event.tower_title", "event.tower_subtitle");
        sound("sound", "entity.wither.spawn");
        plugin.getLogger().info("Spawner tower at " + Terrain.describe(base)
                + " (" + trackedBlockCount() + " blocks placed).");

        int period = Math.max(20, config().getInt("spawn_interval_ticks", 60));
        track(Bukkit.getScheduler().runTaskTimer(plugin, this::spawnDefenders, 40L, period));
    }

    // ------------------------------------------------------------------ build

    /** A plain square tower: four walls, a roof, and one stair block per level inside. */
    private void buildTower(World world) {
        Material wall = materialOr(config().getString("wall_material", "COBBLESTONE"),
                Material.COBBLESTONE);
        Material stair = materialOr(config().getString("stair_material", "COBBLESTONE_STAIRS"),
                Material.COBBLESTONE_STAIRS);
        int baseY = base.getBlockY();

        for (int y = 0; y < height; y++) {
            for (int x = -half; x <= half; x++) {
                for (int z = -half; z <= half; z++) {
                    boolean edge = Math.abs(x) == half || Math.abs(z) == half;
                    Block block = world.getBlockAt(base.getBlockX() + x, baseY + y,
                            base.getBlockZ() + z);
                    if (edge || y == height - 1) {
                        setTracked(block, wall);
                    } else {
                        setTracked(block, Material.AIR);
                    }
                }
            }
            placeClimbStep(world, baseY + y, stair, y);
        }
        // Doorway at the base, so the mobs pour out somewhere players can meet them.
        setTracked(world.getBlockAt(base.getBlockX(), baseY, base.getBlockZ() + half),
                Material.AIR);
        setTracked(world.getBlockAt(base.getBlockX(), baseY + 1, base.getBlockZ() + half),
                Material.AIR);
    }

    /**
     * One stair per level, against a different inside wall each time, so the climb winds upward.
     * After each lap of the four walls the position along the wall shifts by one block.
     */
    private void placeClimbStep(World world, int y, Material stair, int level) {
        int side = level % 4;
        int offset = (level / 4) % Math.max(1, half * 2 - 1) - (half - 1);
        int x;
        int z;
        BlockFace facing;
        switch (side) {
            case 0 -> {
                x = offset;
                z = -(half - 1);
                facing = BlockFace.SOUTH;
            }
            case 1 -> {
                x = half - 1;
                z = offset;
                facing = BlockFace.WEST;
            }
            case 2 -> {
                x = -offset;
                z = half - 1;
                facing = BlockFace.NORTH;
            }
            default -> {
                x = -(half - 1);
                z = -offset;
                facing = BlockFace.EAST;
            }
        }
        Block block = world.getBlockAt(base.getBlockX() + x, y, base.getBlockZ() + z);
        BlockData data = stair.createBlockData();
        if (data instanceof Stairs stairs) {
            stairs.setFacing(facing);
            stairs.setHalf(Bisected.Half.BOTTOM);
            data = stairs;
        }
        setTracked(block, data);
    }

    private void placeSpawner(World world) {
        int spawnerHeight = Math.max(3, height - 2);
        spawnerLocation = new Location(world, base.getBlockX(),
                base.getBlockY() + spawnerHeight, base.getBlockZ());
        Block block = spawnerLocation.getBlock();
        setTracked(block, Material.SPAWNER);
        if (block.getState() instanceof CreatureSpawner spawner) {
            EntityType type = MobWaveEvent.entityType(config().getString("spawner_type", "SKELETON"));
            spawner.setSpawnedType(type == null ? EntityType.SKELETON : type);
            spawner.setRequiredPlayerRange(Math.max(8, config().getInt("spawner_player_range", 32)));
            spawner.update();
        }
    }

    // --------------------------------------------------------------- defenders

    private void spawnDefenders() {
        if (collapsing || base == null || base.getWorld() == null) {
            return;
        }
        World world = base.getWorld();
        int alive = spawnedEntities().size();
        int cap = Math.max(4, config().getInt("max_alive_mobs", 28));
        if (alive >= cap) {
            return;
        }
        int perSpawn = Math.max(1, config().getInt("mobs_per_spawn", 3));
        for (int i = 0; i < perSpawn; i++) {
            // Ground mobs pour out of the base; archers appear at a random height up the shaft.
            boolean archer = random.nextDouble() < config().getDouble("archer_chance", 0.45);
            int y = archer ? 2 + random.nextInt(Math.max(1, height - 3)) : 1;
            Location spot = base.clone().add(random.nextInt(3) - 1, y, random.nextInt(3) - 1);
            spawnDefender(world, spot, archer);
        }
    }

    private void spawnDefender(World world, Location spot, boolean archer) {
        EntityType type;
        if (archer) {
            type = EntityType.SKELETON;
        } else {
            List<String> melee = config().getStringList("melee_pool");
            if (melee.isEmpty()) {
                melee = List.of("ZOMBIE", "VINDICATOR");
            }
            type = MobWaveEvent.entityType(melee.get(random.nextInt(melee.size())));
        }
        if (type == null) {
            return;
        }
        Entity entity = world.spawnEntity(spot, type);
        track(entity);
        if (entity instanceof Mob mob) {
            mob.setRemoveWhenFarAway(false);
        }
        if (entity instanceof Skeleton skeleton) {
            equipBow(skeleton);
        }
        if (entity instanceof LivingEntity living) {
            MobWaveEvent.scaleHealth(living, config().getDouble("mob_health_multiplier", 1.0));
            var equipment = living.getEquipment();
            if (equipment != null) {
                equipment.setItemInMainHandDropChance(0f);
            }
        }
    }

    /**
     * Flame for pressure, Punch for the knockback that makes the climb dangerous.
     *
     * <p>Both come free with a vanilla enchanted bow - no custom mob code needed.
     */
    private void equipBow(Skeleton skeleton) {
        ItemStack bow = new ItemStack(Material.BOW);
        boolean punch = random.nextDouble() < config().getDouble("punch_bow_chance", 0.5);
        var enchantment = LootTable.enchantment(punch ? "minecraft:punch" : "minecraft:flame");
        if (enchantment != null) {
            bow.addUnsafeEnchantment(enchantment,
                    punch ? Math.max(1, config().getInt("punch_level", 2)) : 1);
        }
        var equipment = skeleton.getEquipment();
        if (equipment != null) {
            equipment.setItem(EquipmentSlot.HAND, bow);
            equipment.setItemInMainHandDropChance(0f);
        }
    }

    // ---------------------------------------------------------------- collapse

    /** Called by the listener when the spawner is broken. */
    public void onSpawnerBroken(Player breaker) {
        if (collapsing) {
            return;
        }
        collapsing = true;
        payAllOnline(payout(), "event.tower_cleared");
        if (breaker != null) {
            int bonus = config().getInt("spawner_breaker_bonus", 0);
            if (bonus > 0) {
                plugin.points().add(breaker.getUniqueId(), bonus);
                plugin.messages().sendNamed(breaker, "event.tower_breaker_bonus", "points", bonus);
            }
        }
        startCollapseCountdown();
    }

    /**
     * The tower comes down when the spawner breaks, and anything still inside dies with it - but
     * nobody gets killed without a chance to react, so there is a countdown first.
     */
    private void startCollapseCountdown() {
        int seconds = Math.max(1, config().getInt("collapse_warning_seconds", 5));
        announce("event.tower_collapse_warning", "seconds", seconds);

        for (int i = seconds; i > 0; i--) {
            final int remaining = i;
            track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
                titleAll("event.tower_collapse_title", "event.tower_collapse_subtitle",
                        "seconds", remaining);
                Sounds.toAll(config().getString("collapse_tick_sound", "block.note_block.bass"),
                        1.0f, 0.6f);
            }, (seconds - i) * 20L));
        }
        track(Bukkit.getScheduler().runTaskLater(plugin, this::collapse, seconds * 20L));
    }

    /**
     * Brings it down.
     *
     * <p>Damage first, then restoration. The base class puts every tracked block back exactly as
     * it was, which on a normal world means the hillside the tower was cut into comes back too.
     */
    private void collapse() {
        World world = base == null ? null : base.getWorld();
        if (world != null) {
            double radius = half + 0.5;
            Location centre = base.clone().add(0, height / 2.0, 0);
            for (Entity entity : world.getNearbyEntities(centre, radius, height / 2.0, radius)) {
                if (entity instanceof LivingEntity living
                        && !(entity instanceof Player player && player.isFlying())) {
                    living.damage(config().getDouble("collapse_damage", 40.0));
                }
            }
            Sounds.atLocation(config().getString("collapse_sound", "entity.generic.explode"),
                    base, 1.0f, 0.7f);
        }
        announce("event.tower_collapsed");
        finish();
    }

    @Override
    protected void end() {
        // The base class restores every tracked block, which is the demolition. A reload mid-event
        // therefore also removes a half-built tower rather than leaving one nobody can finish.
        base = null;
        spawnerLocation = null;
        collapsing = false;
    }

    private static Material materialOr(String raw, Material fallback) {
        Material material = LootTable.material(raw);
        return material == null ? fallback : material;
    }
}
