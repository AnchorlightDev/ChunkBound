package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.stonelib.loot.LootTable;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * That the shipped meteor config actually parses into a usable scorch table.
 *
 * <p>The crater's materials moved onto StoneLib's {@link LootTable} rather than a second weighted
 * picker written here, which meant reshaping the config from {@code MATERIAL: weight} into the
 * table's list-of-rows form. Getting that shape wrong fails silently: {@code fromSection} returns
 * an empty table for a section it cannot read, the fallback quietly makes every crater plain
 * blackstone, and the only symptom is that meteors look duller than they should.
 */
class MeteorScorchTableTest {

    private YamlConfiguration events() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("events.yml")) {
            assertNotNull(in, "events.yml is missing from the jar resources");
            return YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void theShippedScorchTableIsNotEmpty() throws IOException {
        var meteor = events().getConfigurationSection("meteor");
        assertNotNull(meteor, "events.yml has no meteor section");

        LootTable table = LootTable.fromSection(meteor, "scorch", Logger.getLogger("test"));

        assertFalse(table.isEmpty(),
                "the scorch table parsed as empty, so every crater would be plain blackstone");
    }

    @Test
    void everyScorchRowIsARealBlock() throws IOException {
        LootTable table = LootTable.fromSection(
                events().getConfigurationSection("meteor"), "scorch", Logger.getLogger("test"));

        for (LootTable.Entry entry : table.entries()) {
            assertNotNull(entry.material());
            assertTrue(entry.material().isBlock(),
                    entry.material() + " is not a block and cannot be placed in a crater");
            assertTrue(entry.weight() > 0, entry.material() + " has no weight");
        }
    }

    @Test
    void picksSpreadAcrossTheMix() throws IOException {
        LootTable table = LootTable.fromSection(
                events().getConfigurationSection("meteor"), "scorch", Logger.getLogger("test"));

        // A mix is the whole point - one material for the entire scar reads as a texture swap.
        Set<Material> seen = EnumSet.noneOf(Material.class);
        for (int i = 0; i < 400; i++) {
            seen.add(table.pick().material());
        }
        assertTrue(seen.size() > 1,
                "400 picks produced only " + seen + ", which is not a mix");
    }

    @Test
    void theLootTableBesideItStillParses() throws IOException {
        // Same section, the original shape - proof the reshape did not disturb its neighbour.
        // Entries rather than roll(): building an ItemStack needs a running server, and what is
        // being checked here is the parse, not the item factory.
        LootTable loot = LootTable.fromSection(
                events().getConfigurationSection("meteor"), "loot", Logger.getLogger("test"));

        assertFalse(loot.isEmpty());
        assertEquals(5, loot.entries().size());
    }
}
