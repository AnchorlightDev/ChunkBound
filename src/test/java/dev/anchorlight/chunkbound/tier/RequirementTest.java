package dev.anchorlight.chunkbound.tier;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The locked requirement is the thing a whole tier of play is measured against, so the two
 * operations that can silently corrupt it - locking and reloading - are worth pinning down.
 */
class RequirementTest {

    @BeforeAll
    static void setUp() {
        MockBukkit.mock();
    }

    @AfterAll
    static void tearDown() {
        MockBukkit.unmock();
    }

    private static Requirement authored() {
        return new Requirement(List.of(
                new Requirement.Need(Material.COBBLESTONE, 500, Dimension.OVERWORLD),
                new Requirement.Need(Material.OAK_LOG, 200, Dimension.OVERWORLD),
                new Requirement.Need(Material.NETHERRACK, 200, Dimension.NETHER),
                new Requirement.Need(Material.END_STONE, 100, Dimension.END)));
    }

    // ------------------------------------------------------------------ locking

    @Test
    void lockingDropsDimensionsNobodyHasReached() {
        Requirement locked = authored().lock(EnumSet.of(Dimension.OVERWORLD), 1.0);

        assertEquals(700, locked.totalUnits());
        assertTrue(locked.accepts(Material.COBBLESTONE));
        assertFalse(locked.accepts(Material.NETHERRACK));
        assertFalse(locked.accepts(Material.END_STONE));
    }

    @Test
    void lockingKeepsDimensionsThatHaveBeenReached() {
        Requirement locked = authored()
                .lock(EnumSet.of(Dimension.OVERWORLD, Dimension.NETHER), 1.0);

        assertEquals(900, locked.totalUnits());
        assertTrue(locked.accepts(Material.NETHERRACK));
        assertFalse(locked.accepts(Material.END_STONE));
    }

    @Test
    void lockingAppliesTheScaleOnce() {
        Requirement locked = authored().lock(EnumSet.allOf(Dimension.class), 0.5);

        assertEquals(250, locked.amountOf(Material.COBBLESTONE));
        assertEquals(100, locked.amountOf(Material.OAK_LOG));
        assertEquals(500, locked.totalUnits());
    }

    @Test
    void aTinyScaleNeverProducesAZeroRequirement() {
        // A material that rounds to zero would be permanently satisfied and invisible, which reads
        // as the tier having fewer requirements than it says it has.
        Requirement locked = authored().lock(EnumSet.allOf(Dimension.class), 0.0001);
        for (Requirement.Need need : locked.needs()) {
            assertTrue(need.amount() >= 1, need.material() + " scaled to " + need.amount());
        }
    }

    @Test
    void anInvalidScaleIsTreatedAsNoScaling() {
        assertEquals(1000, authored().lock(EnumSet.allOf(Dimension.class), 0.0).totalUnits());
        assertEquals(1000, authored().lock(EnumSet.allOf(Dimension.class), -2.0).totalUnits());
    }

    // ------------------------------------------------------------------- shares

    @Test
    void shareReportsTheDimensionMix() {
        Requirement requirement = authored();
        assertEquals(0.7, requirement.share(Dimension.OVERWORLD), 0.001);
        assertEquals(0.2, requirement.share(Dimension.NETHER), 0.001);
        assertEquals(0.1, requirement.share(Dimension.END), 0.001);
    }

    @Test
    void unitsByDimensionAddsUp() {
        Map<Dimension, Integer> units = authored().unitsByDimension();
        assertEquals(700, units.get(Dimension.OVERWORLD));
        assertEquals(200, units.get(Dimension.NETHER));
        assertEquals(100, units.get(Dimension.END));
    }

    @Test
    void anEmptyRequirementDoesNotDivideByZero() {
        assertEquals(0.0, Requirement.empty().share(Dimension.OVERWORLD), 0.0001);
        assertEquals(0, Requirement.empty().totalUnits());
        assertTrue(Requirement.empty().isEmpty());
    }

    // -------------------------------------------------------------- round-trip

    /**
     * The regression this file exists for.
     *
     * <p>Bukkit hands nested YAML back as further ConfigurationSections rather than as Maps, so
     * reading a saved requirement via {@code getValues(false)} and testing each value with
     * {@code instanceof Map} matches nothing: every need came back at the fallback amount of 1,
     * and a 1000-unit tier silently became a 4-unit one on the first restart.
     */
    @Test
    void savingAndReloadingPreservesEveryAmountAndDimension() {
        Requirement locked = authored().lock(EnumSet.allOf(Dimension.class), 1.0);

        YamlConfiguration yaml = new YamlConfiguration();
        locked.toMap().forEach((material, row) -> yaml.set("locked." + material, row));

        // Force a real serialise/parse cycle, exactly as a restart would.
        YamlConfiguration reloaded = new YamlConfiguration();
        try {
            reloaded.loadFromString(yaml.saveToString());
        } catch (Exception ex) {
            throw new AssertionError("state file did not round-trip", ex);
        }
        Requirement restored = Requirement.fromSection(
                reloaded.getConfigurationSection("locked"), message -> { });

        assertEquals(locked.totalUnits(), restored.totalUnits());
        assertEquals(1000, restored.totalUnits());
        for (Requirement.Need need : locked.needs()) {
            assertEquals(need.amount(), restored.amountOf(need.material()),
                    "amount for " + need.material());
        }
        assertEquals(0.2, restored.share(Dimension.NETHER), 0.001);
        assertEquals(0.1, restored.share(Dimension.END), 0.001);
    }

    @Test
    void reloadingDropsAMaterialThatNoLongerExists() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("locked.COBBLESTONE.amount", 64);
        yaml.set("locked.COBBLESTONE.dimension", "OVERWORLD");
        yaml.set("locked.NOT_A_REAL_BLOCK.amount", 64);
        yaml.set("locked.NOT_A_REAL_BLOCK.dimension", "OVERWORLD");

        StringBuilder warnings = new StringBuilder();
        Requirement restored = Requirement.fromSection(
                yaml.getConfigurationSection("locked"), warnings::append);

        assertEquals(64, restored.totalUnits());
        assertTrue(warnings.toString().contains("NOT_A_REAL_BLOCK"));
    }

    @Test
    void reloadingToleratesAHandEditedBareAmount() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("locked.COBBLESTONE", 128);

        Requirement restored = Requirement.fromSection(
                yaml.getConfigurationSection("locked"), message -> { });

        assertEquals(128, restored.amountOf(Material.COBBLESTONE));
        assertEquals(Dimension.OVERWORLD, restored.needs().get(0).dimension());
    }

    @Test
    void reloadingNothingGivesAnEmptyRequirement() {
        assertTrue(Requirement.fromSection(null, message -> { }).isEmpty());
    }

    // ------------------------------------------------------------- accounting

    @Test
    void amountOfAndAcceptsAgree() {
        Requirement requirement = authored();
        assertEquals(500, requirement.amountOf(Material.COBBLESTONE));
        assertTrue(requirement.accepts(Material.COBBLESTONE));
        assertEquals(0, requirement.amountOf(Material.DIAMOND));
        assertFalse(requirement.accepts(Material.DIAMOND));
    }

    @Test
    void materialsAreListedInAuthoredOrder() {
        assertEquals(List.of(Material.COBBLESTONE, Material.OAK_LOG,
                        Material.NETHERRACK, Material.END_STONE),
                authored().materials());
    }

    @Test
    void lockingToNoReachableDimensionsGivesAnEmptyRequirement() {
        // The plugin always includes the Overworld, but the model should not assume that.
        Set<Dimension> none = EnumSet.noneOf(Dimension.class);
        assertTrue(authored().lock(none, 1.0).isEmpty());
    }
}
