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
 * <p>Deliberately small. The generated world is the attraction, and a large plugin-built structure
 * would sit oddly on it. What is needed is a flat, safe, findable platform at the centre of a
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

    /** Distance between search rings when looking for a hub site: one chunk. */
    private static final int SEARCH_STEP = 16;

    /** Blocks of air cleared above the platform, so players can stand and jump on it. */
    private static final int HEADROOM = 3;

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
        Location centre = findSite(world, spawn);
        if (centre == null) {
            plugin.getLogger().severe("No site for the hub within "
                    + searchRadius() + " blocks of world spawn with enough land to hold a"
                    + " one-chunk border. NOT placing a hub: a border centred on open water is an"
                    + " unplayable event, not a hard one. Move the world spawn to land, or raise"
                    + " hub.search_radius, and restart.");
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

    private int searchRadius() {
        return Math.max(32, plugin.configs().main().getInt("hub.search_radius", 512));
    }

    /**
     * Finds somewhere the event can actually be played.
     *
     * <p>The case to avoid is an ocean spawn. The hub is also the centre of a one-chunk border, so
     * a hub on open water means players spawn swimming with no land inside the ring, no wood, no
     * stone and nothing to contribute. That is not a difficult start, it is a dead one.
     *
     * <p>So the search goes a long way, because escaping an ocean takes hundreds of blocks. A
     * candidate has to have <em>land around it</em>, not just one standable column: a rock sticking
     * out of the sea passes the column test and is just as unplayable. And when nothing qualifies
     * this gives up rather than settling for the spawn column.
     *
     * <p>Points are sampled on widening rings, so the site found is close to the nearest one that
     * works, without checking every column in a 512-block circle.
     *
     * @return the site, or null when nowhere within the search radius will do
     */
    private Location findSite(World world, Location spawn) {
        int maxRadius = searchRadius();
        int half = Math.max(4, plugin.configs().main().getInt("hub.required_land_radius", 8));
        double required = Math.clamp(
                plugin.configs().main().getDouble("hub.required_land_fraction", 0.8), 0.0, 1.0);

        if (suitable(world, spawn.getBlockX(), spawn.getBlockZ(), half, required)) {
            return Terrain.surface(world, spawn.getBlockX(), spawn.getBlockZ());
        }
        for (int radius = SEARCH_STEP; radius <= maxRadius; radius += SEARCH_STEP) {
            // More points on wider rings, which keeps them about 25 blocks apart.
            int samples = Math.max(8, radius / 4);
            for (int i = 0; i < samples; i++) {
                double angle = (Math.PI * 2 / samples) * i;
                int x = (int) Math.round(spawn.getX() + Math.cos(angle) * radius);
                int z = (int) Math.round(spawn.getZ() + Math.sin(angle) * radius);
                if (suitable(world, x, z, half, required)) {
                    plugin.getLogger().warning("World spawn has no land for a hub. Moved the hub "
                            + radius + " blocks to " + x + ", " + z + " - the border and the spawn"
                            + " point move with it.");
                    return Terrain.surface(world, x, z);
                }
            }
        }
        return null;
    }

    /** A column with real ground under it, and enough land around it to hold the starting border. */
    private boolean suitable(World world, int x, int z, int half, double requiredLand) {
        Location column = Terrain.surface(world, x, z);
        if (column == null || !Terrain.standable(column) || !Ground.solidBelow(column, 3)) {
            return false;
        }
        return Ground.landFraction(world, x, z, half, 2) >= requiredLand;
    }

    /**
     * A flat, round platform with the contribution post at its centre.
     *
     * <p>Sized from config. The default fits inside the starting border, but nothing here checks
     * that a larger {@code hub.platform_radius} does.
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
                for (int y = 1; y <= HEADROOM; y++) {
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

    /** The material with this name, or {@code fallback} (with a warning) if there is none. */
    private Material material(String name, Material fallback) {
        Material material = Material.matchMaterial(name);
        if (material == null) {
            plugin.getLogger().warning("Unknown hub material '" + name + "' - using " + fallback + ".");
            return fallback;
        }
        return material;
    }

    /**
     * Whether a block is part of the hub platform, and so must not be mined.
     *
     * <p>Deliberately the <em>exact</em> blocks rather than a bubble around the hub. A protection
     * radius would be the obvious implementation and would be catastrophic here: the starting
     * border is sixteen blocks across, so a bubble big enough to cover the platform covers most of
     * the chunk the whole server is standing in, and nobody could mine the dirt and cobblestone
     * that tier 1 asks for. This covers the floor disc only; the post on top of it is protected
     * separately, by {@code ContributionListener}.
     */
    public boolean isPlatform(Location location) {
        if (hub == null || location == null || location.getWorld() == null
                || !location.getWorld().equals(hub.getWorld())) {
            return false;
        }
        if (!plugin.configs().main().getBoolean("hub.protect_platform", true)) {
            return false;
        }
        if (location.getBlockY() != hub.getBlockY() - 1) {
            return false;
        }
        int radius = Math.max(2, plugin.configs().main().getInt("hub.platform_radius", 4));
        int dx = location.getBlockX() - hub.getBlockX();
        int dz = location.getBlockZ() - hub.getBlockZ();
        return dx * dx + dz * dz <= radius * radius;
    }

    /**
     * Puts the platform back if part of it has gone. Only fills air, so a floor block that was
     * swapped for another block is left alone.
     *
     * <p>Protection stops players; it does not stop staff, an explosion the plugin itself set off,
     * or a world edit. Rebuilding the floor is cheap, and the alternative is a hub with holes in
     * it.
     *
     * @return how many blocks were replaced
     */
    public int repairPlatform() {
        World world = plugin.overworld();
        if (world == null || hub == null) {
            return 0;
        }
        int radius = Math.max(2, plugin.configs().main().getInt("hub.platform_radius", 4));
        Material floor = material(plugin.configs().main()
                .getString("hub.floor_material", "SMOOTH_STONE"), Material.SMOOTH_STONE);
        Material edge = material(plugin.configs().main()
                .getString("hub.edge_material", "STONE_BRICKS"), Material.STONE_BRICKS);
        int baseY = hub.getBlockY() - 1;
        int repaired = 0;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (x * x + z * z > radius * radius) {
                    continue;
                }
                Block block = world.getBlockAt(hub.getBlockX() + x, baseY, hub.getBlockZ() + z);
                if (!block.getType().isAir()) {
                    continue;
                }
                boolean rim = x * x + z * z > (radius - 1) * (radius - 1);
                block.setType(rim ? edge : floor, false);
                repaired++;
            }
        }
        return repaired;
    }

    /** Staff reset, so a fresh event can place a hub again. */
    public void reset() {
        hub = null;
        store.set(KEY_PLACED, false);
        store.save();
    }
}
