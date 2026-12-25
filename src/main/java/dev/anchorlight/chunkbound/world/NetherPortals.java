package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the overworld's lit Nether portals are.
 *
 * <p>The Bukkit API has no way to ask for this. Finding a portal means reading blocks - which is
 * fine for one chunk and hopeless for a whole border, since a ring 512 blocks wide already covers
 * about a thousand chunks.
 *
 * <p>So they are recorded as they are lit. The challenge listener already handles
 * {@code PortalCreateEvent} to notice the Nether being reached, and that event carries the blocks,
 * so remembering one of them costs nothing.
 *
 * <p><strong>Recorded, then verified.</strong> A remembered location is a guess about the past: the
 * portal may have been broken since. {@link #usable} checks the block is still a portal and drops
 * the record if not, so no caller has to think about it.
 *
 * <p>The limitation worth knowing: a portal lit before the plugin was installed, or outside the
 * event window, is invisible here, because nothing recorded it. It becomes known the next time
 * somebody relights it.
 */
public final class NetherPortals {

    private static final String KEY = "nether_portals";

    /** Portal blocks closer together than this, in blocks, are treated as the same portal. */
    private static final double SAME_PORTAL_DISTANCE = 8;

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;
    private final List<Location> portals = new ArrayList<>();

    public NetherPortals(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    public void load() {
        portals.clear();
        for (String raw : store.raw().getStringList(KEY)) {
            Location location = parse(raw);
            if (location != null) {
                portals.add(location);
            }
        }
        if (!portals.isEmpty()) {
            plugin.getLogger().info("Known Nether portals: " + portals.size() + ".");
        }
    }

    private void save() {
        List<String> encoded = new ArrayList<>();
        for (Location location : portals) {
            encoded.add(serialise(location));
        }
        store.set(KEY, encoded);
        store.save();
    }

    /*
     * Written here rather than with StoneLib's LocationCodec, which lives in its `storage` package.
     * That package is the database code, and pom.xml deliberately leaves it out of the built jar,
     * so using LocationCodec would compile and then fail on the server with a
     * NoClassDefFoundError.
     *
     * Block precision on purpose. A portal is a block, and storing the fractional position of
     * whichever of its blocks the event happened to hand back would make two records of the same
     * portal look different.
     */

    private static String serialise(Location location) {
        return location.getWorld().getName() + "," + location.getBlockX() + ","
                + location.getBlockY() + "," + location.getBlockZ();
    }

    private Location parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split(",");
        if (parts.length != 4) {
            plugin.getLogger().warning("Malformed Nether portal record '" + raw + "' - ignored.");
            return null;
        }
        World world = Bukkit.getWorld(parts[0]);
        if (world == null) {
            // Not malformed: the world is not loaded yet, or has been renamed. The portal may
            // still be standing, so say that its record is being skipped.
            plugin.getLogger().warning("Nether portal record is in unknown world '" + parts[0]
                    + "' - ignored this boot.");
            return null;
        }
        try {
            return new Location(world, Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (NumberFormatException ex) {
            plugin.getLogger().warning("Malformed Nether portal record '" + raw + "' - ignored.");
            return null;
        }
    }

    /**
     * Records a newly lit portal.
     *
     * <p>One block is enough - the whole frame is not needed, and storing every portal block would
     * turn a handful of portals into a list of hundreds of near-identical entries.
     */
    public void remember(Location location) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        Location block = location.getBlock().getLocation();
        for (Location known : portals) {
            if (known.getWorld() != null && known.getWorld().equals(block.getWorld())
                    && known.distanceSquared(block)
                    < SAME_PORTAL_DISTANCE * SAME_PORTAL_DISTANCE) {
                return;
            }
        }
        portals.add(block);
        save();
        plugin.getLogger().info("Nether portal remembered at " + describe(block) + ".");
    }

    /**
     * Every portal that is still standing, in a loaded chunk, and inside the border.
     *
     * <p>All three conditions matter to the caller for different reasons. Still standing, because
     * the record is a memory rather than a fact. Loaded, because reading a block in an unloaded
     * chunk would force the chunk in just to answer the question. Inside the border, because a
     * portal the ladder has not opened out to yet is somewhere no player can reach.
     */
    public List<Location> usable() {
        List<Location> out = new ArrayList<>();
        List<Location> stale = new ArrayList<>();
        for (Location portal : portals) {
            World world = portal.getWorld();
            if (world == null) {
                stale.add(portal);
                continue;
            }
            if (!world.isChunkLoaded(portal.getBlockX() >> 4, portal.getBlockZ() >> 4)) {
                // Unloaded, not gone. Say nothing and leave the record alone.
                continue;
            }
            if (world.getBlockAt(portal).getType() != Material.NETHER_PORTAL) {
                stale.add(portal);
                continue;
            }
            if (!world.getWorldBorder().isInside(portal)) {
                continue;
            }
            out.add(portal.clone());
        }
        if (!stale.isEmpty()) {
            portals.removeAll(stale);
            save();
            plugin.getLogger().info("Forgot " + stale.size() + " Nether portal(s) that are no"
                    + " longer there.");
        }
        return out;
    }

    /** How many portals are on record, standing or not. */
    public int knownCount() {
        return portals.size();
    }

    /** Staff reset: forgets every recorded portal. */
    public void reset() {
        portals.clear();
        save();
    }

    private static String describe(Location location) {
        return location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ();
    }
}
