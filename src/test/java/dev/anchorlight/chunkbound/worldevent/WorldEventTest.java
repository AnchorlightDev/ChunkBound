package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * The world-event base class: lifecycle, and the block bookkeeping that stops a demolition
 * becoming a crater.
 *
 * <p>The block tracking is the ChunkBound-specific part of this class and the part worth pinning
 * down. RuinRun demolishes its tower by clearing a cuboid, which is exactly right on a superflat
 * map and would take the hillside plus any nearby player builds on generated terrain.
 */
class WorldEventTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private World world;

    /** A do-nothing event, so the base class can be exercised on its own. */
    private static final class TestEvent extends WorldEvent {

        private final List<Runnable> onBegin = new ArrayList<>();
        int beginCount;
        int endCount;

        TestEvent(dev.anchorlight.chunkbound.ChunkBoundPlugin plugin) {
            super(plugin, "test_event");
        }

        @Override
        protected void begin(Location where) {
            beginCount++;
            onBegin.forEach(Runnable::run);
        }

        @Override
        protected void end() {
            endCount++;
        }

        void whenStarted(Runnable action) {
            onBegin.add(action);
        }

        // Exposed for the test; protected on the base so only subclasses may touch them.
        void place(Block block, Material material) {
            setTracked(block, material);
        }

        void keep() {
            keepBlocks();
        }

        void trackEntity(Entity entity) {
            track(entity);
        }

        int tracked() {
            return trackedBlockCount();
        }

        boolean roomFor(double minFromHub, double footprint) {
            return borderHasRoomFor(minFromHub, footprint);
        }
    }

    private TestEvent event;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);
        when(harness.plugin.overworld()).thenReturn(world);

        event = new TestEvent(harness.plugin);

        WorldEventManager manager = new WorldEventManager(harness.plugin);
        when(harness.plugin.worldEvents()).thenReturn(manager);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Block block(int x, int y, int z) {
        return world.getBlockAt(x, y, z);
    }

    // ---------------------------------------------------------------- room

    /*
     * A meteor cratered the hub and set the platform on fire during a live test, and nothing threw
     * or logged. Terrain.randomInsideBorder clamps its keep-out distance to the border radius -
     * correct in isolation, and it means the keep-out quietly stops existing once the border is
     * small. Inside the one-chunk starting ring the usable radius is 2, so min_distance_from_hub
     * of 32 clamped to 2 and every placement landed on the hub.
     */

    @Test
    void theOneChunkBorderHasNoRoomForAnythingKeptAwayFromTheHub() {
        world.getWorldBorder().setSize(16);

        assertFalse(event.roomFor(32.0, 12.5),
                "a 16-wide border cannot hold a meteor 32 blocks from the hub");
        assertFalse(event.roomFor(50.0, 8.0),
                "nor a spawner tower 50 blocks away");
    }

    @Test
    void aBorderJustWideEnoughForTheKeepOutStillHasNoRoomForTheFootprint() {
        // Usable radius is size/2 - 6. At 76 that is 32: exactly the keep-out, and nothing spare
        // for the crater and its ejecta, which is what would reach back to the hub.
        world.getWorldBorder().setSize(76);

        assertTrue(event.roomFor(32.0, 0.0));
        assertFalse(event.roomFor(32.0, 12.5));
    }

    @Test
    void aWideBorderHasRoom() {
        world.getWorldBorder().setSize(256);

        assertTrue(event.roomFor(32.0, 12.5));
        assertTrue(event.roomFor(50.0, 8.0));
    }

    // -------------------------------------------------------------- lifecycle

    @Test
    void startingRunsBeginOnce() {
        assertTrue(event.start(null));

        assertTrue(event.running());
        assertEquals(1, event.beginCount);
    }

    /**
     * The guard that stops an event capturing its own forced state as the thing to restore. Fog
     * and the blood moon both save the time of day before forcing night; a second begin() would
     * save the already-forced night and leave the world permanently dark.
     */
    @Test
    void anEventCannotStartTwice() {
        assertTrue(event.start(null));

        assertFalse(event.start(null));
        assertEquals(1, event.beginCount);
    }

    @Test
    void stoppingRunsEndOnceAndIsSafeToRepeat() {
        event.start(null);

        event.stop();
        event.stop();

        assertFalse(event.running());
        assertEquals(1, event.endCount);
    }

    @Test
    void stoppingSomethingThatNeverStartedDoesNothing() {
        event.stop();

        assertEquals(0, event.endCount);
        assertFalse(event.running());
    }

    @Test
    void aBeginThatThrowsStopsRatherThanLeavingTheEventStuckRunning() {
        TestEvent thrower = new TestEvent(harness.plugin);
        thrower.whenStarted(() -> {
            throw new IllegalStateException("boom");
        });

        assertFalse(thrower.start(null));
        assertFalse(thrower.running(), "a failed start must not leave the event marked running");
    }

    // ---------------------------------------------------------- block tracking

    @Test
    void trackedBlocksAreRestoredExactly() {
        block(10, 64, 10).setType(Material.GRASS_BLOCK);
        block(11, 64, 10).setType(Material.OAK_LOG);

        event.start(null);
        event.place(block(10, 64, 10), Material.COBBLESTONE);
        event.place(block(11, 64, 10), Material.AIR);
        assertEquals(Material.COBBLESTONE, block(10, 64, 10).getType());
        assertEquals(Material.AIR, block(11, 64, 10).getType());

        event.stop();

        assertEquals(Material.GRASS_BLOCK, block(10, 64, 10).getType());
        assertEquals(Material.OAK_LOG, block(11, 64, 10).getType(),
                "an AIR write must still restore what was there");
    }

    /**
     * The scenario the tracking exists for: a structure built into terrain, next to something a
     * player made. Demolishing it must take the structure and nothing else.
     */
    @Test
    void demolishingRestoresTerrainAndLeavesPlayerBuildsAlone() {
        // A hillside.
        for (int y = 60; y <= 66; y++) {
            block(0, y, 0).setType(Material.STONE);
        }
        // Something a player built beside it, which the event never touches.
        block(5, 64, 5).setType(Material.DIAMOND_BLOCK);

        event.start(null);
        for (int y = 60; y <= 70; y++) {
            event.place(block(0, y, 0), Material.COBBLESTONE);
        }
        event.stop();

        for (int y = 60; y <= 66; y++) {
            assertEquals(Material.STONE, block(0, y, 0).getType(),
                    "the hillside at y=" + y + " was not put back");
        }
        for (int y = 67; y <= 70; y++) {
            assertEquals(Material.AIR, block(0, y, 0).getType(),
                    "the air above the hill at y=" + y + " was not put back");
        }
        assertEquals(Material.DIAMOND_BLOCK, block(5, 64, 5).getType(),
                "an untouched player build must survive the demolition");
    }

    @Test
    void aBlockWrittenTwiceRestoresThroughItsOwnHistory() {
        block(3, 64, 3).setType(Material.GRASS_BLOCK);

        event.start(null);
        event.place(block(3, 64, 3), Material.COBBLESTONE);
        event.place(block(3, 64, 3), Material.STONE_BRICKS);
        event.stop();

        assertEquals(Material.GRASS_BLOCK, block(3, 64, 3).getType(),
                "restoring in the wrong order would leave the intermediate block");
    }

    @Test
    void writingTheSameMaterialIsNotTracked() {
        block(4, 64, 4).setType(Material.STONE);

        event.start(null);
        event.place(block(4, 64, 4), Material.STONE);

        assertEquals(0, event.tracked(), "a no-op write should not consume a restore slot");
    }

    @Test
    void keepingBlocksLeavesThemInPlace() {
        block(7, 64, 7).setType(Material.GRASS_BLOCK);

        event.start(null);
        event.place(block(7, 64, 7), Material.MAGMA_BLOCK);
        event.keep();
        event.stop();

        assertEquals(Material.MAGMA_BLOCK, block(7, 64, 7).getType(),
                "a change meant to be permanent, like a meteor crater, must survive");
    }

    @Test
    void trackedBlockCountReflectsWhatIsOutstanding() {
        event.start(null);
        assertEquals(0, event.tracked());

        event.place(block(1, 64, 1), Material.COBBLESTONE);
        event.place(block(2, 64, 1), Material.COBBLESTONE);
        assertEquals(2, event.tracked());

        event.stop();
        assertEquals(0, event.tracked());
    }

    // --------------------------------------------------------- entity tracking

    @Test
    void trackedEntitiesAreRemovedOnStop() {
        event.start(null);
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        event.trackEntity(zombie);

        event.stop();

        assertTrue(zombie.isDead() || !zombie.isValid(),
                "an event that spawns mobs and does not remove them is a slow leak");
    }

    @Test
    void aTrackedEntityIsTaggedSoAStrayCanBeIdentifiedLater() {
        event.start(null);
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        event.trackEntity(zombie);

        String tag = zombie.getPersistentDataContainer().get(
                WorldEvent.eventKey(harness.plugin),
                org.bukkit.persistence.PersistentDataType.STRING);

        assertEquals("test_event", tag);
    }

    // ------------------------------------------------------- containers

    @Test
    void aChestAnEventReplacedComesBackWithItsContents() {
        Block block = world.getBlockAt(5, 64, 5);
        block.setType(Material.CHEST);
        var chest = (org.bukkit.block.Chest) block.getState();
        chest.getSnapshotInventory()
                .addItem(new org.bukkit.inventory.ItemStack(Material.DIAMOND, 7));
        chest.update();
        assertTrue(((org.bukkit.block.Chest) block.getState()).getInventory()
                .contains(Material.DIAMOND, 7), "the chest was never filled");

        event.start(null);
        event.place(block, Material.STONE);
        event.stop();

        assertEquals(Material.CHEST, block.getType());
        assertTrue(((org.bukkit.block.Chest) block.getState()).getInventory()
                .contains(Material.DIAMOND, 7), "the chest came back empty");
    }

    @Test
    void theMeteorLeavesAnythingThatHoldsItemsAlone() {
        Block block = world.getBlockAt(6, 64, 6);
        for (Material material : new Material[]{Material.FURNACE, Material.HOPPER,
                Material.RED_SHULKER_BOX, Material.BARREL}) {
            block.setType(material);
            assertTrue(MeteorEvent.protectedBlock(block), material + " would be deleted");
        }
        block.setType(Material.STONE);
        assertFalse(MeteorEvent.protectedBlock(block));
    }

    // ------------------------------------------------------- the Reflection

    @Test
    void aReflectionCanBeShotByItsOwnerAndNobodyElse() {
        ReflectionEvent reflection = org.mockito.Mockito.spy(new ReflectionEvent(harness.plugin));
        var owner = server.addPlayer();
        var other = server.addPlayer();
        Entity target = world.spawnEntity(new Location(world, 0, 64, 0),
                org.bukkit.entity.EntityType.ZOMBIE);
        org.mockito.Mockito.doReturn(owner.getUniqueId()).when(reflection).ownerOf(target);
        var arrow = org.mockito.Mockito.mock(org.bukkit.entity.Arrow.class);

        when(arrow.getShooter()).thenReturn(owner);
        assertTrue(reflection.canDamage(target, arrow));
        when(arrow.getShooter()).thenReturn(other);
        assertFalse(reflection.canDamage(target, arrow));
    }
}
