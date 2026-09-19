package dev.anchorlight.chunkbound.world;

import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * Whether a piece of the world is ground you can build an event on.
 *
 * <p>This is deliberately a different question from {@link Terrain#standable(Location)}, which asks
 * whether a <em>player</em> could stand somewhere. Both of the siting bugs that reached a live test
 * event came from treating those two questions as the same one:
 *
 * <ul>
 *   <li>A meteor landed on a frozen lake. Ice is solid, so it is standable - but the crater removed
 *       the ice sheet, stopped at the protected water beneath and left a square hole in a lake.</li>
 *   <li>A hub was placed on the surface of an ocean, because the search for standable ground gave
 *       up after 24 blocks and the fallback used the spawn column regardless. A one-chunk border
 *       centred on open water is not a hard start, it is an unplayable one.</li>
 * </ul>
 *
 * <p>So: standable answers "can I stand here", and this answers "is there something under me that
 * will still be here once the event has used it".
 */
public final class Ground {

    private Ground() {
    }

    /**
     * Ground that holds: solid, not a liquid, and not a thin lid over one.
     *
     * <p>Note what is excluded and why. Ice and packed ice are solid and pass every generic test,
     * and what is underneath them is water. Powder snow looks like ground and is not. A snow
     * <em>layer</em> is the top of the column on a snowy map and is one pixel of nothing, while a
     * snow <em>block</em> is a metre of packed snow with real ground under it and is fine.
     */
    public static boolean solid(Material material) {
        if (material == null || material.isAir() || !material.isSolid()) {
            return false;
        }
        return switch (material) {
            case ICE, PACKED_ICE, BLUE_ICE, FROSTED_ICE, WATER, LAVA, POWDER_SNOW -> false;
            default -> true;
        };
    }

    /** Whether the column under {@code at} is solid ground for {@code depth} blocks down. */
    public static boolean solidBelow(Location at, int depth) {
        if (at == null || at.getWorld() == null) {
            return false;
        }
        World world = at.getWorld();
        for (int y = at.getBlockY() - 1; y >= at.getBlockY() - depth; y--) {
            if (!solid(world.getBlockAt(at.getBlockX(), y, at.getBlockZ()).getType())) {
                return false;
            }
        }
        return true;
    }

    /**
     * What fraction of a square area around {@code centre} is solid ground.
     *
     * <p>A single standable column is not enough to site anything on: a one-block rock in an ocean
     * passes that test, and a border drawn around it is the same softlock as the water it sticks
     * out of. Sampled on a stride rather than block by block, because this runs over a wide search
     * and every column touched loads a chunk.
     *
     * @param half   half the width of the square to sample, in blocks
     * @param stride how far apart to sample; 1 checks every column
     */
    public static double landFraction(World world, int x, int z, int half, int stride) {
        if (world == null) {
            return 0;
        }
        int step = Math.max(1, stride);
        int solid = 0;
        int total = 0;
        for (int dx = -half; dx <= half; dx += step) {
            for (int dz = -half; dz <= half; dz += step) {
                Location column = Terrain.surface(world, x + dx, z + dz);
                total++;
                if (column != null && solid(world.getBlockAt(column.getBlockX(),
                        column.getBlockY() - 1, column.getBlockZ()).getType())) {
                    solid++;
                }
            }
        }
        return total == 0 ? 0 : (double) solid / total;
    }
}
