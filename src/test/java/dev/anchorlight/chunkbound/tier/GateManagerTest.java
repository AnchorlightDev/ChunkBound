package dev.anchorlight.chunkbound.tier;

import dev.anchorlight.chunkbound.border.BorderManager;
import dev.anchorlight.chunkbound.boss.BossManager;
import dev.anchorlight.chunkbound.challenge.ChallengeManager;
import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.contribute.ContributionManager;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.world.StructureGuarantee;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The two-stage pipeline.
 *
 * <p>The thing being pinned down here is the <em>ordering</em>: stage one fills, stage two fires,
 * and only then does the border move. Every one of these tests would still pass if the border
 * moved at the wrong moment, so each one that cares asserts on {@code border.enqueue} directly.
 */
class GateManagerTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private GateManager gates;
    private ContributionManager contributions;
    private TierLadder ladder;

    private BorderManager border;
    private BossManager bosses;
    private ChallengeManager challenges;
    private EventSchedule schedule;
    private dev.anchorlight.chunkbound.shop.ShopService shop;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);

        // The walk-on to the next tier is scheduled behind the expansion animation
        // (expansion_seconds * 20 + 40 ticks). Shortened so the tests do not have to tick
        // through a real 45-second glide.
        harness.borderConfig.set("expansion_seconds", 1);
        harness.borderConfig.set("gate.boss_delay_seconds", 1);

        // Three tiers, one of each stage-two variant, so the whole rotation is covered.
        harness.tiersConfig.set("tiers", List.of(
                Map.of("id", "boss_tier", "diameter", 48, "stage_two", "BOSS",
                        "boss", "chunk_warden",
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 100))),
                Map.of("id", "challenge_tier", "diameter", 80, "stage_two", "CHALLENGE",
                        "challenge", "all_in_iron",
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 100))),
                Map.of("id", "shard_tier", "diameter", 128, "stage_two", "SHARD",
                        "shards", 2,
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 100)))));

        ladder = new TierLadder(harness.configs, harness.plugin.getLogger());
        ladder.reload();

        border = mock(BorderManager.class);
        bosses = mock(BossManager.class);
        challenges = mock(ChallengeManager.class);
        schedule = mock(EventSchedule.class);
        StructureGuarantee structures = mock(StructureGuarantee.class);
        PointsManager points = mock(PointsManager.class);
        shop = mock(dev.anchorlight.chunkbound.shop.ShopService.class);

        when(schedule.live()).thenReturn(true);
        when(challenges.startGateChallenge(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(true);
        when(challenges.displayName(anyString())).thenReturn("Challenge");

        contributions = new ContributionManager(harness.plugin, harness.stateStore);
        contributions.load();
        gates = new GateManager(harness.plugin, harness.stateStore);

        when(harness.plugin.ladder()).thenReturn(ladder);
        when(harness.plugin.contributions()).thenReturn(contributions);
        when(harness.plugin.gates()).thenReturn(gates);
        when(harness.plugin.border()).thenReturn(border);
        when(harness.plugin.bosses()).thenReturn(bosses);
        when(harness.plugin.challenges()).thenReturn(challenges);
        when(harness.plugin.schedule()).thenReturn(schedule);
        when(harness.plugin.structures()).thenReturn(structures);
        when(harness.plugin.points()).thenReturn(points);
        // The gate announces what each tier unlocked in the shop, so the shop is a collaborator
        // of the tier pipeline now and has to be present for it to walk.
        when(harness.plugin.shop()).thenReturn(shop);

        gates.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Fills stage one of whatever tier is currently taking contributions. */
    private void fillStageOne() {
        contributions.contribute(UUID.randomUUID(), Material.COBBLESTONE,
                contributions.required());
        gates.onStageOneComplete();
    }

    /**
     * Drives a tier to its stage two and stops there.
     *
     * <p>Note what this is not: after an earlier tier opens, the next one starts its own stage
     * one. There is no shortcut from "the previous tier opened" to "this tier's stage two is
     * running" - the resource grind happens every single time, which is the whole shape of the
     * event.
     */
    private void reachStageTwo(int index) {
        gates.advance(false);
        assertEquals(index, gates.currentTierIndex(), "expected to be working on tier " + index);
        assertEquals(GateState.FILLING, gates.state(index));
        fillStageOne();
    }

    // -------------------------------------------------------------- the ladder

    @Test
    void theLadderLoadsAllThreeVariantsInDiameterOrder() {
        assertEquals(3, ladder.size());
        assertEquals(StageTwo.BOSS, ladder.at(0).stageTwo());
        assertEquals(StageTwo.CHALLENGE, ladder.at(1).stageTwo());
        assertEquals(StageTwo.SHARD, ladder.at(2).stageTwo());
        assertEquals(2, ladder.at(2).shardCount());
        assertEquals(128, ladder.largestDiameter());
    }

    @Test
    void advanceStartsStageOneOnTheLowestUnopenedTier() {
        gates.advance(false);

        assertEquals(0, gates.currentTierIndex());
        assertEquals(GateState.FILLING, gates.state(0));
        assertEquals(GateState.LOCKED, gates.state(1));
        assertTrue(contributions.active());
        assertEquals(100, contributions.required());
    }

    // ------------------------------------------------------ stage one -> two

    /**
     * The headline invariant. Filling the bar must summon stage two and must NOT move the border.
     */
    @Test
    void fillingStageOneFiresStageTwoWithoutMovingTheBorder() {
        gates.advance(false);
        fillStageOne();

        assertEquals(GateState.BOSS_LIVE, gates.state(0));
        verify(border, never()).enqueue(anyDouble(), anyString());
    }

    @Test
    void stageOneCompletionStopsTakingContributions() {
        gates.advance(false);
        fillStageOne();

        assertFalse(contributions.active(),
                "stage one should stop accepting once stage two has started");
    }

    @Test
    void aBossTierOpensOnlyWhenTheBossDies() {
        gates.advance(false);
        fillStageOne();
        assertEquals(GateState.BOSS_LIVE, gates.state(0));

        gates.onGateBossDefeated(0);

        assertEquals(GateState.OPEN, gates.state(0));
        verify(border).enqueue(48, "boss_tier");
    }

    @Test
    void aChallengeTierOpensOnlyWhenTheChallengeCompletes() {
        openTier(0);
        reachStageTwo(1);
        assertEquals(GateState.CHALLENGE_LIVE, gates.state(1));
        verify(border, never()).enqueue(80, "challenge_tier");

        gates.onGateChallengeComplete(1);

        assertEquals(GateState.OPEN, gates.state(1));
        verify(border).enqueue(80, "challenge_tier");
    }

    @Test
    void aShardTierOpensOnlyWhenEveryShardIsHandedIn() {
        openTier(0);
        openTier(1);
        reachStageTwo(2);
        assertEquals(GateState.SHARD_AWAITED, gates.state(2));

        Player first = server.addPlayer();
        assertTrue(gates.onShardHandedIn(first));
        assertEquals(1, gates.shardsHandedIn());
        assertEquals(GateState.SHARD_AWAITED, gates.state(2),
                "one of two shards must not open the tier");
        verify(border, never()).enqueue(128, "shard_tier");

        assertTrue(gates.onShardHandedIn(server.addPlayer()));
        assertEquals(GateState.OPEN, gates.state(2));
        verify(border).enqueue(128, "shard_tier");
    }

    @Test
    void aShardIsRefusedWhenNoTierIsWaitingForOne() {
        gates.advance(false);
        assertFalse(gates.onShardHandedIn(server.addPlayer()),
                "a shard must not be consumed while stage one is still filling");
    }

    /** Drives a tier from FILLING all the way to OPEN, whichever variant it uses. */
    private void openTier(int index) {
        reachStageTwo(index);
        resolveStageTwo(index);
    }

    /** Resolves whatever stage two a tier is sitting in, then lets the walk-on task run. */
    private void resolveStageTwo(int index) {
        Tier tier = ladder.at(index);
        switch (tier.stageTwo()) {
            case BOSS -> gates.onGateBossDefeated(index);
            case CHALLENGE -> gates.onGateChallengeComplete(index);
            case SHARD -> {
                for (int i = 0; i < tier.shardCount(); i++) {
                    gates.onShardHandedIn(server.addPlayer());
                }
            }
        }
        // openTier schedules the next advance behind the expansion animation.
        server.getScheduler().performTicks(200L);
    }

    @Test
    void openingATierWalksOnToTheNextOne() {
        openTier(0);

        assertEquals(GateState.OPEN, gates.state(0));
        assertEquals(1, gates.currentTierIndex());
        assertEquals(1, gates.openedTierCount());
    }

    @Test
    void theWholeLadderCanBeWalkedEndToEnd() {
        openTier(0);
        openTier(1);
        openTier(2);

        assertEquals(3, gates.openedTierCount());
        assertEquals(-1, gates.currentTierIndex(), "a finished ladder reports no current tier");
        verify(border).enqueue(48, "boss_tier");
        verify(border).enqueue(80, "challenge_tier");
        verify(border).enqueue(128, "shard_tier");
    }

    // ------------------------------------------------------- the shard valve

    @Test
    void theShardValveTripsOnlyAfterTheConfiguredWait() {
        harness.tiersConfig.set("shard_valve.after_seconds", 60);
        openTier(0);
        openTier(1);
        reachStageTwo(2);
        assertEquals(GateState.SHARD_AWAITED, gates.state(2));

        gates.checkShardValve();
        assertFalse(gates.shardValveTripped(), "the valve must not trip immediately");

        // The wait is floored at 60s in code, deliberately - a zero-second valve would trip on the
        // first check and make shards meaningless. So the elapsed time is moved instead of the
        // threshold, which is also a truer test: the wait is measured from a PERSISTED timestamp,
        // so this is exactly a shard tier left overnight across a restart.
        GateManager waited = gateAwaitingShardSince(System.currentTimeMillis() - 120_000L);
        waited.checkShardValve();

        assertTrue(waited.shardValveTripped());
    }

    @Test
    void theValveDoesNotTripWhenNoShardIsAwaited() {
        gates.advance(false);
        GateManager waited = gateAwaitingShardSince(System.currentTimeMillis() - 120_000L);

        waited.checkShardValve();

        assertFalse(waited.shardValveTripped(),
                "nothing is waiting on a shard, so there is nothing to loosen");
    }

    @Test
    void theValveResetsOnceTheShardTierOpens() {
        harness.tiersConfig.set("shard_valve.after_seconds", 60);
        openTier(0);
        openTier(1);
        reachStageTwo(2);

        GateManager waited = gateAwaitingShardSince(System.currentTimeMillis() - 120_000L);
        waited.checkShardValve();
        assertTrue(waited.shardValveTripped());

        waited.onShardHandedIn(server.addPlayer());
        waited.onShardHandedIn(server.addPlayer());

        assertFalse(waited.shardValveTripped());
        assertEquals(GateState.OPEN, waited.state(2));
    }

    /**
     * A gate reloaded from state whose shard wait began at {@code millis}.
     *
     * <p>Back-dating the persisted timestamp rather than exposing a setter: the valve is supposed
     * to be driven by the clock and by what was written to disk, and a test hook into the
     * production class would prove something weaker than this does.
     */
    private GateManager gateAwaitingShardSince(long millis) {
        var store = harness.reopenState();
        store.set("stage_two.shard_awaited_since", millis);
        store.save();

        GateManager reloaded = new GateManager(harness.plugin, store);
        when(harness.plugin.gates()).thenReturn(reloaded);
        reloaded.load();
        return reloaded;
    }

    // ---------------------------------------------------------- persistence

    @Test
    void gateStateSurvivesARestartMidStageTwo() {
        gates.advance(false);
        fillStageOne();
        assertEquals(GateState.BOSS_LIVE, gates.state(0));

        // --- restart ---
        GateManager reloaded = new GateManager(harness.plugin, harness.reopenState());
        when(harness.plugin.gates()).thenReturn(reloaded);
        reloaded.load();

        assertEquals(GateState.BOSS_LIVE, reloaded.state(0));
        assertEquals(0, reloaded.stageTwoTierIndex());
        assertTrue(reloaded.stageTwoLive());
    }

    @Test
    void openedTiersSurviveARestart() {
        openTier(0);
        openTier(1);

        GateManager reloaded = new GateManager(harness.plugin, harness.reopenState());
        when(harness.plugin.gates()).thenReturn(reloaded);
        reloaded.load();

        assertEquals(2, reloaded.openedTierCount());
        assertEquals(GateState.OPEN, reloaded.state(0));
        assertEquals(GateState.OPEN, reloaded.state(1));
        assertEquals(2, reloaded.currentTierIndex());
    }

    @Test
    void partialShardProgressSurvivesARestart() {
        openTier(0);
        openTier(1);
        reachStageTwo(2);
        gates.onShardHandedIn(server.addPlayer());
        assertEquals(1, gates.shardsHandedIn());

        GateManager reloaded = new GateManager(harness.plugin, harness.reopenState());
        when(harness.plugin.gates()).thenReturn(reloaded);
        reloaded.load();

        assertEquals(1, reloaded.shardsHandedIn(),
                "a handed-in shard must not need handing in twice");
        assertEquals(GateState.SHARD_AWAITED, reloaded.state(2));
    }

    /**
     * A restart during a gate challenge loses the in-memory binding from that challenge back to
     * its tier. Without re-adoption the challenge would complete, pay out, and tell nobody.
     */
    @Test
    void aRestartReAdoptsARunningGateChallenge() {
        openTier(0);
        reachStageTwo(1);
        assertEquals(GateState.CHALLENGE_LIVE, gates.state(1));

        GateManager reloaded = new GateManager(harness.plugin, harness.reopenState());
        when(harness.plugin.gates()).thenReturn(reloaded);
        reloaded.load();
        reloaded.advance(true);

        verify(challenges).adoptGateChallenge("all_in_iron", 1);
    }

    // ------------------------------------------------------------ overrides

    @Test
    void forceOpenOpensATierOutright() {
        gates.advance(false);

        assertTrue(gates.forceOpen(0));

        assertEquals(GateState.OPEN, gates.state(0));
        verify(border).enqueue(48, "boss_tier");
    }

    @Test
    void forceOpenRejectsATierThatDoesNotExist() {
        assertFalse(gates.forceOpen(99));
        assertFalse(gates.forceOpen(-1));
    }

    @Test
    void resetPutsTheLadderBackToTheBottom() {
        openTier(0);
        assertEquals(1, gates.openedTierCount());

        gates.reset();

        assertEquals(0, gates.openedTierCount());
        assertEquals(0, gates.currentTierIndex());
        assertEquals(GateState.FILLING, gates.state(0));
    }

    // --------------------------------------------------------- misconfigured

    @Test
    void aTierWhoseStageTwoNamesNothingOpensRatherThanStranding() {
        harness.tiersConfig.set("tiers", List.of(
                Map.of("id", "broken", "diameter", 48, "stage_two", "BOSS",
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 10)))));
        ladder.reload();

        gates.advance(false);
        fillStageOne();

        // Opened on stage one alone, loudly logged, rather than sitting in BOSS_LIVE forever.
        assertEquals(GateState.OPEN, gates.state(0));
        verify(border).enqueue(48, "broken");
    }

    @Test
    void aChallengeThatDoesNotExistOpensRatherThanStranding() {
        when(challenges.startGateChallenge(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(false);
        openTier(0);
        reachStageTwo(1);

        assertEquals(GateState.OPEN, gates.state(1));
        verify(border).enqueue(80, "challenge_tier");
    }

    // ------------------------------------------------------------- overrides

    @Test
    void forcingAnotherTierLeavesALiveGateBossInCharge() {
        gates.advance(false);
        fillStageOne();
        assertEquals(GateState.BOSS_LIVE, gates.state(0));

        gates.forceOpen(2);

        assertEquals(GateState.OPEN, gates.state(2));
        assertEquals(GateState.BOSS_LIVE, gates.state(0),
                "opening tier 2 must not forget the fight that gates tier 0");
    }

    @Test
    void openingATierReleasesItsGateChallenge() {
        openTier(0);
        reachStageTwo(1);

        gates.forceOpen(1);

        verify(challenges).releaseGateChallenge(1);
    }

    /** Every material sits in a dimension nobody has reached, so no contribution can fill it. */
    @Test
    void aTierWithNothingReachableToAskForGoesStraightToStageTwo() {
        harness.tiersConfig.set("tiers", List.of(
                Map.of("id", "unreachable", "diameter", 48, "stage_two", "SHARD", "shards", 1,
                        "requirement", Map.of("nether", Map.of("NETHERRACK", 10)))));
        ladder.reload();

        gates.advance(false);

        assertEquals(GateState.SHARD_AWAITED, gates.state(0));
    }

    @Test
    void aRestartDuringTheCollapseDoesNotWidenTheBorder() {
        when(schedule.inCollapse()).thenReturn(true);

        gates.fastForward();

        verify(border).restoreForOpenedTiers(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(false));
    }
}
