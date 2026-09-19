package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * What the hub protects, and - much more importantly - what it does not.
 *
 * <p>The obvious implementation of "stop players mining the hub" is a radius around it, and on this
 * event that would be a disaster rather than a bug. The starting border is sixteen blocks across,
 * so a bubble wide enough to cover a radius-4 platform covers most of the chunk the entire server
 * is standing in - and tier 1 asks for cobblestone and dirt, which players would then be unable to
 * mine. The event would lock on its first evening with no message explaining why.
 *
 * <p>So the tests that matter here are the negative ones.
 */
class HubProtectionTest {

    private static final int HUB_X = 100;
    private static final int HUB_Y = 70;
    private static final int HUB_Z = -40;

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private HubBuilding hub;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);
        harness.mainConfig.set("worlds.overworld", "world");
        harness.mainConfig.set("hub.platform_radius", 4);
        when(harness.plugin.overworld()).thenReturn(world);

        // Persisted as if a previous boot had placed it.
        harness.stateStore.set("hub.placed", true);
        harness.stateStore.set("hub.x", HUB_X);
        harness.stateStore.set("hub.y", HUB_Y);
        harness.stateStore.set("hub.z", HUB_Z);

        hub = new HubBuilding(harness.plugin, harness.stateStore);
        hub.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Location at(int dx, int dy, int dz) {
        return new Location(world, HUB_X + dx, HUB_Y + dy, HUB_Z + dz);
    }

    // --------------------------------------------------------------- protected

    @Test
    void theFloorUnderTheHubIsProtected() {
        assertTrue(hub.isPlatform(at(0, -1, 0)));
        assertTrue(hub.isPlatform(at(3, -1, 0)));
        assertTrue(hub.isPlatform(at(0, -1, -4)));
        assertTrue(hub.isPlatform(at(2, -1, 2)));
    }

    // ----------------------------------------------------------- NOT protected

    @Test
    void theGroundBesideTheHubIsNotProtected() {
        // Five blocks out, inside a sixteen-wide border: this is where tier 1 gets mined from.
        assertFalse(hub.isPlatform(at(5, -1, 0)));
        assertFalse(hub.isPlatform(at(0, -1, 6)));
        assertFalse(hub.isPlatform(at(4, -1, 4)));
    }

    @Test
    void theGroundUnderTheHubIsNotProtected() {
        // One layer only. Digging down from beside the platform, or straight through the middle of
        // the starting chunk, has to stay possible - there is nowhere else to get stone.
        assertFalse(hub.isPlatform(at(0, -2, 0)));
        assertFalse(hub.isPlatform(at(0, -8, 0)));
    }

    @Test
    void theAirAboveTheHubIsNotProtected() {
        assertFalse(hub.isPlatform(at(0, 0, 0)));
        assertFalse(hub.isPlatform(at(0, 3, 0)));
    }

    @Test
    void anotherWorldIsNotProtected() {
        World other = server.addSimpleWorld("nether");
        assertFalse(hub.isPlatform(new Location(other, HUB_X, HUB_Y - 1, HUB_Z)));
    }

    @Test
    void nothingIsProtectedBeforeAHubIsPlaced() {
        HubBuilding unplaced = new HubBuilding(harness.plugin, harness.reopenState());
        harness.stateStore.set("hub.placed", false);
        harness.stateStore.save();
        HubBuilding fresh = new HubBuilding(harness.plugin, harness.reopenState());
        fresh.load();

        assertFalse(fresh.isPlatform(at(0, -1, 0)));
        assertFalse(unplaced.isPlatform(at(0, -1, 0)));
    }

    @Test
    void protectionCanBeTurnedOff() {
        harness.mainConfig.set("hub.protect_platform", false);

        assertFalse(hub.isPlatform(at(0, -1, 0)));
    }
}
