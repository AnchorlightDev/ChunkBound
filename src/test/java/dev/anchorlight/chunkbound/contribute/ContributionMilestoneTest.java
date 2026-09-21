package dev.anchorlight.chunkbound.contribute;

import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.Dimension;
import dev.anchorlight.chunkbound.tier.Requirement;
import dev.anchorlight.chunkbound.tier.StageTwo;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.scaling.ScaledTarget;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The quarter-marks on the stage one bar.
 *
 * <p>Two things make this more than a {@code playSound} call. It has to fire <em>once</em> per
 * threshold however the units arrive - {@code /contribute all} banks material by material, so one
 * command can cross a quarter in several steps and must still chime once - and it has to forget
 * everything when the tier changes, or tier two is silent because tier one already announced 75%.
 */
class ContributionMilestoneTest {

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

    /** One material, 100 units, so banked units are literally percent. */
    private static Tier hundredUnitTier() {
        return new Tier(0, "t0", "Test Tier", 64,
                new Requirement(List.of(
                        new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD))),
                ScaledTarget.Spec.fixed(100), StageTwo.SHARD, null, null, 1, -1.0);
    }

    private void bank(int units) {
        contributions.contribute(UUID.randomUUID(), Material.COBBLESTONE, units);
    }

    private void assertMilestones(int expected) {
        verify(harness.messages, times(expected))
                .sendNamed(any(), eq("contribute.milestone"), any(Object[].class));
    }

    @Test
    void crossingAQuarterAnnouncesOnce() {
        contributions.activate(hundredUnitTier());

        bank(25);

        assertMilestones(1);
    }

    @Test
    void stayingInsideTheSameQuarterStaysQuiet() {
        contributions.activate(hundredUnitTier());

        bank(25);
        bank(10);
        bank(10);

        assertMilestones(1);
    }

    @Test
    void eachQuarterAnnouncesAsItIsCrossed() {
        contributions.activate(hundredUnitTier());

        bank(25);
        bank(25);
        bank(25);

        assertMilestones(3);
    }

    @Test
    void oneBigHandInSkippingQuartersStillOnlyAnnouncesOnce() {
        contributions.activate(hundredUnitTier());

        bank(80);

        assertMilestones(1);
    }

    @Test
    void fillingTheTierIsNotAMilestone() {
        contributions.activate(hundredUnitTier());

        bank(100);

        // stage_one_complete_sound already marks completion in payout(); a milestone here would
        // double up on the one beat that already lands.
        assertMilestones(0);
    }

    @Test
    void anEmptyOrTinyHandInAnnouncesNothing() {
        contributions.activate(hundredUnitTier());

        bank(5);

        assertMilestones(0);
    }

    @Test
    void theNextTierStartsAnnouncingFromScratch() {
        contributions.activate(hundredUnitTier());
        bank(80);
        assertMilestones(1);

        contributions.deactivate();
        contributions.activate(hundredUnitTier());
        bank(25);

        assertMilestones(2);
    }

    @Test
    void turningMilestonesOffSilencesThem() {
        harness.tiersConfig.set("milestones.enabled", false);
        contributions.activate(hundredUnitTier());

        bank(80);

        verify(harness.messages, never())
                .sendNamed(any(), eq("contribute.milestone"), any(Object[].class));
    }
}
