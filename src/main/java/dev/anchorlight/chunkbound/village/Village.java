package dev.anchorlight.chunkbound.village;

import org.bukkit.Location;

import java.util.UUID;

/**
 * One adopted village.
 *
 * <p>Note the word: <em>adopted</em>, not built. ChunkBound runs on a normal world where villages
 * generate on their own, so this is a marker laid over one that already exists - a name, a
 * questgiver, and a couple of quests.
 *
 * <p>That is also why a village is the reward for expanding. Opening a tier does not merely make
 * the ring bigger; it brings real villages into reach, and each one arrives with something to do.
 */
public final class Village {

    private final String id;
    private final String name;
    private final Location centre;

    /** The villager currently acting as questgiver, or null if none has been found yet. */
    private UUID questgiver;

    /** The person's name. Derived from the coordinates, so it never needs saving. */
    private final String questgiverName;

    Village(String id, String name, Location centre, String questgiverName) {
        this.id = id;
        this.name = name;
        this.centre = centre.clone();
        this.questgiverName = questgiverName;
    }

    /** Stable key, derived from the centre block. The state file stores the village under it. */
    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public Location centre() {
        return centre.clone();
    }

    public String questgiverName() {
        return questgiverName;
    }

    public UUID questgiver() {
        return questgiver;
    }

    void setQuestgiver(UUID questgiver) {
        this.questgiver = questgiver;
    }

    public boolean hasQuestgiver() {
        return questgiver != null;
    }

    /**
     * Horizontal distance from a point, for "which village is this" lookups. A point in another
     * world is infinitely far away, in effect: {@link Double#MAX_VALUE}.
     */
    public double distanceTo(Location location) {
        if (location == null || location.getWorld() == null
                || centre.getWorld() == null || !centre.getWorld().equals(location.getWorld())) {
            return Double.MAX_VALUE;
        }
        double dx = centre.getX() - location.getX();
        double dz = centre.getZ() - location.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** The key a village at these coordinates would have. */
    static String idFor(int blockX, int blockZ) {
        return blockX + "_" + blockZ;
    }
}
