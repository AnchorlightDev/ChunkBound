package dev.anchorlight.chunkbound.challenge;

import dev.anchorlight.chunkbound.challenge.ChallengeDefs.ServerGoal;
import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.DimensionState;
import dev.anchorlight.chunkbound.tier.GateManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Community goals, and the lifecycle of a challenge used as a tier's stage two.
 *
 * <p>The gate-challenge half is the part that can strand a border: a goal that was already
 * complete, a binding lost in a restart, or a notification that fires twice are all ways for the
 * ladder to stop moving with nothing in the log to say why.
 */
class ChallengeManagerTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private ChallengeManager challenges;
    private GateManager gates;
    private PointsManager points;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);

        gates = mock(GateManager.class);
        points = mock(PointsManager.class);
        EventSchedule schedule = mock(EventSchedule.class);
        when(schedule.live()).thenReturn(true);

        when(harness.plugin.gates()).thenReturn(gates);
        when(harness.plugin.points()).thenReturn(points);
        when(harness.plugin.schedule()).thenReturn(schedule);
        when(harness.plugin.dimensions()).thenReturn(mock(DimensionState.class));

        // Shared goals pause below a population floor; one mock player is enough once it is 1.
        harness.challengesConfig.set("min_players_for_server_goals", 1);
        harness.challengesConfig.set("min_players_for_state_goals", 1);

        harness.challengesConfig.set("server_wide.builders.name", "Builders");
        harness.challengesConfig.set("server_wide.builders.type", "BLOCKS_PLACED");
        harness.challengesConfig.set("server_wide.builders.target", 100);
        harness.challengesConfig.set("server_wide.builders.contributor_pool", 100);
        harness.challengesConfig.set("server_wide.builders.flat_bonus", 0);

        harness.challengesConfig.set("server_wide.scaled.name", "Scaled");
        harness.challengesConfig.set("server_wide.scaled.type", "MANUAL");
        harness.challengesConfig.set("server_wide.scaled.target", 100);
        harness.challengesConfig.set("server_wide.scaled.scaling", "PER_PLAYER");
        harness.challengesConfig.set("server_wide.scaled.target_per_player", 10);
        harness.challengesConfig.set("server_wide.scaled.target_min", 10);
        harness.challengesConfig.set("server_wide.scaled.target_max", 500);

        harness.challengesConfig.set("server_wide.iron.name", "Everyone in Iron");
        harness.challengesConfig.set("server_wide.iron.type", "ALL_WEARING_IRON");
        harness.challengesConfig.set("server_wide.iron.target", 1);

        harness.challengesConfig.set("timed.sprint.name", "Sprint");
        harness.challengesConfig.set("timed.sprint.type", "MOB_KILLS");
        harness.challengesConfig.set("timed.sprint.duration_seconds", 60);
        harness.challengesConfig.set("timed.sprint.target", 10);

        challenges = new ChallengeManager(harness.plugin, harness.stateStore);
        when(harness.plugin.challenges()).thenReturn(challenges);
        challenges.reload();
        challenges.loadProgress();

        server.addPlayer();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    // ------------------------------------------------------------- loading

    @Test
    void definitionsLoadFromConfig() {
        assertEquals(3, challenges.serverGoals().size());
        assertEquals(1, challenges.timedChallenges().size());
        assertEquals("Builders", challenges.displayName("builders"));
        assertEquals("Sprint", challenges.displayName("sprint"));
    }

    @Test
    void anUnknownIdReadsBackAsItself() {
        assertEquals("nonsense", challenges.displayName("nonsense"));
        assertEquals("", challenges.displayName(null));
    }

    // --------------------------------------------------------------- targets

    @Test
    void aFixedGoalUsesItsConfiguredTarget() {
        assertEquals(100, challenges.effectiveTarget(challenges.goal("builders")));
    }

    @Test
    void aScaledGoalFollowsThePopulation() {
        harness.online = 5;
        assertEquals(50, challenges.effectiveTarget(challenges.goal("scaled")));

        harness.online = 30;
        assertEquals(300, challenges.effectiveTarget(challenges.goal("scaled")));
    }

    /**
     * A shrinking population may lower the bar, but never below what has already been earned -
     * otherwise a goal can be completed by accident, or stranded above a target it can never match.
     */
    @Test
    void aScaledTargetNeverDropsBelowProgressAlreadyMade() {
        harness.online = 30;
        challenges.contribute("scaled", UUID.randomUUID(), 200);
        assertEquals(200, challenges.progress("scaled"));

        harness.online = 1;

        assertEquals(200, challenges.effectiveTarget(challenges.goal("scaled")),
                "work already done must not be invalidated");
    }

    /**
     * "Everyone in iron" is population-relative by construction, so it has to bypass both the
     * configured target and the progress floor. With a configured target of 1, a single player in
     * iron would otherwise satisfy a goal that can gate a border tier.
     */
    @Test
    void theAllWearingIronGoalIgnoresItsConfiguredTarget() {
        server.addPlayer();
        server.addPlayer();

        int target = challenges.effectiveTarget(challenges.goal("iron"));

        assertEquals(3, target, "the target is however many people are online, not 1");
    }

    // ---------------------------------------------------------- contributing

    @Test
    void contributingAdvancesTheGoalAndCreditsThePlayer() {
        UUID player = UUID.randomUUID();

        challenges.contribute("builders", player, 40);

        assertEquals(40, challenges.progress("builders"));
        assertFalse(challenges.isGoalComplete("builders"));
    }

    @Test
    void reachingTheTargetCompletesTheGoal() {
        challenges.contribute("builders", UUID.randomUUID(), 100);

        assertTrue(challenges.isGoalComplete("builders"));
    }

    @Test
    void aCompletedGoalStopsTakingContributions() {
        challenges.contribute("builders", UUID.randomUUID(), 100);
        challenges.contribute("builders", UUID.randomUUID(), 50);

        assertEquals(100, challenges.progress("builders"));
    }

    @Test
    void sharedGoalsPauseBelowThePopulationFloor() {
        harness.challengesConfig.set("min_players_for_server_goals", 5);

        challenges.contribute("builders", UUID.randomUUID(), 40);

        assertEquals(0, challenges.progress("builders"),
                "one person grinding a shared goal alone opens a gate for nobody");
    }

    @Test
    void payoutSplitsThePoolByShare() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        challenges.contribute("builders", alice, 75);
        challenges.contribute("builders", bob, 25);

        verify(points).add(alice, 75);
        verify(points).add(bob, 25);
    }

    // --------------------------------------------------------- gate challenge

    /**
     * A goal completed earlier in the event must not open a tier the instant it is named as that
     * tier's stage two - which is the single most confusing way for a border to move.
     */
    @Test
    void startingAGateChallengeResetsAGoalThatWasAlreadyComplete() {
        challenges.contribute("builders", UUID.randomUUID(), 100);
        assertTrue(challenges.isGoalComplete("builders"));

        assertTrue(challenges.startGateChallenge("builders", 2));

        assertFalse(challenges.isGoalComplete("builders"), "the goal should have been reset");
        assertEquals(0, challenges.progress("builders"));
        verify(gates, never()).onGateChallengeComplete(anyInt());
    }

    @Test
    void completingAGateGoalTellsTheGateItsTier() {
        challenges.startGateChallenge("builders", 2);

        challenges.contribute("builders", UUID.randomUUID(), 100);

        verify(gates).onGateChallengeComplete(2);
    }

    @Test
    void theGateIsToldOnlyOnce() {
        challenges.startGateChallenge("builders", 2);
        challenges.contribute("builders", UUID.randomUUID(), 100);
        challenges.contribute("builders", UUID.randomUUID(), 100);

        verify(gates).onGateChallengeComplete(2);
    }

    @Test
    void anOrdinaryGoalCompletingDoesNotTouchTheGate() {
        challenges.contribute("builders", UUID.randomUUID(), 100);

        verify(gates, never()).onGateChallengeComplete(anyInt());
    }

    @Test
    void anUnknownChallengeIsRefusedSoTheGateCanFallBack() {
        assertFalse(challenges.startGateChallenge("does_not_exist", 1));
        assertFalse(challenges.startGateChallenge(null, 1));
    }

    @Test
    void aTimedChallengeCanBeAGateStageTwo() {
        assertTrue(challenges.startGateChallenge("sprint", 3));

        assertEquals(1, challenges.active().size());
    }

    // ------------------------------------------------------------- restarting

    /**
     * The binding from a challenge back to its tier lives in memory. Without re-adoption the
     * challenge completes after a restart, pays out, and tells nobody - leaving the tier in
     * CHALLENGE_LIVE forever.
     */
    @Test
    void readoptingAGateGoalRestoresTheBindingWithoutResettingProgress() {
        challenges.startGateChallenge("builders", 2);
        challenges.contribute("builders", UUID.randomUUID(), 60);
        // contribute() only marks the store dirty; the write happens on the upkeep tick or at
        // shutdown. Flush it here, as a clean stop would.
        challenges.saveProgress();

        // A restart: definitions reload, progress reloads, the binding does not.
        ChallengeManager reloaded = new ChallengeManager(harness.plugin, harness.reopenState());
        when(harness.plugin.challenges()).thenReturn(reloaded);
        reloaded.reload();
        reloaded.loadProgress();
        assertEquals(60, reloaded.progress("builders"), "progress should survive");

        reloaded.adoptGateChallenge("builders", 2);
        reloaded.contribute("builders", UUID.randomUUID(), 40);

        verify(gates).onGateChallengeComplete(2);
    }

    @Test
    void readoptingARunningTimedChallengeStartsItsWindowAgain() {
        challenges.adoptGateChallenge("sprint", 3);

        assertEquals(1, challenges.active().size(),
                "a timed window dies with the process and has to be restarted");
    }

    @Test
    void readoptingIgnoresANullId() {
        challenges.adoptGateChallenge(null, 1);
        assertEquals(0, challenges.active().size());
    }

    // ------------------------------------------------------------ persistence

    @Test
    void goalProgressAndContributorsSurviveARestart() {
        UUID alice = UUID.randomUUID();
        challenges.contribute("builders", alice, 60);
        challenges.saveProgress();

        ChallengeManager reloaded = new ChallengeManager(harness.plugin, harness.reopenState());
        reloaded.reload();
        reloaded.loadProgress();

        assertEquals(60, reloaded.progress("builders"));
        assertFalse(reloaded.isGoalComplete("builders"));
    }

    @Test
    void aCompletedGoalStaysCompletedAcrossARestart() {
        challenges.contribute("builders", UUID.randomUUID(), 100);
        challenges.saveProgress();

        ChallengeManager reloaded = new ChallengeManager(harness.plugin, harness.reopenState());
        reloaded.reload();
        reloaded.loadProgress();

        assertTrue(reloaded.isGoalComplete("builders"));
    }

    @Test
    void resetWipesEverything() {
        challenges.contribute("builders", UUID.randomUUID(), 100);

        challenges.reset();

        assertFalse(challenges.isGoalComplete("builders"));
        assertEquals(0, challenges.progress("builders"));
    }

    // ------------------------------------------------------------------ misc

    @Test
    void forcingAGoalCompletesIt() {
        challenges.forceComplete("builders");

        assertTrue(challenges.isGoalComplete("builders"));
    }

    @Test
    void forcingAnUnknownGoalDoesNotThrow() {
        challenges.forceComplete("nonsense");
        challenges.forceComplete(null);
    }

    @Test
    void fullIronNeedsAllFourPieces() {
        var player = server.addPlayer();
        assertFalse(ChallengeManager.fullIron(player));

        player.getInventory().setHelmet(new org.bukkit.inventory.ItemStack(
                org.bukkit.Material.IRON_HELMET));
        player.getInventory().setChestplate(new org.bukkit.inventory.ItemStack(
                org.bukkit.Material.IRON_CHESTPLATE));
        player.getInventory().setLeggings(new org.bukkit.inventory.ItemStack(
                org.bukkit.Material.IRON_LEGGINGS));
        assertFalse(ChallengeManager.fullIron(player), "three pieces is not a full set");

        player.getInventory().setBoots(new org.bukkit.inventory.ItemStack(
                org.bukkit.Material.IRON_BOOTS));
        assertTrue(ChallengeManager.fullIron(player));
    }

    // --------------------------------------------- gate challenges that no longer gate

    /** Ends the sprint in failure without waiting out its window, which is wall-clock. */
    private void failSprint() {
        var sprint = challenges.active().iterator().next().definition();
        try {
            var finish = ChallengeManager.class.getDeclaredMethod(
                    "finishTimed", sprint.getClass(), boolean.class);
            finish.setAccessible(true);
            finish.invoke(challenges, sprint, false);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    private boolean sprinting() {
        return challenges.active().stream()
                .anyMatch(running -> running.definition().id().equals("sprint"));
    }

    /**
     * Moves the running challenge's deadline into the past, then runs its timer step by hand:
     * MockBukkit cannot shut down cleanly after a repeating task cancels itself.
     */
    private void runOutTheClock() throws ReflectiveOperationException {
        var end = ChallengeManager.ActiveTimed.class.getDeclaredField("endMillis");
        end.setAccessible(true);
        var running = challenges.active().iterator().next();
        end.set(running, System.currentTimeMillis() - 1000);
        var tick = ChallengeManager.class.getDeclaredMethod(
                "tickTimed", ChallengeManager.ActiveTimed.class);
        tick.setAccessible(true);
        tick.invoke(challenges, running);
    }

    @Test
    void runningOutOfTimeShortOfTheTargetDoesNotOpenTheTier() throws ReflectiveOperationException {
        challenges.startGateChallenge("sprint", 1);
        challenges.progressTimed(ChallengeDefs.TimedType.MOB_KILLS,
                server.getPlayer(0), 1);

        runOutTheClock();

        assertFalse(sprinting(), "the window is over");
        verify(gates, never()).onGateChallengeComplete(anyInt());
        verify(points, never()).add(any(), anyInt());

        server.getScheduler().performTicks(20L * 60);
        assertTrue(sprinting(), "the gate gives everyone another go");
    }

    @Test
    void reachingTheTimedTargetOpensTheTier() {
        challenges.startGateChallenge("sprint", 1);

        challenges.progressTimed(ChallengeDefs.TimedType.MOB_KILLS,
                server.getPlayer(0), 10);

        verify(gates).onGateChallengeComplete(1);
    }

    @Test
    void aFailedGateChallengeRestarts() {
        challenges.startGateChallenge("sprint", 1);

        failSprint();
        assertFalse(sprinting());
        server.getScheduler().performTicks(20L * 60);

        assertTrue(sprinting(), "the only way past a gate is through it");
    }

    @Test
    void aFailedGateChallengeStaysStoppedOnceItsTierIsOpen() {
        challenges.startGateChallenge("sprint", 1);

        failSprint();
        challenges.releaseGateChallenge(1);
        server.getScheduler().performTicks(20L * 60);

        assertFalse(sprinting());
    }

    @Test
    void resettingStopsATimedChallengeThatIsRunning() {
        challenges.startTimed("sprint");
        assertTrue(sprinting());

        challenges.reset();

        assertFalse(sprinting());
    }

    // -------------------------------------------------------- the border race

    private org.mockbukkit.mockbukkit.entity.PlayerMock startBorderRace() {
        var world = server.addSimpleWorld("race");
        world.getWorldBorder().setCenter(0, 0);
        var border = mock(dev.anchorlight.chunkbound.border.BorderManager.class);
        when(border.currentDiameter()).thenReturn(100.0);
        when(harness.plugin.border()).thenReturn(border);
        when(harness.plugin.overworld()).thenReturn(world);
        harness.challengesConfig.set("timed.race.name", "Race");
        harness.challengesConfig.set("timed.race.type", "FIRST_TO_BORDER_EDGE");
        harness.challengesConfig.set("timed.race.duration_seconds", 60);
        challenges.reload();
        var runner = server.addPlayer();
        runner.setLocation(new org.bukkit.Location(world, 0, 64, 0));
        challenges.startTimed("race");
        return runner;
    }

    @Test
    void standingInTheMiddleDoesNotWinTheBorderRace() {
        startBorderRace();

        server.getScheduler().performTicks(40);

        assertEquals(1, challenges.active().size(), "height above y=0 counted as distance");
    }

    @Test
    void reachingAnyWallWinsTheBorderRace() {
        var runner = startBorderRace();
        runner.setLocation(new org.bukkit.Location(runner.getWorld(), 0, 64, -47));

        server.getScheduler().performTicks(40);

        assertEquals(0, challenges.active().size());
    }
}
