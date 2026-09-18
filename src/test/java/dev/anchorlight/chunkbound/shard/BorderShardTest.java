package dev.anchorlight.chunkbound.shard;

import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.GateState;
import dev.anchorlight.chunkbound.tier.GateManager;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Border Shard.
 *
 * <p>This item opens border tiers, so the thing worth proving is that it is identified by its
 * persistent tag and by nothing else: a renamed shard is still a shard, and a plain amethyst shard
 * dressed up to look like one is not.
 */
class BorderShardTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private BorderShard shards;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);

        GateManager gates = mock(GateManager.class);
        when(gates.shardValveTripped()).thenReturn(false);
        when(harness.plugin.gates()).thenReturn(gates);

        shards = new BorderShard(harness.plugin);
        when(harness.plugin.shards()).thenReturn(shards);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    // ---------------------------------------------------------------- identity

    @Test
    void aBuiltShardIsRecognised() {
        ItemStack shard = shards.item();

        assertTrue(shards.is(shard));
        assertEquals(Material.AMETHYST_SHARD, shard.getType());
        assertEquals(1, shard.getAmount());
    }

    @Test
    void aPlainAmethystShardIsNotAShard() {
        assertFalse(shards.is(new ItemStack(Material.AMETHYST_SHARD)));
        assertFalse(shards.is(new ItemStack(Material.AMETHYST_SHARD, 64)));
    }

    /**
     * The reason the tag exists. A name-matched key is one anvil away from being forged, and the
     * item that opens a border tier is the last thing that should be forgeable.
     */
    @Test
    void anAmethystShardRenamedToLookLikeOneIsNotAShard() {
        ItemStack impostor = new ItemStack(Material.AMETHYST_SHARD);
        ItemMeta meta = impostor.getItemMeta();
        meta.displayName(Component.text("Border Shard"));
        impostor.setItemMeta(meta);

        assertFalse(shards.is(impostor), "a shard must not be forgeable with a rename");
    }

    @Test
    void arenamedRealShardIsStillAShard() {
        ItemStack shard = shards.item();
        ItemMeta meta = shard.getItemMeta();
        meta.displayName(Component.text("my lucky rock"));
        shard.setItemMeta(meta);

        assertTrue(shards.is(shard), "renaming a real shard must not destroy it");
    }

    @Test
    void identifyingIsNullSafeForTheArbitraryStacksThatArriveFromInventories() {
        assertFalse(shards.is(null));
        assertFalse(shards.is(new ItemStack(Material.AIR)));
        assertFalse(shards.is(new ItemStack(Material.STONE)));
    }

    @Test
    void anUnknownConfiguredMaterialFallsBackRatherThanThrowing() {
        harness.tiersConfig.set("shard.material", "NOT_A_REAL_ITEM");

        ItemStack shard = shards.item();

        assertEquals(Material.AMETHYST_SHARD, shard.getType());
        assertTrue(shards.is(shard));
    }

    // -------------------------------------------------------------- inventory

    @Test
    void countingFindsShardsAcrossTheInventory() {
        Player player = server.addPlayer();
        player.getInventory().addItem(shards.item(2));
        player.getInventory().addItem(new ItemStack(Material.AMETHYST_SHARD, 16));
        player.getInventory().addItem(shards.item());

        assertEquals(3, shards.countHeld(player), "plain shards must not be counted");
    }

    @Test
    void consumingTakesExactlyOne() {
        Player player = server.addPlayer();
        player.getInventory().addItem(shards.item(3));

        assertTrue(shards.consumeOne(player));

        assertEquals(2, shards.countHeld(player));
    }

    @Test
    void consumingTheLastShardEmptiesTheSlot() {
        Player player = server.addPlayer();
        player.getInventory().addItem(shards.item());

        assertTrue(shards.consumeOne(player));

        assertEquals(0, shards.countHeld(player));
    }

    /**
     * Walking the inventory rather than calling removeItem is deliberate: a tagged shard is not
     * equal to a plain amethyst shard, so removeItem with a freshly built stack can silently match
     * nothing while the caller believes the shard was consumed.
     */
    @Test
    void consumingDoesNotTakeAPlainAmethystShardInstead() {
        Player player = server.addPlayer();
        player.getInventory().addItem(new ItemStack(Material.AMETHYST_SHARD, 8));

        assertFalse(shards.consumeOne(player), "there is no real shard to consume");

        assertEquals(8, player.getInventory().getItem(0).getAmount(),
                "the plain shards must be left alone");
    }

    @Test
    void consumingFromAnEmptyInventoryReportsFailure() {
        assertFalse(shards.consumeOne(server.addPlayer()));
    }

    // ------------------------------------------------------------- valve price

    @Test
    void thePriceIsTheBaseWhileTheValveIsClosed() {
        harness.shopConfig.set("shard_price", 600);

        assertEquals(600, shards.price());
    }

    @Test
    void theValveDiscountsThePriceAndRaisesTheCrateWeight() {
        harness.shopConfig.set("shard_price", 600);
        harness.tiersConfig.set("shard_valve.price_multiplier", 0.5);
        harness.tiersConfig.set("shard_valve.crate_weight_multiplier", 3.0);

        GateManager tripped = mock(GateManager.class);
        when(tripped.shardValveTripped()).thenReturn(true);
        when(harness.plugin.gates()).thenReturn(tripped);

        assertEquals(300, shards.price());
        assertEquals(0.18, shards.crateWeight(0.06), 0.0001);
    }

    @Test
    void theDiscountedPriceNeverReachesZero() {
        harness.shopConfig.set("shard_price", 1);
        harness.tiersConfig.set("shard_valve.price_multiplier", 0.0);

        GateManager tripped = mock(GateManager.class);
        when(tripped.shardValveTripped()).thenReturn(true);
        when(harness.plugin.gates()).thenReturn(tripped);

        assertTrue(shards.price() >= 1, "a free shard would make the item meaningless");
    }

    @Test
    void theGateStateEnumStillDistinguishesTheShardWait() {
        // Guards the tag the shop uses to hide the shard entry when nothing wants one.
        assertTrue(GateState.SHARD_AWAITED.stageTwoLive());
        assertFalse(GateState.FILLING.stageTwoLive());
    }
}
