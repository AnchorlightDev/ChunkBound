package dev.anchorlight.chunkbound.clock;

import dev.anchorlight.chunkbound.config.ConfigManager;
import dev.anchorlight.stonelib.clock.EventClock;
import dev.anchorlight.stonelib.clock.EventWindow;
import dev.anchorlight.stonelib.time.Durations;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * ChunkBound's view of the event clock: StoneLib's {@link EventClock} plus this event's own phase
 * boundaries.
 *
 * <p>The split is the point. The clock itself - two timestamps in, normalised progress out, a
 * simulation hook for testing - is the same for every timed event, so it lives in StoneLib. Where
 * the death penalty arms and where the frontier shop opens are opinions about <em>this</em> event,
 * so they live here and are read from config.
 *
 * <p>Fractions stretch with the run; durations before the end do not. The countdown and the border
 * collapse are about the ending specifically, so they keep their configured length (one hour by
 * default) however long the event runs.
 */
public final class EventSchedule {

    /**
     * The event length the configured world-event intervals are written for. A longer run stretches
     * them, see {@link #intervalScale()}.
     */
    private static final Duration REFERENCE = Duration.ofDays(3);

    private final ConfigManager configs;
    private final EventClock clock;
    private final Logger logger;

    public EventSchedule(ConfigManager configs, Logger logger) {
        this.configs = configs;
        this.logger = logger;
        this.clock = new EventClock(REFERENCE, logger);
        reload();
    }

    /**
     * Re-reads the window from config.
     *
     * <p>The values are read with {@code get} rather than {@code getString} on purpose: YAML
     * resolves an unquoted ISO-8601 timestamp into a {@code Date}, and the config library drops
     * the quotes the bundled resource ships with when it rewrites the file on merge.
     * {@code getString} would then hand back {@code Date.toString()}, which is not ISO-8601 and
     * would fail to parse. {@link EventWindow} handles both shapes.
     */
    public void reload() {
        clock.apply(EventWindow.parse(
                configs.main().get("schedule.start"),
                configs.main().get("schedule.end"),
                configs.main().getString("schedule.timezone", ""),
                REFERENCE,
                logger));
    }

    /** The clock underneath, for progress, simulation and the raw timestamps. */
    public EventClock clock() {
        return clock;
    }

    // ------------------------------------------------------------ pass-through

    public double progress() {
        return clock.progress();
    }

    public boolean live() {
        return clock.live();
    }

    public boolean preEvent() {
        return clock.preEvent();
    }

    public boolean finished() {
        return clock.finished();
    }

    public Duration remaining() {
        return clock.remaining();
    }

    /**
     * Time left, as hours, minutes and seconds.
     *
     * <p>Not {@code clock.remainingShort()}, which is StoneLib's two-unit compact form: past an
     * hour that drops the seconds, so the sidebar sits on "56h 20m" for a full minute at a time
     * and reads as frozen rather than as counting down.
     */
    public String remainingShort() {
        return Durations.full(clock.remaining());
    }

    public boolean simulating() {
        return clock.simulating();
    }

    /** Forces progress for this session only. Never persisted. */
    public void simulate(Double fraction) {
        clock.simulate(fraction);
    }

    // ----------------------------------------------------------- phase gates

    public double deathPenaltyStartsAt() {
        return configs.main().getDouble("points.death_penalty.starts_at_progress", 0.333);
    }

    /** Deaths cost points once the grace period is over. */
    public boolean deathPenaltyActive() {
        return live() && clock.atProgress(deathPenaltyStartsAt());
    }

    public double lateShopOpensAt() {
        return configs.shop().getDouble("frontier.opens_at_progress", 0.833);
    }

    /**
     * Whether the late-game "frontier" shop category is open.
     *
     * <p>It sells expensive, limited-stock gear, and on purpose nothing that targets another
     * player: spending a hoarded balance on griefing someone would fight the premise of an event
     * where everybody is filling one shared bar.
     */
    public boolean lateShopOpen() {
        return live() && clock.atProgress(lateShopOpensAt());
    }

    /** How long before the end the countdown starts. Configured in seconds, never under a minute. */
    public Duration countdownBeforeEnd() {
        return Duration.ofSeconds(Math.max(60,
                configs.main().getLong("endgame.countdown_before_end_seconds", 3600)));
    }

    /** How long before the end the border starts closing in. */
    public Duration collapseBeforeEnd() {
        return Duration.ofSeconds(Math.max(60,
                configs.border().getLong("endgame.collapse_before_end_seconds", 3600)));
    }

    public boolean inCountdown() {
        return clock.withinOfEnd(countdownBeforeEnd());
    }

    public boolean inCollapse() {
        return clock.withinOfEnd(collapseBeforeEnd());
    }

    public boolean inEndgame() {
        return inCountdown() || inCollapse();
    }

    public EventPhase phase() {
        if (preEvent()) {
            return EventPhase.PRE_EVENT;
        }
        if (finished()) {
            return EventPhase.CLOSED;
        }
        if (inEndgame()) {
            return EventPhase.ENDGAME;
        }
        if (lateShopOpen()) {
            return EventPhase.LATE;
        }
        return deathPenaltyActive() ? EventPhase.MAIN : EventPhase.OPENING;
    }

    /** Multiplier on configured world-event intervals, so a long run is not relentless. */
    public double intervalScale() {
        if (!configs.events().getBoolean("interval_scales_with_duration", true)) {
            return 1.0;
        }
        return clock.intervalScale();
    }

    // --------------------------------------------------------- next boundary

    /** Human-readable description of the next phase change, for {@code /chunkbound schedule}. */
    public String nextBoundary() {
        if (preEvent()) {
            return "event opens in "
                    + Durations.full(Duration.between(Instant.now(), clock.start()));
        }
        if (finished()) {
            return "none - the event is closed";
        }
        double progress = progress();
        double penaltyAt = deathPenaltyStartsAt();
        double lateShopAt = lateShopOpensAt();

        // "p" in the staff output is progress through the event, from 0 to 1.
        if (progress < penaltyAt) {
            return "death penalty arms at p=" + threeDecimals(penaltyAt)
                    + " (" + Durations.full(clock.untilProgress(penaltyAt)) + ")";
        }
        if (progress < lateShopAt) {
            return "frontier shop opens at p=" + threeDecimals(lateShopAt)
                    + " (" + Durations.full(clock.untilProgress(lateShopAt)) + ")";
        }
        if (!inEndgame()) {
            Duration until = remaining().minus(countdownBeforeEnd());
            return "final countdown and border collapse begin in " + Durations.full(until);
        }
        return "event ends in " + remainingShort();
    }

    private static String threeDecimals(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
