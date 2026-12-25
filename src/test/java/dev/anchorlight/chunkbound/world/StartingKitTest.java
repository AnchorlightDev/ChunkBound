package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The starting kit.
 *
 * <p>This exists to prevent a hard softlock, so the tests are about the softlock rather than about
 * generosity. ChunkBound opens inside one 16x16 chunk, that chunk may contain no trees, and on a
 * normal world the chain runs:
 *
 * <pre>no tree -&gt; no wood -&gt; no crafting table -&gt; no pickaxe -&gt; no cobblestone</pre>
 *
 * <p>Every route out of the first tier needs a pickaxe, so a treeless spawn would strand the event
 * on its first evening. A misconfigured kit must therefore never resolve to nothing.
 */
class StartingKitTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private StartingKit kit;
    private Player player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);

        kit = new StartingKit(harness.plugin, harness.stateStore);
        kit.load();
        player = server.addPlayer();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private int held(Material material) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.getType() == material) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private void configureKit() {
        harness.mainConfig.set("starting_kit.items", List.of(
                Map.of("material", "OAK_LOG", "amount", 8),
                Map.of("material", "CRAFTING_TABLE", "amount", 1),
                Map.of("material", "OAK_SAPLING", "amount", 2)));
    }

    // ------------------------------------------------------------ the basics

    @Test
    void theKitIsHandedOverOnFirstJoin() {
        configureKit();

        assertTrue(kit.giveIfOwed(player));

        assertEquals(8, held(Material.OAK_LOG));
        assertEquals(1, held(Material.CRAFTING_TABLE));
        assertEquals(2, held(Material.OAK_SAPLING));
    }

    @Test
    void theKitIsGivenOnlyOnceHoweverOftenSomebodyRelogs() {
        configureKit();
        assertTrue(kit.giveIfOwed(player));

        assertFalse(kit.giveIfOwed(player));
        assertFalse(kit.giveIfOwed(player));

        assertEquals(8, held(Material.OAK_LOG), "relogging must not farm the kit");
    }

    @Test
    void whoHasHadItSurvivesARestart() {
        configureKit();
        kit.giveIfOwed(player);

        StartingKit reloaded = new StartingKit(harness.plugin, harness.reopenState());
        reloaded.load();

        assertTrue(reloaded.hasReceived(player.getUniqueId()));
        assertFalse(reloaded.giveIfOwed(player), "a restart must not reissue the kit");
    }

    @Test
    void differentPlayersEachGetOne() {
        configureKit();
        Player second = server.addPlayer();

        assertTrue(kit.giveIfOwed(player));
        assertTrue(kit.giveIfOwed(second));
    }

    // -------------------------------------------------- the softlock guards

    /**
     * The guard that matters. An empty or broken kit list on a treeless starting chunk is exactly
     * the softlock this class exists to prevent, so a config mistake must not be able to produce
     * one.
     */
    @Test
    void anEmptyKitFallsBackToAWorkingMinimum() {
        harness.mainConfig.set("starting_kit.items", List.of());

        assertTrue(kit.giveIfOwed(player));

        assertTrue(held(Material.OAK_LOG) > 0, "a player with no wood cannot make a pickaxe");
        assertTrue(held(Material.CRAFTING_TABLE) > 0);
    }

    @Test
    void aKitOfNothingButUnknownMaterialsFallsBackToo() {
        harness.mainConfig.set("starting_kit.items", List.of(
                Map.of("material", "NOT_A_REAL_ITEM", "amount", 4)));

        assertTrue(kit.giveIfOwed(player));

        assertTrue(held(Material.OAK_LOG) > 0,
                "a typo in the kit must not be able to strand the event");
    }

    @Test
    void anUnknownMaterialAlongsideGoodOnesIsJustSkipped() {
        harness.mainConfig.set("starting_kit.items", List.of(
                Map.of("material", "OAK_LOG", "amount", 4),
                Map.of("material", "NOT_A_REAL_ITEM", "amount", 4)));

        kit.giveIfOwed(player);

        assertEquals(4, held(Material.OAK_LOG));
    }

    @Test
    void theFallbackAlwaysContainsEnoughToReachAPickaxe() {
        harness.mainConfig.set("starting_kit.items", List.of());
        kit.giveIfOwed(player);

        // Three planks make a table, two planks plus two sticks make a wooden pickaxe.
        // One log is four planks, so anything from two logs up is enough.
        assertTrue(held(Material.OAK_LOG) >= 2,
                "the fallback must cover a crafting table AND a pickaxe");
    }

    // ------------------------------------------------------------- switches

    @Test
    void theKitCanBeTurnedOff() {
        configureKit();
        harness.mainConfig.set("starting_kit.enabled", false);

        assertFalse(kit.giveIfOwed(player));
        assertEquals(0, held(Material.OAK_LOG));
    }

    @Test
    void resetLetsAFreshEventIssueKitsAgain() {
        configureKit();
        kit.giveIfOwed(player);

        kit.reset();

        assertFalse(kit.hasReceived(player.getUniqueId()));
        assertTrue(kit.giveIfOwed(player));
    }

    @Test
    void aNullPlayerIsHandledQuietly() {
        assertFalse(kit.giveIfOwed(null));
    }

    /** The fallback list is shared by every player, so handing out the originals drains it. */
    @Test
    void theFallbackKitIsCopiedForEachPlayer() throws Exception {
        var method = StartingKit.class.getDeclaredMethod("fallback");
        method.setAccessible(true);
        @SuppressWarnings("unchecked")
        var first = (java.util.List<org.bukkit.inventory.ItemStack>) method.invoke(null);
        first.forEach(stack -> stack.setAmount(0));

        @SuppressWarnings("unchecked")
        var second = (java.util.List<org.bukkit.inventory.ItemStack>) method.invoke(null);

        assertTrue(second.stream().allMatch(stack -> stack.getAmount() > 0));
    }
}
