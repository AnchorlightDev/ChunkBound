package dev.anchorlight.chunkbound.challenge;

import dev.anchorlight.stonelib.scaling.ScaledTarget;

import java.util.List;

/**
 * Config-shaped challenge definitions. Everything here is loaded from {@code challenges.yml}.
 *
 * <p>Note what is <em>not</em> here: the population-scaling fields. RuinRun repeats
 * {@code scaling / targetPerPlayer / fraction / targetMin / targetMax} on both its goal record and
 * its timed record, and repeats the arithmetic that reads them. Those moved to StoneLib as
 * {@link ScaledTarget.Spec}, so both records now carry one field and share one implementation.
 */
public final class ChallengeDefs {

    private ChallengeDefs() {
    }

    /**
     * A solo challenge. Most map onto a vanilla advancement, which means no custom detection
     * logic; the handful that do not use a {@link CustomTrigger}.
     */
    public record Solo(String id, String name, String description, int points,
                       String advancement, CustomTrigger trigger, int triggerAmount) {
    }

    /** Solo triggers that no vanilla advancement covers. */
    public enum CustomTrigger {
        NONE,
        DEATHS,
        BLAZE_ROD_IN_OVERWORLD,
        FULL_IRON_ARMOUR,
        ENDERMAN_KILL,
        /** Units contributed to the tier ladder, so the grind has solo milestones in it too. */
        UNITS_CONTRIBUTED
    }

    /**
     * A shared goal.
     *
     * <p>Payout splits a pool between contributors by share of the target, plus a smaller flat
     * bonus to everyone online at completion - paying only the people online when it fills would
     * reward idling.
     *
     * <p>{@code scaling} carries the configured baseline. Everything that compares progress
     * against a target must go through {@code ChallengeManager#effectiveTarget}, never read the
     * spec's base directly.
     */
    public record ServerGoal(String id, String name, String description, GoalType type,
                             ScaledTarget.Spec scaling, int contributorPool, int flatBonus,
                             boolean repeatable) {
    }

    public enum GoalType {
        /** Counting goals fed by listeners calling contribute(). */
        BLOCKS_PLACED,
        MOB_KILLS_BLOOD_MOON,
        NETHER_PORTAL_LIT,
        END_FRAMES_FILLED,
        /** State goals polled on a timer; progress is a snapshot, not an accumulation. */
        ALL_WEARING_IRON,
        PLAYERS_SLEEPING,
        /** Generic counter, driven only by staff or other plugin systems. */
        MANUAL
    }

    /**
     * A short window challenge, fired manually, by the scheduler, or as a tier's stage two.
     *
     * <p>Carries the same scaling as {@link ServerGoal} for the benefit of
     * {@link TimedType#PLAYER_COUNT}, which is otherwise a target that can never be met: asking
     * for twenty players when peak population is about twenty means the challenge never fires.
     */
    public record Timed(String id, String name, String description, TimedType type,
                        int durationSeconds, ScaledTarget.Spec scaling, int points,
                        List<Integer> countdownSeconds) {
    }

    public enum TimedType {
        /** Every player who lands a kill with a wooden sword during the window is paid. */
        KILL_WITH_WOODEN_SWORD,
        /** Paid to everyone online if all online players are at full health and hunger. */
        ALL_FULL_HEALTH_AND_HUNGER,
        /** Paid to everyone online if nobody dies for the whole window. */
        NO_DEATHS,
        /** Paid to everyone online if the online count reaches the target at any point. */
        PLAYER_COUNT,
        /** First player to reach within a few blocks of the border edge takes the payout. */
        FIRST_TO_BORDER_EDGE,
        /** A mob-kill target, for pairing with a blood moon. */
        MOB_KILLS,
        /** A blocks-placed target. */
        BLOCKS_PLACED
    }
}
