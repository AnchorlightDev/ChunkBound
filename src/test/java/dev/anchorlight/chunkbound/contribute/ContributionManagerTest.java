package dev.anchorlight.chunkbound.contribute;

import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.Dimension;
import dev.anchorlight.chunkbound.tier.Requirement;
import dev.anchorlight.chunkbound.tier.StageTwo;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.scaling.ScaledTarget;
import dev.anchorlight.stonelib.scaling.Scaling;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * Stage one: the ledger, the lock, and surviving a restart.
 *
 * <p>This is the system with no precedent in RuinRun, and the one whose failure mode is worst -
 * losing contributions is the prototype's signature bug and the thing acceptance test 2 exists to
 * catch.
 */
class ContributionManagerTest {

    @TempDir
    Path tempDir;

    private PluginHarness harness;
    private ContributionManager contributions;

    @BeforeAll
    static void mockServer() {
        MockBukkit.mock();
    }

    @AfterAll
    static void unmockServer() {
        MockBukkit.unmock();
    }

    @BeforeEach
    void setUp() {
        harness = new PluginHarness(tempDir);
        contributions = new ContributionManager(harness.plugin, harness.stateStore);
        when(harness.plugin.contributions()).thenReturn(contributions);
        contributions.load();
    }

    // ------------------------------------------------------------------ fixtures

    private static Tier tier(ScaledTarget.Spec scaling, Requirement.Need... needs) {
        return new Tier(0, "t0", "Test Tier", 64, new Requirement(List.of(needs)),
                scaling, StageTwo.SHARD, null, null, 1, -1.0);
    }

    private static Tier simpleTier() {
        return tier(ScaledTarget.Spec.fixed(100),
                new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD),
                new Requirement.Need(Material.OAK_LOG, 50, Dimension.OVERWORLD));
    }

    // ------------------------------------------------------------------ the lock

    @Test
    void activatingLocksTheRequirementAndStartsEmpty() {
        contributions.activate(simpleTier());

        assertTrue(contributions.active());
        assertEquals(0, contributions.activeTierIndex());
        assertEquals(150, contributions.required());
        assertEquals(0, contributions.banked());
        assertEquals(0.0, contributions.fraction(), 0.0001);
    }

    @Test
    void activatingDropsDimensionsNobodyHasReached() {
        contributions.activate(tier(ScaledTarget.Spec.fixed(100),
                new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD),
                new Requirement.Need(Material.NETHERRACK, 100, Dimension.NETHER)));

        assertEquals(100, contributions.required());
        assertFalse(contributions.lockedRequirement().accepts(Material.NETHERRACK));
    }

    @Test
    void activatingIncludesTheNetherOnceItHasBeenReached() {
        harness.reach(Dimension.NETHER);
        contributions.activate(tier(ScaledTarget.Spec.fixed(100),
                new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD),
                new Requirement.Need(Material.NETHERRACK, 100, Dimension.NETHER)));

        assertEquals(200, contributions.required());
        assertTrue(contributions.lockedRequirement().accepts(Material.NETHERRACK));
    }

    /**
     * The invariant the whole class is built around: a requirement that changed while people were
     * contributing would read as a bug, so re-activating an already-active tier must do nothing.
     */
    @Test
    void reactivatingTheSameTierDoesNotWipeProgressOrRelock() {
        Tier tier = simpleTier();
        contributions.activate(tier);
        contributions.contribute(UUID.randomUUID(), Material.COBBLESTONE, 40);
        assertEquals(40, contributions.banked());

        // Somebody lights a portal, the population doubles, and advance() runs again.
        harness.reach(Dimension.NETHER);
        harness.online = 20;
        contributions.activate(tier);

        assertEquals(40, contributions.banked(), "banked units were wiped by a re-activate");
        assertEquals(150, contributions.required(), "the requirement was re-locked underneath players");
    }

    @Test
    void theTuningMultiplierScalesEveryAmount() {
        harness.tiersConfig.set("requirement_multiplier", 0.5);
        contributions.activate(simpleTier());

        assertEquals(50, contributions.lockedRequirement().amountOf(Material.COBBLESTONE));
        assertEquals(25, contributions.lockedRequirement().amountOf(Material.OAK_LOG));
        assertEquals(75, contributions.required());
    }

    @Test
    void populationScalingAndTheTuningMultiplierCompose() {
        harness.online = 10;
        harness.tiersConfig.set("requirement_multiplier", 0.5);
        // 10% of base per player -> 100% at ten players, halved by the tuning lever.
        contributions.activate(tier(
                new ScaledTarget.Spec(Scaling.PER_PLAYER, 100, 10, 0, 10, 300),
                new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD)));

        assertEquals(50, contributions.required());
    }

    // -------------------------------------------------------------- contributing

    @Test
    void contributingBanksUnitsAndCreditsThePlayer() {
        UUID player = UUID.randomUUID();
        contributions.activate(simpleTier());

        var result = contributions.contribute(player, Material.COBBLESTONE, 30);

        assertEquals(30, result.accepted());
        assertEquals(0, result.leftover());
        assertFalse(result.filledTier());
        assertEquals(30, contributions.banked());
        assertEquals(30, contributions.contributionOf(player));
        assertEquals(30, contributions.lifetimeOf(player));
    }

    /**
     * Partial acceptance. Refusing a stack of 64 because only 12 are wanted is how a contribution
     * system teaches people not to use it.
     */
    @Test
    void contributingTakesOnlyWhatIsStillWantedAndReportsTheRest() {
        UUID player = UUID.randomUUID();
        contributions.activate(simpleTier());
        contributions.contribute(player, Material.COBBLESTONE, 90);

        var result = contributions.contribute(player, Material.COBBLESTONE, 64);

        assertEquals(10, result.accepted());
        assertEquals(54, result.leftover(), "the surplus must come back to the player");
        assertEquals(0, contributions.outstanding(Material.COBBLESTONE));
    }

    @Test
    void contributingSomethingUnwantedAcceptsNothing() {
        contributions.activate(simpleTier());

        var result = contributions.contribute(UUID.randomUUID(), Material.DIAMOND, 64);

        assertEquals(0, result.accepted());
        assertEquals(64, result.leftover());
        assertEquals(0, contributions.banked());
    }

    @Test
    void contributingToNoActiveTierAcceptsNothing() {
        var result = contributions.contribute(UUID.randomUUID(), Material.COBBLESTONE, 64);

        assertEquals(0, result.accepted());
        assertEquals(64, result.leftover());
    }

    @Test
    void theTierReportsFullOnlyWhenEveryMaterialIsSatisfied() {
        UUID player = UUID.randomUUID();
        contributions.activate(simpleTier());

        contributions.contribute(player, Material.COBBLESTONE, 100);
        assertFalse(contributions.full(), "one material satisfied is not the whole tier");

        var last = contributions.contribute(player, Material.OAK_LOG, 50);
        assertTrue(last.filledTier());
        assertTrue(contributions.full());
        assertEquals(1.0, contributions.fraction(), 0.0001);
    }

    @Test
    void overDeliveringCannotPushProgressPastTheRequirement() {
        UUID player = UUID.randomUUID();
        contributions.activate(simpleTier());
        contributions.contribute(player, Material.COBBLESTONE, 10_000);
        contributions.contribute(player, Material.OAK_LOG, 10_000);

        assertEquals(150, contributions.banked());
        assertEquals(1.0, contributions.fraction(), 0.0001);
    }

    @Test
    void outstandingNeedsShrinkAsMaterialsAreSatisfied() {
        contributions.activate(simpleTier());
        assertEquals(2, contributions.outstandingNeeds().size());

        contributions.contribute(UUID.randomUUID(), Material.COBBLESTONE, 100);
        assertEquals(1, contributions.outstandingNeeds().size());
        assertEquals(Material.OAK_LOG, contributions.outstandingNeeds().get(0).material());
    }

    @Test
    void lifetimeSurvivesTheTierItWasEarnedIn() {
        UUID player = UUID.randomUUID();
        contributions.activate(simpleTier());
        contributions.contribute(player, Material.COBBLESTONE, 40);
        contributions.deactivate();

        assertEquals(0, contributions.contributionOf(player), "per-tier ledger should reset");
        assertEquals(40, contributions.lifetimeOf(player), "lifetime total should not");
    }

    // ---------------------------------------------------------------- persistence

    /**
     * Acceptance test 2, as a unit test.
     *
     * <p>Writes through a real YamlStore to a real file, then reads it back through a fresh store -
     * exactly what a restart does.
     */
    @Test
    void everythingSurvivesARestart() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        harness.reach(Dimension.NETHER);

        contributions.activate(tier(ScaledTarget.Spec.fixed(100),
                new Requirement.Need(Material.COBBLESTONE, 500, Dimension.OVERWORLD),
                new Requirement.Need(Material.NETHERRACK, 200, Dimension.NETHER)));
        contributions.contribute(alice, Material.COBBLESTONE, 300);
        contributions.contribute(bob, Material.NETHERRACK, 120);
        contributions.save();

        // --- restart ---
        ContributionManager reloaded =
                new ContributionManager(harness.plugin, harness.reopenState());
        reloaded.load();

        assertEquals(0, reloaded.activeTierIndex());
        assertEquals(700, reloaded.required(), "the locked requirement did not survive");
        assertEquals(420, reloaded.banked());
        assertEquals(300, reloaded.banked(Material.COBBLESTONE));
        assertEquals(120, reloaded.banked(Material.NETHERRACK));
        assertEquals(300, reloaded.contributionOf(alice));
        assertEquals(120, reloaded.contributionOf(bob));
        assertEquals(300, reloaded.lifetimeOf(alice));
        assertEquals(200, reloaded.outstanding(Material.COBBLESTONE));
    }

    @Test
    void aRestartKeepsTheLockEvenIfTheWorldHasChangedUnderneath() {
        contributions.activate(tier(ScaledTarget.Spec.fixed(100),
                new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD),
                new Requirement.Need(Material.NETHERRACK, 100, Dimension.NETHER)));
        assertEquals(100, contributions.required());
        contributions.save();

        // The Nether is lit while the server is down. The active tier must NOT grow.
        harness.reach(Dimension.NETHER);

        ContributionManager reloaded =
                new ContributionManager(harness.plugin, harness.reopenState());
        reloaded.load();

        assertEquals(100, reloaded.required(),
                "a tier locked before the Nether opened must not gain Nether materials");
        assertFalse(reloaded.lockedRequirement().accepts(Material.NETHERRACK));
    }

    @Test
    void deactivatingClearsTheTierButPersists() {
        contributions.activate(simpleTier());
        contributions.contribute(UUID.randomUUID(), Material.COBBLESTONE, 50);
        contributions.deactivate();

        ContributionManager reloaded =
                new ContributionManager(harness.plugin, harness.reopenState());
        reloaded.load();

        assertFalse(reloaded.active());
        assertEquals(-1, reloaded.activeTierIndex());
    }

    // -------------------------------------------------------------------- payout

    @Test
    void payoutSplitsThePoolByShareOfContribution() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        var points = new RecordingPoints();
        when(harness.plugin.points()).thenReturn(points.manager());
        harness.tiersConfig.set("payout.contributor_pool", 100);
        harness.tiersConfig.set("payout.flat_bonus", 0);

        Tier tier = simpleTier();
        contributions.activate(tier);
        contributions.contribute(alice, Material.COBBLESTONE, 75);
        contributions.contribute(bob, Material.COBBLESTONE, 25);
        contributions.payout(tier);

        assertEquals(75, points.awarded(alice));
        assertEquals(25, points.awarded(bob));
    }

    @Test
    void payoutWithNoContributorsPaysNobodyAndDoesNotThrow() {
        var points = new RecordingPoints();
        when(harness.plugin.points()).thenReturn(points.manager());
        harness.tiersConfig.set("payout.contributor_pool", 100);
        harness.tiersConfig.set("payout.flat_bonus", 0);

        Tier tier = simpleTier();
        contributions.activate(tier);
        contributions.payout(tier);

        assertTrue(points.all().isEmpty());
    }

    // ---------------------------------------------------------------------- reset

    @Test
    void resetClearsEverythingIncludingLifetime() {
        UUID player = UUID.randomUUID();
        contributions.activate(simpleTier());
        contributions.contribute(player, Material.COBBLESTONE, 50);

        contributions.reset();

        assertFalse(contributions.active());
        assertEquals(0, contributions.lifetimeOf(player));
        assertEquals(0, contributions.banked());
    }

    /**
     * A points manager that records awards instead of writing anything.
     *
     * <p>A Mockito mock rather than a subclass: {@code PointsManager} is final, and it is final
     * for a reason - nothing should be quietly swapping out the thing that owns balances. Mocking
     * it keeps that true while still letting the test see what was paid.
     */
    private static final class RecordingPoints {

        private final Map<UUID, Integer> awarded = new java.util.HashMap<>();
        private final dev.anchorlight.chunkbound.points.PointsManager mock =
                org.mockito.Mockito.mock(dev.anchorlight.chunkbound.points.PointsManager.class);

        RecordingPoints() {
            when(mock.add(org.mockito.ArgumentMatchers.any(UUID.class),
                    org.mockito.ArgumentMatchers.anyInt()))
                    .thenAnswer(invocation -> awarded.merge(
                            invocation.getArgument(0), invocation.getArgument(1), Integer::sum));
        }

        dev.anchorlight.chunkbound.points.PointsManager manager() {
            return mock;
        }

        int awarded(UUID uuid) {
            return awarded.getOrDefault(uuid, 0);
        }

        Map<UUID, Integer> all() {
            return awarded;
        }
    }

    /**
     * The upkeep save. Nothing here stops the plugin cleanly, because a crash does not either.
     */
    @Test
    void theUpkeepSaveWritesContributionsMadeSinceTheLastOne() {
        contributions.activate(harnessTier());
        contributions.contribute(java.util.UUID.randomUUID(), Material.COBBLESTONE, 40);
        // Another manager sharing state.yml saves first, which clears the store's own dirty flag.
        harness.stateStore.save();

        contributions.saveIfDirty();

        ContributionManager afterCrash =
                new ContributionManager(harness.plugin, harness.reopenState());
        afterCrash.load();
        assertEquals(40, afterCrash.banked(), "progress must survive a crash, not just a stop");
    }

    private static Tier harnessTier() {
        return new Tier(0, "t0", "Test Tier", 64,
                new Requirement(List.of(
                        new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD))),
                ScaledTarget.Spec.fixed(100), StageTwo.SHARD, null, null, 1, -1.0);
    }
}
