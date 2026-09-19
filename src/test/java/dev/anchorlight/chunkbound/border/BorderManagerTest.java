package dev.anchorlight.chunkbound.border;

import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.TierLadder;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The startup reconciliation.
 *
 * <p>These exist because of a bug that reached a live test event: the server sat at the vanilla
 * 59,999,968 for the whole run with the headline mechanic simply absent, and nothing in the console
 * said so. Two separate holes had to line up for it, and each one is pinned down here.
 */
class BorderManagerTest {

    /** What a world border reads as when nothing has ever set it. */
    private static final double VANILLA_MAX = 59_999_968.0;

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private BorderManager border;
    private TierLadder ladder;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);
        harness.mainConfig.set("worlds.overworld", "world");
        harness.borderConfig.set("starting_diameter", 16);
        harness.borderConfig.set("minimum_diameter", 16);

        harness.tiersConfig.set("tiers", List.of(
                Map.of("id", "one", "diameter", 48, "stage_two", "BOSS", "boss", "chunk_warden",
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 100))),
                Map.of("id", "two", "diameter", 128, "stage_two", "SHARD", "shards", 2,
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 100)))));
        ladder = new TierLadder(harness.configs, harness.plugin.getLogger());
        ladder.reload();

        border = new BorderManager(harness.plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    // ------------------------------------------------------------------ hole one

    @Test
    void reportsFailureWhenTheOverworldIsMissing() {
        harness.mainConfig.set("worlds.overworld", "not_a_world");
        // The caller uses this to decide whether to record the event as started. Returning
        // success here is what let one bad boot permanently consume the only chance to set
        // the border.
        assertFalse(border.applyStartingBorder());
    }

    @Test
    void reportsSuccessWhenItActuallyApplied() {
        assertTrue(border.applyStartingBorder());
        assertEquals(16.0, world.getWorldBorder().getSize(), 0.5);
    }

    // ------------------------------------------------------------------ hole two

    @Test
    void correctsAnUnsetBorderDownWithNoTiersOpened() {
        world.getWorldBorder().setSize(VANILLA_MAX);

        border.restoreForOpenedTiers(Set.of(), ladder);

        // The old version returned early on an empty set and only ever raised the border, so this
        // world stayed at the vanilla maximum for the whole event.
        assertEquals(16.0, world.getWorldBorder().getSize(), 0.5);
    }

    @Test
    void correctsAnUnsetBorderDownToWhatTheOpenedTiersEntitle() {
        world.getWorldBorder().setSize(VANILLA_MAX);

        border.restoreForOpenedTiers(Set.of(0), ladder);

        assertEquals(48.0, world.getWorldBorder().getSize(), 0.5);
    }

    @Test
    void stillRaisesABorderThatDriftedBelowTheOpenedTiers() {
        world.getWorldBorder().setSize(48);

        border.restoreForOpenedTiers(Set.of(0, 1), ladder);

        assertEquals(128.0, world.getWorldBorder().getSize(), 0.5);
    }

    @Test
    void leavesACorrectBorderAlone() {
        world.getWorldBorder().setSize(48);

        border.restoreForOpenedTiers(Set.of(0), ladder);

        assertEquals(48.0, world.getWorldBorder().getSize(), 0.5);
    }

    @Test
    void appliesTheWarningAndDamageSettingsWhenItCorrects() {
        world.getWorldBorder().setSize(VANILLA_MAX);
        harness.borderConfig.set("warning_distance", 7);
        harness.borderConfig.set("damage_amount", 1.25);

        border.restoreForOpenedTiers(Set.of(), ladder);

        // A border that was never applied never had these applied either, so the correction has to
        // carry them - not just the size.
        assertEquals(7, world.getWorldBorder().getWarningDistance());
        assertEquals(1.25, world.getWorldBorder().getDamageAmount(), 0.001);
    }

    @Test
    void doesNothingWhenTheOverworldIsMissing() {
        harness.mainConfig.set("worlds.overworld", "not_a_world");
        world.getWorldBorder().setSize(VANILLA_MAX);

        border.restoreForOpenedTiers(Set.of(), ladder);

        assertEquals(VANILLA_MAX, world.getWorldBorder().getSize(), 1.0);
    }
}
