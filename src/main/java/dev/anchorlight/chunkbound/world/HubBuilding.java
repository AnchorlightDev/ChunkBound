package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.world.Terrain;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

/**
 * The hub: the centre of the border, the spawn point, and where the contribution post lives.
 *
 * <p>Deliberately small. RuinRun builds an elaborate hub because a superflat world has nothing
 * else in it; here the world is the attraction and a large plugin-built structure would sit oddly
 * on generated terrain. What is needed is a flat, safe, findable platform at the centre of a
 * one-chunk border - so that is what this builds.
 *
 * <p>Placed once and persisted. Re-running it on an event in progress would flatten whatever
 * players have built at spawn.
 */
public final class HubBuilding {

    private static final String KEY_PLACED = "hub.placed";
    private static final String KEY_X = "hub.x";
    private static final String KEY_Y = "hub.y";
    private static final String KEY_Z = "hub.z";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;

    private Location hub;

    public HubBuilding(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    public void load() {
        World world = plugin.overworld();
        if (world == null) {
            return;
        }
        if (store.getBoolean(KEY_PLACED, false)) {
            hub = new Location(world, store.getInt(KEY_X, 0), store.getInt(KEY_Y, 64),
                    store.getInt(KEY_Z, 0));
            plugin.getLogger().info("Hub at " + Terrain.describe(hub) + ".");
        }
    }

    /** The hub location, falling back to world spawn before one has been placed. */
    public Location location() {
        if (hub != null) {
            return hub.clone();
        }
        World world = plugin.overworld();
        return world == null ? null : world.getSpawnLocation();
    }

    public boolean placed() {
        return hub != null;
    }

    /**
     * Builds the hub platform if it has not been built.
     *
     * @return true when something was placed
     */
    public boolean placeIfMissing() {
        if (placed()) {
            return false;
        }
        World world = plugin.overworld();
        if (world == null) {
            plugin.getLogger().severe("Cannot place the hub - the Overworld is missing.");
            return false;
        }
        Location spawn = world.getSpawnLocation();
        Location centre = Terrain.nearestStandable(world, spawn.getBlockX(), spawn.getBlockZ(), 24);
        if (centre == null) {
            plugin.getLogger().warning("No standable ground near world spawn - putting the hub at"
                    + " the spawn point regardless. Check it looks sane before the event.");
            centre = Terrain.surface(world, spawn.getBlockX(), spawn.getBlockZ());
        }
        if (centre == null) {
            return false;
        }
        build(world, centre);
        hub = centre.clone();
        store.set(KEY_PLACED, true);
        store.set(KEY_X, hub.getBlockX());
        store.set(KEY_Y, hub.getBlockY());
        store.set(KEY_Z, hub.getBlockZ());
        store.save();

        world.setSpawnLocation(hub);
        plugin.getLogger().info("Hub placed at " + Terrain.describe(hub)
                + " and set as world spawn.");
        return true;
    }

    /**
     * A flat platform with the contribution post at its centre.
     *
     * <p>Sized from config and kept inside the starting border, so the very first thing players
     * see is somewhere to stand rather than a hole in the ground.
     */
    private void build(World world, Location centre) {
        int radius = Math.max(2, plugin.configs().main().getInt("hub.platform_radius", 4));
        Material floor = material(plugin.configs().main()
                .getString("hub.floor_material", "SMOOTH_STONE"), Material.SMOOTH_STONE);
        Material edge = material(plugin.configs().main()
                .getString("hub.edge_material", "STONE_BRICKS"), Material.STONE_BRICKS);

        int baseY = centre.getBlockY() - 1;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z > radius * radius) {
                    continue;
                }
                boolean rim = x * x + z * z > (radius - 1) * (radius - 1);
                world.getBlockAt(centre.getBlockX() + x, baseY, centre.getBlockZ() + z)
                        .setType(rim ? edge : floor, false);
                // Clear headroom so the platform is actually usable.
                for (int y = 1; y <= 3; y++) {
                    Block above = world.getBlockAt(centre.getBlockX() + x, baseY + y,
                            centre.getBlockZ() + z);
                    if (!above.getType().isAir()) {
                        above.setType(Material.AIR, false);
                    }
                }
            }
        }
        // The contribution post, at the centre where it cannot be missed.
        Material postMaterial = material(plugin.configs().main()
                .getString("hub.post_material", "BARREL"), Material.BARREL);
        Block post = world.getBlockAt(centre.getBlockX(), baseY + 1, centre.getBlockZ());
        post.setType(postMaterial, false);
        plugin.contributionPost().setPost(post.getLocation());

        Bukkit.getScheduler().runTask(plugin, () ->
                plugin.getLogger().info("Contribution post placed at "
                        + Terrain.describe(post.getLocation()) + "."));
    }

    private Material material(String name, Material fallback) {
        Material material = Material.matchMaterial(name);
        if (material == null) {
            plugin.getLogger().warning("Unknown hub material '" + name + "' - using " + fallback + ".");
            return fallback;
        }
        return material;
    }

    /** Staff reset, so a fresh event can place a hub again. */
    public void reset() {
        hub = null;
        store.set(KEY_PLACED, false);
        store.save();
    }
}
