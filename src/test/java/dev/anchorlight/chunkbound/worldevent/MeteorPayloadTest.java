package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.stonelib.loot.LootTable;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * That a meteor actually hands the player something.
 *
 * <p>The bug this guards was live for a whole event and never once threw. The loot table was
 * right; the drops were being made as loose items into the same bowl the event lights fires in,
 * and item entities burn. Players reported meteors as containing nothing but blackstone and magma
 * - an exact description of the crater with its contents removed - and from the logs everything
 * looked fine, because the stacks really had been created.
 *
 * <p>So there are two ways to lose the reward and both are silent. The loot table can parse empty,
 * which leaves a bare crater. Or {@code payload_material} can name something that is not a
 * container, which drops the event back onto the loose drops that failed in the first place.
 */
class MeteorPayloadTest {

    /**
     * Container blocks the payload may use.
     *
     * <p>Spelled out rather than tested through Bukkit, because "is this a container" is only
     * answerable through a {@code BlockState}, which needs a running server. The list is the point
     * anyway: the payload must be something that cannot burn and cannot be knocked over, so a
     * candidate belongs here only after someone has thought about it.
     */
    private static final Set<Material> CONTAINERS = EnumSet.of(
            Material.BARREL, Material.CHEST, Material.TRAPPED_CHEST);

    private ConfigurationSection meteor() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("events.yml")) {
            assertNotNull(in, "events.yml is missing from the jar resources");
            ConfigurationSection section = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getConfigurationSection("meteor");
            assertNotNull(section, "events.yml has no meteor section");
            return section;
        }
    }

    @Test
    void theShippedLootTableIsNotEmpty() throws IOException {
        LootTable loot = LootTable.fromSection(meteor(), "loot", Logger.getLogger("test"));

        assertFalse(loot.isEmpty(),
                "the meteor loot table parsed as empty, so every crater would be bare");
    }

    @Test
    void everyLootRowIsARealItem() throws IOException {
        LootTable loot = LootTable.fromSection(meteor(), "loot", Logger.getLogger("test"));

        for (LootTable.Entry entry : loot.entries()) {
            assertNotNull(entry.material(), "a loot row names a material that does not exist");
            assertTrue(entry.weight() > 0, entry.material() + " has no weight, so it never rolls");
        }
    }

    @Test
    void thePayloadIsAContainerThatCannotBurn() throws IOException {
        String raw = meteor().getString("payload_material", "BARREL");
        Material material = Material.matchMaterial(raw);

        assertNotNull(material, "payload_material '" + raw + "' is not a material");
        assertTrue(CONTAINERS.contains(material),
                "payload_material is " + material + ", which is not a container - the meteor"
                        + " would fall back to loose drops and burn them, which is the bug this"
                        + " replaced. Add it to CONTAINERS only if it genuinely holds items.");
    }

    @Test
    void thePayloadIsNamedForThePlayerOpeningIt() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("messages.yml")) {
            assertNotNull(in, "messages.yml is missing from the jar resources");
            String name = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getString("event.meteor_payload");
            assertNotNull(name, "event.meteor_payload is missing, so the crater's container would"
                    + " open as an unnamed barrel somebody appears to have left there");
            assertFalse(name.isBlank(), "event.meteor_payload is blank");
        }
    }
}
