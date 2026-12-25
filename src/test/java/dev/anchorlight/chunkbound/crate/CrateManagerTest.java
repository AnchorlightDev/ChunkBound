package dev.anchorlight.chunkbound.crate;

import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.shop.ShopService;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.stonelib.shop.ShopEntry;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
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
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What opening a crate costs, by each of the two ways to buy one. */
class CrateManagerTest {

    @TempDir
    Path tempDir;

    private PluginHarness harness;
    private PointsManager points;
    private CrateManager crates;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        ServerMock server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);
        YamlConfiguration config = new YamlConfiguration();
        config.set("tiers.common.name", "Common");
        config.set("tiers.common.cost", 8);
        when(harness.configs.crates()).thenReturn(config);
        YamlStore store = new YamlStore(tempDir.resolve("points.yml").toFile(),
                Logger.getLogger("t"), 1);
        store.load();
        points = new PointsManager(harness.plugin, store);
        when(harness.plugin.points()).thenReturn(points);
        EventSchedule schedule = mock(EventSchedule.class);
        when(schedule.live()).thenReturn(true);
        when(harness.plugin.schedule()).thenReturn(schedule);
        crates = new CrateManager(harness.plugin);
        crates.reload();
        when(harness.plugin.crates()).thenReturn(crates);
        player = server.addPlayer();
        points.set(player.getUniqueId(), 20);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void aCrateFromTheCommandIsChargedOnce() {
        assertTrue(crates.purchaseAndOpen(player, "common"));

        assertEquals(12, points.balance(player.getUniqueId()));
    }

    /** The order ShopView uses: charge first, then deliver. */
    @Test
    void aCrateFromTheShopIsChargedOnceToo() {
        YamlStore store = new YamlStore(tempDir.resolve("shop-state.yml").toFile(),
                Logger.getLogger("t"), 1);
        store.load();
        ShopService shop = new ShopService(harness.plugin, store);
        ShopEntry entry = new ShopEntry("crate_common", "Common", List.<String>of(),
                Material.CHEST, 1, 8, "CRATE", Map.of("tier", "common"),
                ShopEntry.UNLIMITED, null);

        assertTrue(shop.trySpend(player, shop.price(entry)));
        assertTrue(shop.deliver(player, entry));

        assertEquals(12, points.balance(player.getUniqueId()));
    }

    @Test
    void anUnknownTierIsRefusedSoTheShopCanRefundIt() {
        assertFalse(crates.openPaid(player, "nonsense"));
    }
}
