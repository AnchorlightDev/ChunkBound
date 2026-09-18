package dev.anchorlight.chunkbound.clock;

/**
 * Named stretches of the event, derived entirely from the clock.
 *
 * <p>Nothing here is persisted and nothing counts days: a phase is a function of normalised
 * progress and of the distance to the end, so the same code covers a one-hour test event and a
 * three-week run.
 *
 * <p>These names live in ChunkBound rather than in StoneLib on purpose. The thresholds encode this
 * event's difficulty curve, and a shared library that shipped them would be shipping an opinion
 * about how every event should be paced.
 */
public enum EventPhase {

    /** Before the start. The border is held at tier 0 and nothing else runs. */
    PRE_EVENT("before the event opens"),

    /** Open, and still inside the death-penalty grace period. */
    OPENING("opening, deaths are free"),

    /** The long middle. Death costs points, and the tier ladder is the whole game. */
    MAIN("under way"),

    /** Late game: the frontier shop is open and the last tiers are in reach. */
    LATE("late game, the frontier shop is open"),

    /** The final stretch: announced countdown, and a contracting border. */
    ENDGAME("final hour"),

    /** Past the end. Event systems refuse to run. */
    CLOSED("closed");

    private final String description;

    EventPhase(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    /** True once the event is open and not yet closed. */
    public boolean live() {
        return this != PRE_EVENT && this != CLOSED;
    }
}
