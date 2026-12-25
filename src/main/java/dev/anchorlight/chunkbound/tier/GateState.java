package dev.anchorlight.chunkbound.tier;

/**
 * Where a tier has got to in the two-stage pipeline.
 *
 * <p>Each kind of stage two has its own state rather than sharing a generic "stage two in
 * progress". A tier can sit in any of them for a long time, and both the status report and a
 * restart need to know which one it is.
 */
public enum GateState {

    /** Not this tier's turn yet: an earlier tier has not been finished. */
    LOCKED("locked"),

    /** Stage one: taking contributions. */
    FILLING("taking contributions"),

    /** Stage two: the gate boss is out, or about to spawn. Killing it opens the border. */
    BOSS_LIVE("gate boss is out"),

    /** Stage two: a challenge is running. Completing it opens the border. */
    CHALLENGE_LIVE("challenge running"),

    /** Stage two: waiting for someone to hand over a Border Shard. */
    SHARD_AWAITED("awaiting a Border Shard"),

    /** Done. The border has opened out to this tier. */
    OPEN("open");

    private final String description;

    GateState(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    /** True while stage two is running, whichever variant it is. */
    public boolean stageTwoLive() {
        return this == BOSS_LIVE || this == CHALLENGE_LIVE || this == SHARD_AWAITED;
    }
}
