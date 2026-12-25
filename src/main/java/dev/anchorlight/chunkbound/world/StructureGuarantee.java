package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.generator.structure.Structure;
import org.bukkit.util.StructureSearchResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Reports what a newly opened ring actually contains.
 *
 * <p>RuinRun's version of this <em>pastes</em> structures, and it has to: a superflat map has
 * nothing in it, so without intervention every ring beyond the hub is an empty plain and there is
 * nowhere to send anybody.
 *
 * <p>ChunkBound runs on a normal world, where that problem does not exist and the fix would be
 * actively harmful - pasting a village on top of terrain that already generated one is how you get
 * two villages inside each other. The expansion is self-rewarding here: new biomes and real
 * structures come into reach on their own, which is most of the reward for opening a tier.
 *
 * <p>So this is kept as a <strong>report</strong> rather than a generator. It tells staff what the
 * new ring opened up, which is genuinely useful for judging whether the tier curve is landing
 * anywhere interesting, and it leaves the hook in place if a future event on a stripped world ever
 * needs the pasting behaviour back.
 */
public final class StructureGuarantee {

    /** The structures worth naming in a log line. Not exhaustive - just the destinations. */
    private static final Structure[] INTERESTING = {
            Structure.VILLAGE_PLAINS, Structure.VILLAGE_DESERT, Structure.VILLAGE_SAVANNA,
            Structure.VILLAGE_SNOWY, Structure.VILLAGE_TAIGA,
            Structure.PILLAGER_OUTPOST, Structure.RUINED_PORTAL, Structure.SHIPWRECK,
            Structure.DESERT_PYRAMID, Structure.JUNGLE_PYRAMID, Structure.SWAMP_HUT,
            Structure.MONUMENT, Structure.MANSION, Structure.ANCIENT_CITY,
            Structure.TRAIL_RUINS, Structure.TRIAL_CHAMBERS
    };

    private final ChunkBoundPlugin plugin;

    public StructureGuarantee(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean enabled() {
        return plugin.configs().main().getBoolean("structure_report.enabled", true);
    }

    /**
     * Logs what the newly opened ring brings into reach.
     *
     * <p>Runs one structure lookup per type, which can generate chunks, so it is behind a config
     * flag and only fires on a tier opening - not on a timer.
     */
    public void ensureRingForTier(double previousDiameter, double newDiameter) {
        if (!enabled()) {
            return;
        }
        World world = plugin.overworld();
        if (world == null) {
            return;
        }
        Location hub = plugin.hubLocation();
        if (hub == null) {
            hub = world.getSpawnLocation();
        }
        double innerRadius = previousDiameter / 2.0;
        double outerRadius = newDiameter / 2.0;
        int searchRadius = searchRadiusChunks(outerRadius);

        List<String> found = new ArrayList<>();
        for (Structure structure : INTERESTING) {
            StructureSearchResult result;
            try {
                result = world.locateNearestStructure(hub, structure, searchRadius, false);
            } catch (RuntimeException ex) {
                continue;
            }
            if (result == null) {
                continue;
            }
            double distance = horizontal(hub, result.getLocation());
            // Only what the new ring reveals: anything inside the old radius was already reachable.
            if (distance > innerRadius && distance <= outerRadius) {
                found.add(structure.getKey().getKey() + " at "
                        + PortalRoom.describe(result.getLocation())
                        + " (" + Math.round(distance) + " blocks)");
            }
        }
        if (found.isEmpty()) {
            plugin.getLogger().info("Ring " + Math.round(previousDiameter) + " -> "
                    + Math.round(newDiameter) + " opened no notable structures. If several tiers in"
                    + " a row report this, the diameters may be growing too slowly to feel"
                    + " rewarding.");
        } else {
            plugin.getLogger().info("Ring " + Math.round(previousDiameter) + " -> "
                    + Math.round(newDiameter) + " brings into reach: " + String.join("; ", found));
        }
    }

    /**
     * A distance in blocks as the radius a structure search takes, which is in chunks.
     *
     * <p>Passing blocks straight in searches sixteen times too far in each direction, on the main
     * thread, for structures nobody can reach.
     */
    public static int searchRadiusChunks(double blocks) {
        return Math.max(1, (int) Math.ceil(blocks / 16.0));
    }

    private static double horizontal(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }
}
