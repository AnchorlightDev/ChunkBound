package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.stonelib.shop.ShopCatalog;
import dev.anchorlight.stonelib.shop.ShopCategory;
import dev.anchorlight.stonelib.shop.ShopEntry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * That every shelf in the shop says what the thing on it is for.
 *
 * <p>Players asked for this: the menu showed a name, a price and an icon, and for most entries
 * that is enough to guess at but not enough to decide on. "Ender Pearls, 70" does not tell a
 * player who has never needed one what they would be buying it for, and the shop is meant to be
 * the <em>deterministic</em> half of the economy - the half you can reason about before spending.
 *
 * <p>It is a build check rather than a one-off pass because the failure mode is adding an entry
 * later and forgetting: a description-less item is perfectly functional, so nothing complains, and
 * it sits in the menu until somebody asks about it in chat again.
 *
 * <p>Gadget entries are the deliberate exception. Their description lives in the {@code gadgets}
 * block beside the radius and damage numbers that define it, and {@code ShopService.entryLore}
 * pulls it onto the shelf from there - so it is checked here against that block instead, and a
 * copy in the entry would be a second version of the same sentence waiting to drift.
 */
class ShopDescriptionTest {

    private YamlConfiguration shop() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("shop.yml")) {
            assertNotNull(in, "shop.yml is missing from the jar resources");
            return YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    private List<ShopEntry> entries() throws IOException {
        ShopCatalog catalog = new ShopCatalog(Logger.getLogger("test"));
        catalog.load(shop().getConfigurationSection("categories"));
        List<ShopEntry> all = new ArrayList<>();
        for (ShopCategory category : catalog.categories()) {
            all.addAll(category.entries());
        }
        assertFalse(all.isEmpty(), "the shipped shop.yml parsed into no entries at all");
        return all;
    }

    @Test
    void everyNonGadgetEntryHasADescription() throws IOException {
        List<String> missing = new ArrayList<>();
        for (ShopEntry entry : entries()) {
            if ("GADGET".equals(entry.action())) {
                continue;
            }
            if (entry.lore().isEmpty()) {
                missing.add(entry.id());
            }
        }
        assertTrue(missing.isEmpty(),
                "these shop entries have no description for the player to read: " + missing);
    }

    @Test
    void everyGadgetEntryResolvesToADescribedGadget() throws IOException {
        ConfigurationSection gadgets = shop().getConfigurationSection("gadgets");
        assertNotNull(gadgets, "shop.yml has no gadgets section");

        List<String> broken = new ArrayList<>();
        for (ShopEntry entry : entries()) {
            if (!"GADGET".equals(entry.action())) {
                continue;
            }
            String name = entry.arg("gadget", null);
            // The lore is looked up by the enum constant lowercased, exactly as Gadgets.lore does.
            // A gadget arg that does not match a block here yields a shelf with a price and
            // nothing else on it, which is the case this whole test exists to stop.
            if (name == null
                    || !gadgets.getKeys(false).contains(name.toLowerCase(Locale.ROOT))
                    || gadgets.getStringList(name.toLowerCase(Locale.ROOT) + ".lore").isEmpty()) {
                broken.add(entry.id() + " -> " + name);
            }
        }
        assertTrue(broken.isEmpty(),
                "these gadget entries have no description in the gadgets block: " + broken);
    }
}
