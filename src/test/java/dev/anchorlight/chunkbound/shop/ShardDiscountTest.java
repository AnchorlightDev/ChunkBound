package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.shard.BorderShard;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.stonelib.shop.ShopEntry;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What a Border Shard actually costs when the anti-deadlock valve has discounted it.
 *
 * <p>The valve exists to break a stall: when a shard tier has been waiting too long, shards get
 * cheaper and commoner so the ladder can move again. It was worth nothing. StoneLib's
 * {@code ShopView} charged {@code entry.price()} - the static number in shop.yml - while
 * ChunkBound computed the discount privately, so the discount only ever reached the menu lore and
 * the chat messages. The charge stayed at the full config price.
 *
 * <p>The seam is now {@code ShopContext.price(ShopEntry)}, which the engine uses for the quote and
 * the charge alike. These tests drive the same order {@code ShopView.purchase} does, so a
 * regression in either half shows up here.
 *
 * <p>What that looked like in play: the shard discounted from 400 to 200, a player holding 309,
 * and the server answering <em>"Border Shard costs 200. You have 309."</em> while refusing the
 * sale. The message is not wrong about either number; it is quoting the discounted price and the
 * real balance, and the 400 that actually failed the check is invisible.
 */
class ShardDiscountTest {

    /** shop.yml's static price for the shard entry, which is what StoneLib offers up. */
    private static final int CONFIG_PRICE = 400;
    /** What the valve brings it down to at the shipped 0.5 multiplier. */
    private static final int DISCOUNTED = 200;
    /** Ry's balance in the report: enough for the discount, not enough for the config price. */
    private static final int BALANCE = 309;

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private PointsManager points;
    private ShopService shop;
    private PlayerMock player;

    private static ShopEntry entry(String id, String action, int price) {
        return new ShopEntry(id, id, List.<String>of(), org.bukkit.Material.AMETHYST_SHARD, 1,
                price, action, Map.<String, String>of(), ShopEntry.UNLIMITED, null);
    }

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);
        player = server.addPlayer();

        YamlStore pointsStore = new YamlStore(
                tempDir.resolve("points.yml").toFile(), java.util.logging.Logger.getLogger("t"), 1);
        pointsStore.load();
        points = new PointsManager(harness.plugin, pointsStore);
        when(harness.plugin.points()).thenReturn(points);

        // Live, so refuse() lets the purchase through to the charge.
        EventSchedule schedule = mock(EventSchedule.class);
        when(schedule.live()).thenReturn(true);
        when(harness.plugin.schedule()).thenReturn(schedule);

        // The valve is tripped, so the shard is half price.
        harness.shopConfig.set("shard_price", CONFIG_PRICE);
        harness.tiersConfig.set("shard_valve.price_multiplier", 0.5);
        BorderShard shards = mock(BorderShard.class);
        when(shards.price()).thenReturn(DISCOUNTED);
        when(harness.plugin.shards()).thenReturn(shards);

        YamlStore shopStore = new YamlStore(
                tempDir.resolve("shop.yml").toFile(), java.util.logging.Logger.getLogger("t"), 1);
        shopStore.load();
        shop = new ShopService(harness.plugin, shopStore);

        points.set(player.getUniqueId(), BALANCE);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** The order ShopView.purchase uses: resolve the price through the hook, then charge it. */
    private boolean buy(Player buyer, ShopEntry target) {
        shop.refuse(buyer, target);
        return shop.trySpend(buyer, shop.price(target));
    }

    @Test
    void aDiscountedShardIsAffordableAtTheDiscountedPrice() {
        assertTrue(buy(player, entry("border_shard", "SHARD", CONFIG_PRICE)),
                "309 points must buy a shard the valve has discounted to 200 - refusing it is the"
                        + " valve failing to do the one thing it exists for");
    }

    @Test
    void theBuyerIsChargedTheDiscountNotTheConfigPrice() {
        buy(player, entry("border_shard", "SHARD", CONFIG_PRICE));

        assertEquals(BALANCE - DISCOUNTED, points.balance(player.getUniqueId()),
                "the price quoted in the menu and the receipt has to be the price taken");
    }

    @Test
    void anOrdinaryEntryStillCostsExactlyWhatConfigSays() {
        points.set(player.getUniqueId(), 500);

        assertTrue(buy(player, entry("bread", "ITEM", 120)));

        assertEquals(380, points.balance(player.getUniqueId()),
                "only SHARD entries are dynamically priced; everything else must be untouched");
    }

    @Test
    void aRefundGivesBackWhatWasActuallyTaken() {
        ShopEntry shard = entry("border_shard", "SHARD", CONFIG_PRICE);
        buy(player, shard);
        assertEquals(BALANCE - DISCOUNTED, points.balance(player.getUniqueId()));

        // What ShopView does when delivery fails: refunds the same number it charged.
        shop.refund(player, shop.price(shard));

        assertEquals(BALANCE, points.balance(player.getUniqueId()),
                "refunding the config price for a discounted shard would mint 200 points");
    }

    @Test
    void theHookQuotesTheDiscountForAShardAndConfigForEverythingElse() {
        assertEquals(DISCOUNTED, shop.price(entry("border_shard", "SHARD", CONFIG_PRICE)),
                "the engine reads this for both the quote and the charge");
        assertEquals(120, shop.price(entry("bread", "ITEM", 120)));
    }

    /** Stock is one-per-event gear. Writing it only at shutdown meant a crash restocked the shelf. */
    @Test
    void sellingLimitedStockIsWrittenStraightAway() {
        ShopEntry axe = new ShopEntry("war_axe", "War Axe", List.<String>of(),
                org.bukkit.Material.IRON_AXE, 1, 100, "ITEM", Map.<String, String>of(), 3, null);
        assertTrue(shop.stock().tryTake(axe));

        shop.onOutcome(player, axe,
                dev.anchorlight.stonelib.shop.ShopContext.Outcome.PURCHASED, null);

        YamlStore afterCrash = new YamlStore(
                tempDir.resolve("shop.yml").toFile(), java.util.logging.Logger.getLogger("t"), 1);
        afterCrash.load();
        assertEquals(1, afterCrash.getInt("shop_stock.war_axe", 0));
    }
}
