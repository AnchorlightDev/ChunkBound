package dev.anchorlight.chunkbound.endgame;

import dev.anchorlight.chunkbound.border.BorderManager;
import dev.anchorlight.chunkbound.clock.EventPhase;
import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.GateManager;
import dev.anchorlight.chunkbound.world.PortalDecision;
import dev.anchorlight.chunkbound.worldevent.WorldEventManager;
import dev.anchorlight.stonelib.clock.EventClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The moments the event turns on: opening, the countdown and the close.
 *
 * <p>Opening is the one that matters most. A server that is already running when the event starts
 * gets no startup pass to fall back on, so if this misses the change nothing begins.
 */
class EndgameManagerTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private EventSchedule schedule;
    private GateManager gates;
    private PortalDecision portal;
    private WorldEventManager worldEvents;
    private EndgameManager endgame;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);
        schedule = mock(EventSchedule.class);
        gates = mock(GateManager.class);
        portal = mock(PortalDecision.class);
        worldEvents = mock(WorldEventManager.class);
        EventClock clock = mock(EventClock.class);
        BorderManager border = mock(BorderManager.class);
        PointsManager points = mock(PointsManager.class);
        when(points.sortedBalances()).thenReturn(List.of());
        when(harness.plugin.schedule()).thenReturn(schedule);
        when(harness.plugin.clock()).thenReturn(clock);
        when(harness.plugin.gates()).thenReturn(gates);
        when(harness.plugin.portal()).thenReturn(portal);
        when(harness.plugin.worldEvents()).thenReturn(worldEvents);
        when(harness.plugin.border()).thenReturn(border);
        when(harness.plugin.points()).thenReturn(points);
        when(schedule.remaining()).thenReturn(Duration.ofHours(10));
        when(schedule.remainingShort()).thenReturn("soon");
        when(schedule.phase()).thenReturn(EventPhase.PRE_EVENT);
        endgame = new EndgameManager(harness.plugin);
        endgame.start();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void tickIn(EventPhase phase) {
        when(schedule.phase()).thenReturn(phase);
        server.getScheduler().performTicks(40);
    }

    @Test
    void openingWhileRunningStartsTheLadderAndDecidesTheEndRoute() {
        tickIn(EventPhase.OPENING);

        verify(gates).advance(false);
        verify(portal).decideIfNeeded();
    }

    @Test
    void openingStraightIntoALaterPhaseStillStartsTheLadder() {
        tickIn(EventPhase.MAIN);

        verify(gates).advance(false);
        verify(portal).decideIfNeeded();
    }

    @Test
    void movingBetweenLivePhasesDoesNotStartItAgain() {
        tickIn(EventPhase.OPENING);
        tickIn(EventPhase.MAIN);

        verify(gates, times(1)).advance(anyBoolean());
    }

    /** Staff bring the start forward and reload: the reload must not swallow the change. */
    @Test
    void aReloadThatOpensTheEventStillStartsTheLadder() {
        when(schedule.phase()).thenReturn(EventPhase.OPENING);
        endgame.resetLatches();
        server.getScheduler().performTicks(40);

        verify(gates).advance(false);
    }

    @Test
    void closingStopsWhateverWorldEventIsRunning() {
        tickIn(EventPhase.OPENING);
        verify(worldEvents, never()).stopActive();

        tickIn(EventPhase.CLOSED);

        verify(worldEvents).stopActive();
    }

    @Test
    void aRestartLateInTheCountdownAnnouncesOnceNotOncePerMark() {
        when(schedule.inCountdown()).thenReturn(true);
        when(schedule.remaining()).thenReturn(Duration.ofSeconds(250));

        server.getScheduler().performTicks(400);
        verify(harness.messages, times(1))
                .sendNamed(any(), eq("endgame.countdown"), any(Object[].class));

        when(schedule.remaining()).thenReturn(Duration.ofSeconds(55));
        server.getScheduler().performTicks(400);
        verify(harness.messages, times(2))
                .sendNamed(any(), eq("endgame.countdown"), any(Object[].class));
    }
}
