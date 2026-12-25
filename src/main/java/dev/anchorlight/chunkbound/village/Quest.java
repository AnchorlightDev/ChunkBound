package dev.anchorlight.chunkbound.village;

import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import java.util.Locale;
import java.util.UUID;

/**
 * One village quest.
 *
 * <p>A quest is claimable by anyone who finds the village and is a <strong>race</strong>: the
 * first to complete it takes the reward and it closes for everyone else. Quests do not expire -
 * once generated, one stands for the rest of the event.
 *
 * <p>Deliberately mutable in exactly two places - {@code progress} and the completion fields -
 * because everything else about a quest is decided when it is generated and should never move.
 */
public final class Quest {

    public enum Type {
        /** Bring a quantity of something back to the giver. */
        FETCH,
        /** Kill a number of a named mob, anywhere. */
        KILL,
        /** Carry a parcel to another named village. Names the destination, never its coordinates. */
        DELIVERY;

        public static Type parse(String raw, Type fallback) {
            if (raw == null || raw.isBlank()) {
                return fallback;
            }
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return fallback;
            }
        }
    }

    private final Type type;
    private final Material material;
    private final int amount;
    private final EntityType mob;
    private final String destinationVillage;
    private final int pointsReward;
    private final boolean shardReward;

    private int progress;
    private boolean complete;
    private UUID completedBy;

    Quest(Type type, Material material, int amount, EntityType mob, String destinationVillage,
          int pointsReward, boolean shardReward) {
        this.type = type;
        this.material = material;
        this.amount = Math.max(1, amount);
        this.mob = mob;
        this.destinationVillage = destinationVillage;
        this.pointsReward = pointsReward;
        this.shardReward = shardReward;
    }

    public Type type() {
        return type;
    }

    public Material material() {
        return material;
    }

    public int amount() {
        return amount;
    }

    public EntityType mob() {
        return mob;
    }

    /**
     * A fixed destination for a DELIVERY quest. Always null for generated quests: the manager works
     * out the destination when a player asks, since it may not have been adopted yet.
     */
    public String destinationVillage() {
        return destinationVillage;
    }

    public int pointsReward() {
        return pointsReward;
    }

    /**
     * Whether finishing this one also hands over a Border Shard.
     *
     * <p>A deliberate third source of shards beside crates and the shop. A shard tier that stalls
     * has an anti-deadlock valve, but a quest someone can actually go and do is a better answer
     * than waiting for the valve to trip.
     */
    public boolean shardReward() {
        return shardReward;
    }

    public int progress() {
        return progress;
    }

    /** Adds progress. Only KILL quests accumulate; the others complete in one step. */
    void addProgress(int amount) {
        progress = Math.min(this.amount, progress + Math.max(0, amount));
    }

    public boolean readyToHandIn() {
        return progress >= amount;
    }

    public boolean complete() {
        return complete;
    }

    public UUID completedBy() {
        return completedBy;
    }

    void completeBy(UUID player) {
        this.complete = true;
        this.completedBy = player;
        this.progress = amount;
    }

    /** Restores a quest read back from a state file. */
    void restore(int progress, boolean complete, UUID completedBy) {
        this.progress = Math.clamp(progress, 0, amount);
        this.complete = complete;
        this.completedBy = completedBy;
    }
}
