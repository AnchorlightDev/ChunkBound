package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.GoalType;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.ServerGoal;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.EndPortalFrame;
import org.bukkit.generator.structure.Structure;
import org.bukkit.util.StructureSearchResult;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Decides, once, how players will reach the End - and then remembers.
 *
 * <p>ChunkBound runs on a normal world, so a real stronghold probably exists. Whether it is
 * <em>reachable</em> is a different question: it has to fall inside the largest border tier, or
 * the dragon is behind a wall nobody can cross. So on first start this searches, compares, and
 * either adopts the stronghold or builds a portal room.
 *
 * <h2>The two things this has to get right</h2>
 *
 * <p><strong>Idempotency.</strong> The decision is persisted. Without that, every restart would
 * search again, and any restart after the world had changed could reach a different conclusion and
 * place a second portal room - leaving two portals, one of which the goal is not watching.
 *
 * <p><strong>One coordinate.</strong> Whatever is decided, the chosen coordinate is persisted and
 * <em>everything</em> reads it from here: the frame goal, the validation, the staff commands.
 * RuinRun counts eyes at the fixed {@code portal_room.x/y/z} config coordinate, which is correct
 * only because it always builds its own room. Here, adopting a real stronghold would leave that
 * code watching an empty patch of ground while players light the actual portal somewhere else -
 * the frame goal would never complete and nothing would say why.
 *
 * <p>Player-placed frames are handled separately and need no coordinate at all: the challenge
 * listener fires on end-portal-frame placement anywhere, so a community that builds its own portal
 * still registers.
 */
public final class PortalDecision {

    /** How the End is reached. */
    public enum Route {
        /** A real stronghold, found within reach. */
        STRONGHOLD,
        /** A portal room this plugin built. */
        PLACED_ROOM,
        /** No decision made yet. */
        UNDECIDED
    }

    private static final String KEY_ROUTE = "portal.route";
    private static final String KEY_WORLD = "portal.world";
    private static final String KEY_X = "portal.x";
    private static final String KEY_Y = "portal.y";
    private static final String KEY_Z = "portal.z";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;
    private final PortalRoom room;

    private Route route = Route.UNDECIDED;
    private Location centre;

    public PortalDecision(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
        this.room = new PortalRoom(plugin);
    }

    // ------------------------------------------------------------ persistence

    public void load() {
        String rawRoute = store.getString(KEY_ROUTE, Route.UNDECIDED.name());
        try {
            route = Route.valueOf(rawRoute.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            route = Route.UNDECIDED;
        }
        String worldName = store.getString(KEY_WORLD, null);
        World world = worldName == null ? null : Bukkit.getWorld(worldName);
        if (route != Route.UNDECIDED && world != null) {
            centre = new Location(world, store.getInt(KEY_X, 0), store.getInt(KEY_Y, 0),
                    store.getInt(KEY_Z, 0));
            plugin.getLogger().info("End portal decision already made: " + route
                    + " at " + PortalRoom.describe(centre) + ". Not searching again.");
        } else if (route != Route.UNDECIDED) {
            plugin.getLogger().warning("End portal decision recorded as " + route
                    + " but its world '" + worldName + "' is missing - treating as undecided.");
            route = Route.UNDECIDED;
        }
    }

    private void persist(Route decided, Location where) {
        route = decided;
        centre = where.clone();
        store.set(KEY_ROUTE, decided.name());
        store.set(KEY_WORLD, where.getWorld().getName());
        store.set(KEY_X, where.getBlockX());
        store.set(KEY_Y, where.getBlockY());
        store.set(KEY_Z, where.getBlockZ());
        store.save();
    }

    // -------------------------------------------------------------- the choice

    public Route route() {
        return route;
    }

    public boolean decided() {
        return route != Route.UNDECIDED && centre != null;
    }

    /** The one true portal coordinate. Everything that needs it reads it here. */
    public Location centre() {
        return centre == null ? null : centre.clone();
    }

    /**
     * Makes the decision if it has not been made.
     *
     * <p>Does nothing when a decision is already recorded, which is what stops a restart placing
     * a second room.
     */
    public void decideIfNeeded() {
        if (decided()) {
            validateAndLog();
            return;
        }
        World world = plugin.overworld();
        if (world == null) {
            plugin.getLogger().severe("Cannot decide the End route - the Overworld is missing.");
            return;
        }
        Location hub = plugin.hubLocation();
        if (hub == null) {
            hub = world.getSpawnLocation();
        }
        double finalRadius = plugin.ladder().largestDiameter() / 2.0;
        if (finalRadius <= 0) {
            plugin.getLogger().severe("Cannot decide the End route - the tier ladder is empty, "
                    + "so there is no final border radius to compare against.");
            return;
        }
        Location stronghold = findStronghold(world, hub, finalRadius);
        if (stronghold != null) {
            double distance = horizontalDistance(hub, stronghold);
            plugin.getLogger().info("END ROUTE: using the real stronghold at "
                    + PortalRoom.describe(stronghold) + " - " + Math.round(distance)
                    + " blocks from the hub, inside the final border radius of "
                    + Math.round(finalRadius) + ".");
            persist(Route.STRONGHOLD, stronghold);
            validateAndLog();
            return;
        }
        Location placement = plannedRoomCentre(world, hub, finalRadius);
        plugin.getLogger().info("END ROUTE: no stronghold within the final border radius of "
                + Math.round(finalRadius) + " - placing a portal room at "
                + PortalRoom.describe(placement) + " instead.");
        room.place(placement);
        persist(Route.PLACED_ROOM, placement);
        validateAndLog();
    }

    /**
     * Searches for the nearest stronghold and returns it only if it is inside the final border.
     *
     * <p>This is a main-thread structure lookup and it can generate chunks, so it is slow - on the
     * order of seconds on a fresh world. It runs once, at startup, behind the persisted decision,
     * which is the only reason that is acceptable. The elapsed time is logged so a long hang has
     * an explanation in the log rather than looking like a freeze.
     */
    private Location findStronghold(World world, Location hub, double finalRadius) {
        if (!plugin.configs().main().getBoolean("portal_room.prefer_real_stronghold", true)) {
            plugin.getLogger().info("Stronghold search disabled by config - placing a room.");
            return null;
        }
        int searchRadius = StructureGuarantee.searchRadiusChunks(finalRadius);
        long startedAt = System.currentTimeMillis();
        StructureSearchResult result;
        try {
            result = world.locateNearestStructure(hub, Structure.STRONGHOLD, searchRadius, false);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Stronghold search failed (" + ex.getMessage()
                    + ") - falling back to a placed room.");
            return null;
        }
        long elapsed = System.currentTimeMillis() - startedAt;
        if (result == null) {
            plugin.getLogger().info("Stronghold search found nothing within "
                    + Math.round(finalRadius) + " blocks (" + elapsed + "ms).");
            return null;
        }
        Location found = result.getLocation();
        double distance = horizontalDistance(hub, found);
        plugin.getLogger().info("Stronghold search found one at " + PortalRoom.describe(found)
                + ", " + Math.round(distance) + " blocks away (" + elapsed + "ms).");

        if (distance > finalRadius) {
            plugin.getLogger().info("That stronghold is outside the final border radius of "
                    + Math.round(finalRadius) + " - it would never be reachable, so it is rejected.");
            return null;
        }
        // locateNearestStructure returns the structure origin, not its portal room. Finding the
        // actual portal inside a stronghold is not something the API exposes, so the frames are
        // wherever vanilla put them - which is exactly why the frame goal must not count at a
        // fixed coordinate. Players light the real portal; the listener notices their frames.
        return found;
    }

    /**
     * Where to put a placed room: far enough out to be a late-tier destination, and inside the
     * final ring.
     */
    private Location plannedRoomCentre(World world, Location hub, double finalRadius) {
        var config = plugin.configs().main();
        if (config.getBoolean("portal_room.use_fixed_coordinate", false)) {
            return new Location(world,
                    config.getInt("portal_room.x", 400),
                    config.getInt("portal_room.y", 20),
                    config.getInt("portal_room.z", 400));
        }
        // Default: a fraction of the way out toward the final ring, underground.
        double fraction = Math.clamp(
                config.getDouble("portal_room.distance_fraction", 0.75), 0.1, 0.95);
        double distance = finalRadius * fraction;
        double angle = Math.toRadians(config.getDouble("portal_room.bearing_degrees", 45.0));
        int x = (int) Math.round(hub.getX() + Math.cos(angle) * distance);
        int z = (int) Math.round(hub.getZ() + Math.sin(angle) * distance);
        int y = config.getInt("portal_room.y", 20);
        return new Location(world, x, y, z);
    }

    private static double horizontalDistance(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    // -------------------------------------------------------------- validation

    /** Startup validation. Logs loudly rather than failing quietly. */
    public void validateAndLog() {
        if (!decided()) {
            plugin.getLogger().warning("END ROUTE: undecided. The dragon may be unreachable. "
                    + "Run /chunkbound portal decide.");
            return;
        }
        if (route == Route.PLACED_ROOM) {
            List<String> problems = room.problemsAt(centre);
            int eyes = room.eyesPlacedAt(centre);
            if (room.framesAt(centre) == 0) {
                plugin.getLogger().warning("PORTAL ROOM: no end portal frames at "
                        + PortalRoom.describe(centre)
                        + ". Run /chunkbound portal place, or the dragon is unreachable.");
            } else if (problems.isEmpty()) {
                plugin.getLogger().info("PORTAL ROOM: all 12 frames present and correctly"
                        + " oriented at " + PortalRoom.describe(centre)
                        + " (" + eyes + " eyes placed).");
            } else {
                plugin.getLogger().severe("PORTAL ROOM at " + PortalRoom.describe(centre)
                        + " is broken - the portal will not light. Problems: "
                        + String.join("; ", problems));
            }
        }
        checkReachability();
    }

    /**
     * The portal must not be reachable on day one, and must be reachable eventually.
     *
     * <p>Reads the persisted coordinate, not config - so this checks the portal that actually
     * exists rather than the one config used to describe.
     */
    private void checkReachability() {
        Location hub = plugin.hubLocation();
        if (hub == null || centre == null) {
            return;
        }
        double starting = plugin.configs().border().getDouble("starting_diameter", 16.0);
        double distance = horizontalDistance(hub, centre);

        if (distance <= starting / 2.0) {
            plugin.getLogger().warning("END PORTAL is inside the starting border ("
                    + Math.round(distance) + " blocks from the hub, starting radius "
                    + Math.round(starting / 2.0) + "). It should sit in a late-tier ring, "
                    + "not be reachable at the start.");
        }
        double largest = plugin.ladder().largestDiameter();
        if (largest > 0 && distance > largest / 2.0) {
            plugin.getLogger().warning("END PORTAL is outside even the largest border tier ("
                    + Math.round(distance) + " blocks from the hub, largest radius "
                    + Math.round(largest / 2.0) + "). Players will never reach it.");
        }
    }

    // ------------------------------------------------------------- frame goal

    /**
     * Feeds the end-frames server goal from the live portal state.
     *
     * <p>Reads the persisted coordinate. For an adopted stronghold the frames are wherever vanilla
     * generated them, so this contributes nothing and the goal is driven by the listener instead -
     * see {@link #onFrameUsed}.
     */
    public void syncFrameGoal() {
        if (!decided() || route != Route.PLACED_ROOM) {
            return;
        }
        raiseFrameGoal(room.eyesPlacedAt(centre), null);
    }

    /**
     * Somebody used an end portal frame, wherever it is.
     *
     * <p>Counts the eyes in the portal that frame belongs to. This is the only thing that moves the
     * goal in a real stronghold, whose portal room the server will not give a coordinate for.
     */
    public void onFrameUsed(Block frame, UUID player) {
        // A portal is five blocks across, so every other frame is within four of this one.
        int reach = 4;
        int eyes = 0;
        for (int x = -reach; x <= reach; x++) {
            for (int z = -reach; z <= reach; z++) {
                if (frame.getRelative(x, 0, z).getBlockData() instanceof EndPortalFrame data
                        && data.hasEye()) {
                    eyes++;
                }
            }
        }
        raiseFrameGoal(eyes, player);
    }

    /** Brings the frame goal up to this many eyes. Never down: a goal does not lose progress. */
    private void raiseFrameGoal(int eyes, UUID contributor) {
        if (eyes <= 0) {
            return;
        }
        for (ServerGoal goal : plugin.challenges().serverGoals()) {
            if (goal.type() != GoalType.END_FRAMES_FILLED
                    || plugin.challenges().isGoalComplete(goal.id())) {
                continue;
            }
            int already = plugin.challenges().progress(goal.id());
            if (eyes > already) {
                plugin.challenges().contribute(goal.id(), contributor, eyes - already);
            }
        }
    }

    /**
     * A player placed an end portal frame somewhere.
     *
     * <p>Registers wherever it is. A community that ignores the placed room and builds its own
     * portal has still done the work, and the goal should say so.
     */
    public void onFramePlaced(Location where) {
        if (plugin.dimensions().endReached()) {
            return;
        }
        for (ServerGoal goal : plugin.challenges().serverGoals()) {
            if (goal.type() == GoalType.END_FRAMES_FILLED
                    && !plugin.challenges().isGoalComplete(goal.id())) {
                plugin.challenges().contribute(goal.id(), null, 1);
            }
        }
    }

    /** Staff: rebuild the room at the decided coordinate. */
    public boolean placeNow() {
        if (!decided() || route != Route.PLACED_ROOM) {
            return false;
        }
        room.place(centre);
        return true;
    }

    /** Staff reset, so a fresh event on the same world can decide again. */
    public void reset() {
        route = Route.UNDECIDED;
        centre = null;
        store.remove(KEY_ROUTE);
        store.remove(KEY_WORLD);
        store.remove(KEY_X);
        store.remove(KEY_Y);
        store.remove(KEY_Z);
        store.save();
    }

    public String describe() {
        return decided()
                ? route + " at " + PortalRoom.describe(centre)
                : "undecided";
    }
}
