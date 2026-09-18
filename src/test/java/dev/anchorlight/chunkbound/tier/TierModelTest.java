package dev.anchorlight.chunkbound.tier;

import dev.anchorlight.stonelib.scaling.ScaledTarget;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The tier model: stage-two validity, parsing, and the gate states. */
class TierModelTest {

    @BeforeAll
    static void setUp() {
        MockBukkit.mock();
    }

    @AfterAll
    static void tearDown() {
        MockBukkit.unmock();
    }

    private static Tier tier(StageTwo stageTwo, String boss, String challenge, int shards) {
        return new Tier(0, "t", "Tier", 64,
                new Requirement(List.of(
                        new Requirement.Need(Material.COBBLESTONE, 64, Dimension.OVERWORLD))),
                ScaledTarget.Spec.fixed(100),
                stageTwo, boss, challenge, shards, -1.0);
    }

    // ------------------------------------------------------ stage-two validity

    @Test
    void aTierIsValidOnlyWhenItsStageTwoNamesSomething() {
        assertTrue(tier(StageTwo.BOSS, "chunk_warden", null, 1).stageTwoValid());
        assertFalse(tier(StageTwo.BOSS, null, null, 1).stageTwoValid());
        assertFalse(tier(StageTwo.BOSS, "  ", null, 1).stageTwoValid());

        assertTrue(tier(StageTwo.CHALLENGE, null, "all_in_iron", 1).stageTwoValid());
        assertFalse(tier(StageTwo.CHALLENGE, null, null, 1).stageTwoValid());

        // A shard tier is always valid: the count is clamped to at least one.
        assertTrue(tier(StageTwo.SHARD, null, null, 1).stageTwoValid());
    }

    @Test
    void shardCountIsAlwaysAtLeastOne() {
        assertEquals(1, tier(StageTwo.SHARD, null, null, 0).shardCount());
        assertEquals(1, tier(StageTwo.SHARD, null, null, -5).shardCount());
        assertEquals(2, tier(StageTwo.SHARD, null, null, 2).shardCount());
    }

    @Test
    void stageTwoReferenceDescribesEachVariant() {
        assertEquals("chunk_warden", tier(StageTwo.BOSS, "chunk_warden", null, 1).stageTwoReference());
        assertEquals("all_in_iron", tier(StageTwo.CHALLENGE, null, "all_in_iron", 1).stageTwoReference());
        assertEquals("1 shard", tier(StageTwo.SHARD, null, null, 1).stageTwoReference());
        assertEquals("2 shards", tier(StageTwo.SHARD, null, null, 2).stageTwoReference());
        // A misconfigured tier says so rather than printing "null".
        assertTrue(tier(StageTwo.BOSS, null, null, 1).stageTwoReference().contains("no boss"));
    }

    // --------------------------------------------------------------- parsing

    @Test
    void stageTwoParsesLenientlyAndFallsBackOnATypo() {
        assertEquals(StageTwo.SHARD, StageTwo.parse("shard", StageTwo.BOSS));
        assertEquals(StageTwo.SHARD, StageTwo.parse("  ShArD  ", StageTwo.BOSS));
        assertEquals(StageTwo.BOSS, StageTwo.parse("shrad", StageTwo.BOSS));
        assertEquals(StageTwo.BOSS, StageTwo.parse(null, StageTwo.BOSS));
        assertEquals(StageTwo.BOSS, StageTwo.parse("", StageTwo.BOSS));
    }

    @Test
    void dimensionParsesLenientlyAndFallsBackOnATypo() {
        assertEquals(Dimension.NETHER, Dimension.parse("nether", null));
        assertEquals(Dimension.END, Dimension.parse(" END ", null));
        assertEquals(Dimension.OVERWORLD, Dimension.parse("overwrld", Dimension.OVERWORLD));
        // A null fallback is how TierLadder detects an unknown dimension key and warns.
        org.junit.jupiter.api.Assertions.assertNull(Dimension.parse("the_moon", null));
    }

    // ----------------------------------------------------------- gate states

    @Test
    void onlyTheThreeStageTwoStatesCountAsLive() {
        assertTrue(GateState.BOSS_LIVE.stageTwoLive());
        assertTrue(GateState.CHALLENGE_LIVE.stageTwoLive());
        assertTrue(GateState.SHARD_AWAITED.stageTwoLive());

        assertFalse(GateState.LOCKED.stageTwoLive());
        assertFalse(GateState.FILLING.stageTwoLive());
        assertFalse(GateState.OPEN.stageTwoLive());
    }

    @Test
    void everyGateStateHasADescriptionForTheSidebar() {
        for (GateState state : GateState.values()) {
            assertNotNull(state.description());
            assertFalse(state.description().isBlank(), state + " has no description");
        }
    }

    // --------------------------------------------- the Bukkit behaviour itself

    /**
     * Pins the Bukkit behaviour that {@link Requirement#fromSection} exists because of.
     *
     * <p>If a future Bukkit release ever started returning nested YAML as Maps, this test would
     * fail and the section-based reader could be simplified. Far more likely, it documents why
     * reading state through {@code getValues(false)} is a trap - which is the version of this that
     * actually matters, because that trap silently produced wrong numbers rather than an error.
     */
    @Test
    void nestedYamlComesBackAsSectionsNotMaps() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("locked.COBBLESTONE.amount", 500);
        yaml.set("locked.COBBLESTONE.dimension", "OVERWORLD");

        Object child = yaml.getConfigurationSection("locked").getValues(false).get("COBBLESTONE");

        assertInstanceOf(ConfigurationSection.class, child);
        assertFalse(child instanceof java.util.Map,
                "if this ever becomes a Map, Requirement.fromSection can be simplified");
    }
}
