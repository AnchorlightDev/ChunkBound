package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The answer a bought supply drop gives the shop, which refunds the buyer when it is false. */
class SupplyDropEventTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private SupplyDropEvent drop;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);
        harness.eventsConfig.set("supply_drop.loot",
                List.of(Map.of("material", "BREAD", "min", 1, "max", 1, "weight", 1)));
        when(harness.plugin.worldEvents()).thenReturn(mock(WorldEventManager.class));
        drop = new SupplyDropEvent(harness.plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private World worldMadeOf(Material material) {
        WorldMock world = new WorldMock(material, 4);
        server.addWorld(world);
        when(harness.plugin.overworld()).thenReturn(world);
        return world;
    }

    @Test
    void aDropWithNowhereToLandIsNotDelivered() {
        World sea = worldMadeOf(Material.WATER);

        assertFalse(drop.dropAt(new Location(sea, 0, 5, 0), "Buyer"),
                "the shop must hear that nothing landed, or it keeps the points");
        assertFalse(drop.running());
    }

    @Test
    void aDropOnSolidGroundIsDelivered() {
        World land = worldMadeOf(Material.STONE);

        assertTrue(drop.dropAt(new Location(land, 0, 5, 0), "Buyer"));
        int top = land.getHighestBlockYAt(0, 0);
        assertEquals(Material.CHEST, land.getBlockAt(0, top, 0).getType());
    }
}
