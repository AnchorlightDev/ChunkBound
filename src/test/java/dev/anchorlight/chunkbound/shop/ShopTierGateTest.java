package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.stonelib.shop.ShopEntry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import dev.anchorlight.stonelib.shop.ShopCatalog;
import dev.anchorlight.stonelib.shop.ShopCategory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code tier:N} shop gate, and the shipped gates that use it.
 *
 * <p>Two things are easy to get wrong here and both fail quietly.
 *
 * <p><strong>The off-by-one.</strong> Tags are written one-based, matching the "(4/9)" a player
 * reads on the sidebar, while the gate manager indexes tiers from zero. Getting that backwards
 * does not throw - it unlocks everything one tier early or one tier late, and nobody notices until
 * an item that should have been a reward for tier 4 turned up at tier 3.
 *
 * <p><strong>Gating a helper behind the tier that needs it.</strong> The early shop entries exist
 * to get players past the one-chunk start; a gate on one of those is a deadlock rather than
 * pacing.
 */
class ShopTierGateTest {

    /**
     * Entries that must never be tier-gated: the props that get players out of the opening chunk.
     * Tier 1 has to be fillable with bare hands and a wooden pickaxe.
     */
    private static final List<String> MUST_STAY_OPEN =
            List.of("bread", "torches", "iron", "coal", "crate_common");

    private ShopCatalog catalog() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("shop.yml")) {
            assertNotNull(in, "shop.yml is missing from the jar resources");
            YamlConfiguration config = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            ShopCatalog catalog = new ShopCatalog(Logger.getLogger("test"));
            catalog.load(config.getConfigurationSection("categories"));
            return catalog;
        }
    }

    private Map<String, ShopEntry> entries() throws IOException {
        Map<String, ShopEntry> out = new java.util.LinkedHashMap<>();
        for (ShopCategory category : catalog().categories()) {
            for (ShopEntry entry : category.entries()) {
                out.put(entry.id(), entry);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- parsing

    /** The parse under test, mirrored: {@code tier:4} means the fourth tier, index 3. */
    private static Integer tierOf(String tag) {
        if (tag == null || !tag.toLowerCase().startsWith("tier:")) {
            return null;
        }
        try {
            return Integer.parseInt(tag.substring("tier:".length()).trim()) - 1;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    @Test
    void tagsAreOneBasedAndResolveToZeroBasedIndexes() {
        assertEquals(0, tierOf("tier:1"));
        assertEquals(3, tierOf("tier:4"));
        assertEquals(8, tierOf("tier:9"));
    }

    @Test
    void nonTierTagsAreLeftAlone() {
        assertNull(tierOf("late_game"));
        assertNull(tierOf("shard_wanted"));
        assertNull(tierOf("tier:banana"));
        assertNull(tierOf(null));
    }

    private static void assertNull(Object value) {
        assertTrue(value == null, "expected no tier, got " + value);
    }

    // ----------------------------------------------------------- shipped gates

    @Test
    void theOpeningHelpersAreNotGated() throws IOException {
        Map<String, ShopEntry> entries = entries();
        List<String> gated = new ArrayList<>();
        for (String id : MUST_STAY_OPEN) {
            ShopEntry entry = entries.get(id);
            if (entry != null && tierOf(entry.visibleWhen()) != null) {
                gated.add(id);
            }
        }
        assertTrue(gated.isEmpty(),
                "these get players out of the opening chunk and must stay buyable from tier 1: "
                        + gated);
    }

    @Test
    void everyTierGateNamesARealTier() throws IOException {
        // Nine tiers ship in tiers.yml. A tag past the end would hide an entry for the whole event.
        for (ShopEntry entry : entries().values()) {
            Integer tier = tierOf(entry.visibleWhen());
            if (tier == null) {
                continue;
            }
            assertTrue(tier >= 0 && tier < 9,
                    entry.id() + " is gated on tier " + (tier + 1) + ", which does not exist");
        }
    }

    @Test
    void theShippedGatesAreWhereTheyShouldBe() throws IOException {
        Map<String, ShopEntry> entries = entries();

        // Obsidian is a Nether portal without a diamond pickaxe, and tier 4 is the first that
        // asks for netherrack - so it must arrive before that, not after.
        assertEquals(2, tierOf(entries.get("obsidian").visibleWhen()));

        // Pearls are End preparation; the End slice of the ladder appears at tier 8.
        assertTrue(tierOf(entries.get("ender_pearls").visibleWhen()) < 7,
                "pearls must be buyable before the End tier, not at it");
    }

    @Test
    void gatedEntriesAreHiddenUntilTheirTier() throws IOException {
        ShopEntry obsidian = entries().get("obsidian");
        int gate = tierOf(obsidian.visibleWhen());

        // What ShopService.visible does: gates.isOpen(tier).
        assertFalse(isVisible(gate, 0), "hidden while only tier 1 is open");
        assertFalse(isVisible(gate, gate - 1), "hidden the tier before");
        assertTrue(isVisible(gate, gate), "visible once its own tier opens");
        assertTrue(isVisible(gate, gate + 2), "and stays visible after");
    }

    /** Whether a gate on {@code gate} shows when tiers 0..{@code highestOpen} are open. */
    private static boolean isVisible(int gate, int highestOpen) {
        return highestOpen >= gate;
    }
}
