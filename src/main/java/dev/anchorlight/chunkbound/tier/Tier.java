package dev.anchorlight.chunkbound.tier;

import dev.anchorlight.stonelib.scaling.ScaledTarget;

/**
 * One rung of the border ladder.
 *
 * <p>Compare with RuinRun's tier, which is {@code (diameter, triggeredBy, boss,
 * unlockHintProgress)} - a single named goal and a mandatory boss. ChunkBound splits that in two:
 * stage one is always a resource requirement, and stage two is one of three variants, so
 * {@code boss} becomes optional and sits beside {@code challenge} and {@code shardCount} as one of
 * three possible stage-two references.
 *
 * @param index              position in the ladder, 0-based
 * @param id                 stable identifier, used in state files and staff commands
 * @param name               display name
 * @param diameter           the border diameter this tier opens out to
 * @param requirement        the authored stage-one requirement, before gating and scaling
 * @param scaling            how the requirement scales with population, applied once at lock time
 * @param stageTwo           what fires when stage one fills
 * @param boss               gate boss id, for {@link StageTwo#BOSS}
 * @param challenge          challenge id, for {@link StageTwo#CHALLENGE}
 * @param shardCount         shards required, for {@link StageTwo#SHARD}
 * @param unlockHintProgress where this tier is <em>expected</em> to land as a fraction of the
 *                           event. Pacing guidance for the schedule report only; it never gates
 *                           anything, so a community that races ahead is not held back.
 */
public record Tier(int index, String id, String name, double diameter,
                   Requirement requirement, ScaledTarget.Spec scaling,
                   StageTwo stageTwo, String boss, String challenge, int shardCount,
                   double unlockHintProgress) {

    public Tier {
        shardCount = Math.max(1, shardCount);
    }

    /** The stage-two reference as a single displayable string, for status output and logs. */
    public String stageTwoReference() {
        return switch (stageTwo) {
            case BOSS -> boss == null ? "(no boss set)" : boss;
            case CHALLENGE -> challenge == null ? "(no challenge set)" : challenge;
            case SHARD -> shardCount + " shard" + (shardCount == 1 ? "" : "s");
        };
    }

    /**
     * Whether this tier is authored well enough to be completable.
     *
     * <p>A tier whose stage two names nothing is a border that never opens, so this is checked at
     * load and reported loudly rather than discovered mid-event.
     */
    public boolean stageTwoValid() {
        return switch (stageTwo) {
            case BOSS -> boss != null && !boss.isBlank();
            case CHALLENGE -> challenge != null && !challenge.isBlank();
            case SHARD -> shardCount >= 1;
        };
    }
}
