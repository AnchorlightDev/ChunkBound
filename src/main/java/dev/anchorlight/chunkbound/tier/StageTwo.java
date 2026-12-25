package dev.anchorlight.chunkbound.tier;

import java.util.Locale;

/**
 * What happens once a tier's resource requirement is full.
 *
 * <p>Stage one is always the same - the community hands in materials until the bar fills. Stage two
 * rotates, and it is authored per tier rather than randomised, because the rhythm of the event is
 * something to compose deliberately: a boss, then a challenge, then a shard reads as a designed
 * sequence in a way that three dice rolls never will.
 *
 * <p>Stage two never begins until stage one completes. That ordering is the whole reason the
 * pipeline has two stages: it means the border opens immediately after something dramatic rather
 * than after a bar quietly filling, and it means a gate boss appears at a roughly predictable
 * moment instead of while half the server is underground.
 */
public enum StageTwo {

    /**
     * Spawn the tier's gate boss. Killing it opens the border.
     *
     * <p>Requires {@code boss} on the tier.
     */
    BOSS,

    /**
     * Start a server goal or a timed challenge. Completing it opens the border.
     *
     * <p>Requires {@code challenge} on the tier, naming one defined in {@code challenges.yml}.
     */
    CHALLENGE,

    /**
     * Someone must hand over a Border Shard.
     *
     * <p>The shard is the key that turns the lock, not a currency: the number required stays at one
     * or two, and the difficulty curve is carried by the resource requirement instead. A shard tier
     * can stall if nobody is holding one, so it has an anti-deadlock valve - see
     * {@link GateManager#checkShardValve}.
     */
    SHARD;

    public static StageTwo parse(String raw, StageTwo fallback) {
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
