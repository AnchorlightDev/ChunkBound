package dev.anchorlight.chunkbound.tier;

/**
 * Where a tier has got to in the two-stage pipeline.
 *
 * <p>RuinRun's gate has four states - locked, queued, boss live, open - because its stage two is
 * always a boss. Generalising stage two into three variants needs two more: a challenge can be
 * running, and a shard can be awaited. Both are states a tier can sit in for a long time, and both
 * need to be distinguishable in a status report and across a restart, so neither can be folded
 * into a generic "stage two in progress".
 */
public enum GateState {

    /** Not this tier's turn yet. An earlier tier is still open. */
    LOCKED("locked"),

    /** Stage one: taking contributions. */
    FILLING("taking contributions"),

    /** Stage two: the gate boss is out. Killing it opens the border. */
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
