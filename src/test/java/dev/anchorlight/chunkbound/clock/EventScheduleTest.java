package dev.anchorlight.chunkbound.clock;

import dev.anchorlight.chunkbound.config.ConfigManager;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The clock and this event's phase boundaries.
 *
 * <p>Acceptance test 3 lives here: driving {@code simulate} across the full range must produce
 * sensible, ordered phases and must never throw. That is worth automating rather than clicking
 * through, because the whole point of the simulate hook is that staff use it under time pressure.
 */
class EventScheduleTest {

    private final Logger logger = Logger.getLogger("EventScheduleTest");

    private YamlConfiguration main;
    private YamlConfiguration border;
    private YamlConfiguration shop;
    private YamlConfiguration events;
    private EventSchedule schedule;

    @BeforeEach
    void setUp() {
        logger.setLevel(Level.OFF);
        main = new YamlConfiguration();
        border = new YamlConfiguration();
        shop = new YamlConfiguration();
        events = new YamlConfiguration();

        ConfigManager configs = mock(ConfigManager.class);
        when(configs.main()).thenReturn(main);
        when(configs.border()).thenReturn(border);
        when(configs.shop()).thenReturn(shop);
        when(configs.events()).thenReturn(events);

        // A window that is currently open, centred on now.
        main.set("schedule.start", Instant.now().minus(Duration.ofHours(12)).toString());
        main.set("schedule.end", Instant.now().plus(Duration.ofHours(12)).toString());
        main.set("schedule.timezone", "UTC");

        schedule = new EventSchedule(configs, logger);
    }

    // ---------------------------------------------------------------- basics

    @Test
    void aValidWindowParsesAndTheEventIsLive() {
        assertTrue(schedule.clock().scheduleValid());
        assertTrue(schedule.live());
        assertFalse(schedule.preEvent());
        assertFalse(schedule.finished());
        assertEquals(0.5, schedule.progress(), 0.02);
    }

    @Test
    void anUnreadableWindowIsFlaggedRatherThanTrusted() {
        ConfigManager configs = mock(ConfigManager.class);
        YamlConfiguration broken = new YamlConfiguration();
        broken.set("schedule.start", "not a timestamp");
        broken.set("schedule.end", "also not a timestamp");
        when(configs.main()).thenReturn(broken);
        when(configs.border()).thenReturn(border);
        when(configs.shop()).thenReturn(shop);
        when(configs.events()).thenReturn(events);

        EventSchedule invented = new EventSchedule(configs, logger);

        assertFalse(invented.clock().scheduleValid(),
                "an invented window must announce itself as invented");
    }

    // --------------------------------------------------------------- phases

    @Test
    void phasesArriveInOrderAcrossTheWholeRun() {
        main.set("points.death_penalty.starts_at_progress", 0.333);
        shop.set("frontier.opens_at_progress", 0.833);

        assertEquals(EventPhase.OPENING, phaseAt(0.0));
        assertEquals(EventPhase.OPENING, phaseAt(0.2));
        assertEquals(EventPhase.MAIN, phaseAt(0.333));
        assertEquals(EventPhase.MAIN, phaseAt(0.5));
        assertEquals(EventPhase.LATE, phaseAt(0.833));
        assertEquals(EventPhase.LATE, phaseAt(0.9));
    }

    private EventPhase phaseAt(double progress) {
        schedule.simulate(progress);
        return schedule.phase();
    }

    @Test
    void theDeathPenaltyArmsExactlyAtItsThreshold() {
        main.set("points.death_penalty.starts_at_progress", 0.333);

        schedule.simulate(0.332);
        assertFalse(schedule.deathPenaltyActive());

        schedule.simulate(0.333);
        assertTrue(schedule.deathPenaltyActive());
    }

    @Test
    void theFrontierShopOpensExactlyAtItsThreshold() {
        shop.set("frontier.opens_at_progress", 0.833);

        schedule.simulate(0.832);
        assertFalse(schedule.lateShopOpen());

        schedule.simulate(0.833);
        assertTrue(schedule.lateShopOpen());
    }

    /**
     * The endgame is a DURATION before the end, not a fraction, so it stays one hour however long
     * the event runs. Simulating near the end has to reach it, or the countdown and the collapse
     * cannot be rehearsed at all.
     */
    @Test
    void theEndgameIsReachableBySimulatingNearTheEnd() {
        main.set("endgame.countdown_before_end_seconds", 3600);
        border.set("endgame.collapse_before_end_seconds", 3600);

        schedule.simulate(0.5);
        assertFalse(schedule.inEndgame());

        // 24-hour window, so the last hour is p >= ~0.958.
        schedule.simulate(0.99);
        assertTrue(schedule.inCountdown());
        assertTrue(schedule.inCollapse());
        assertEquals(EventPhase.ENDGAME, schedule.phase());
    }

    // --------------------------------------------------- acceptance test 3

    /**
     * Sweeps the whole simulate range. Nothing may throw, every phase must be one of the live
     * ones, and remaining time must fall monotonically.
     */
    @Test
    void simulatingAcrossTheFullRangeIsOrderlyAndNeverThrows() {
        main.set("points.death_penalty.starts_at_progress", 0.333);
        shop.set("frontier.opens_at_progress", 0.833);

        Set<EventPhase> seen = EnumSet.noneOf(EventPhase.class);
        List<Long> remaining = new ArrayList<>();

        for (int step = 0; step <= 100; step++) {
            double p = step / 100.0;
            schedule.simulate(p);

            EventPhase phase = schedule.phase();
            assertNotNull(phase);
            assertTrue(phase.live(),
                    "a simulated run is always inside the window, but p=" + p + " gave " + phase);

            // Everything staff would read while simulating.
            assertNotNull(schedule.nextBoundary());
            assertNotNull(schedule.remainingShort());
            assertNotNull(schedule.clock().progressLabel());
            assertTrue(schedule.intervalScale() >= 1.0);

            seen.add(phase);
            remaining.add(schedule.remaining().toSeconds());
        }

        assertTrue(seen.contains(EventPhase.OPENING));
        assertTrue(seen.contains(EventPhase.MAIN));
        assertTrue(seen.contains(EventPhase.LATE));
        assertTrue(seen.contains(EventPhase.ENDGAME));

        for (int i = 1; i < remaining.size(); i++) {
            assertTrue(remaining.get(i) <= remaining.get(i - 1),
                    "time left went UP between steps " + (i - 1) + " and " + i);
        }
    }

    @Test
    void simulationNeverActuallyEndsTheEvent() {
        schedule.simulate(1.0);

        assertFalse(schedule.finished(),
                "a simulation may rehearse the ending but must not end the event");
        assertTrue(schedule.live());
    }

    @Test
    void clearingTheSimulationReturnsToTheRealClock() {
        schedule.simulate(0.9);
        assertTrue(schedule.simulating());

        schedule.simulate(null);

        assertFalse(schedule.simulating());
        assertEquals(0.5, schedule.progress(), 0.02);
    }

    @Test
    void reloadingClearsAnActiveSimulation() {
        schedule.simulate(0.9);
        assertTrue(schedule.simulating());

        schedule.reload();

        assertFalse(schedule.simulating(),
                "a forced progress value exists to be forgotten");
    }

    // ------------------------------------------------------- interval scale

    @Test
    void intervalsStretchForALongRunAndNeverShrinkForAShortOne() {
        main.set("schedule.start", Instant.now().toString());
        main.set("schedule.end", Instant.now().plus(Duration.ofDays(21)).toString());
        schedule.reload();
        assertEquals(7.0, schedule.intervalScale(), 0.05);

        main.set("schedule.end", Instant.now().plus(Duration.ofHours(6)).toString());
        schedule.reload();
        assertEquals(1.0, schedule.intervalScale(), 0.001);
    }

    @Test
    void intervalScalingCanBeTurnedOff() {
        events.set("interval_scales_with_duration", false);
        main.set("schedule.start", Instant.now().toString());
        main.set("schedule.end", Instant.now().plus(Duration.ofDays(21)).toString());
        schedule.reload();

        assertEquals(1.0, schedule.intervalScale(), 0.001);
    }
}
