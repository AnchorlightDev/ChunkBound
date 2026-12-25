package dev.anchorlight.chunkbound.util;

import dev.anchorlight.chunkbound.boss.BossManager;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.worldevent.WorldEvent;
import dev.anchorlight.chunkbound.worldevent.WorldEventManager;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The stray sweep.
 *
 * <p>Event and boss mobs are spawned non-despawning on purpose, and the only thing that removes
 * them is an in-memory list of ids. A restart throws that list away and leaves the mobs standing,
 * which over a multi-day event is what turns "a few leftovers" into a server ticking hundreds of
 * immortal mobs inside a small border. These pin the two halves that have to both hold: a leftover
 * is removed, and a mob something is still using is not.
 */
class StraySweeperTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private World world;
    private StraySweeper sweeper;

    /** A do-nothing event, so an entity can be tracked against something actually running. */
    private static final class TestEvent extends WorldEvent {

        TestEvent(dev.anchorlight.chunkbound.ChunkBoundPlugin plugin) {
            super(plugin, "test_event");
        }

        @Override
        protected void begin(Location where) {
        }

        @Override
        protected void end() {
        }

        void trackEntity(Entity entity) {
            track(entity);
        }
    }

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);
        when(harness.plugin.overworld()).thenReturn(world);
        sweeper = new StraySweeper(harness.plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Entity spawn() {
        return world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
    }

    private void tagAsEvent(Entity entity, String id) {
        entity.getPersistentDataContainer()
                .set(WorldEvent.eventKey(harness.plugin), PersistentDataType.STRING, id);
    }

    private void tagAsBoss(Entity entity, String id) {
        entity.getPersistentDataContainer()
                .set(BossManager.bossKey(harness.plugin), PersistentDataType.STRING, id);
    }

    @Test
    void anEventMobNoRunningEventOwnsIsRemoved() {
        Entity leftover = spawn();
        tagAsEvent(leftover, "mob_wave");

        sweeper.sweepLoaded();

        assertTrue(leftover.isDead() || !leftover.isValid(),
                "a tagged mob that no running event claims is a restart leftover and must go");
    }

    @Test
    void aBossMobNoLiveFightOwnsIsRemoved() {
        Entity leftover = spawn();
        tagAsBoss(leftover, "hollow_king");

        sweeper.sweepLoaded();

        assertTrue(leftover.isDead() || !leftover.isValid(),
                "a boss is persistent and never despawns, so a restart strands it permanently");
    }

    @Test
    void anUntaggedMobIsNeverTouched() {
        Entity mob = spawn();

        sweeper.sweepLoaded();

        assertFalse(mob.isDead() || !mob.isValid(),
                "the sweep must only ever remove what this plugin stamped");
    }

    @Test
    void aMobTheRunningEventIsStillUsingIsSpared() {
        TestEvent event = new TestEvent(harness.plugin);
        event.start(null);

        Entity inUse = spawn();
        event.trackEntity(inUse);

        WorldEventManager manager = mock(WorldEventManager.class);
        when(manager.all()).thenReturn(List.of(event));
        when(harness.plugin.worldEvents()).thenReturn(manager);

        sweeper.sweepLoaded();

        assertFalse(inUse.isDead() || !inUse.isValid(),
                "sweeping a mob out from under a live event would break the event it belongs to");
    }

    @Test
    void theSameMobIsRemovedOnceItsEventHasStopped() {
        TestEvent event = new TestEvent(harness.plugin);
        event.start(null);

        Entity mob = spawn();
        event.trackEntity(mob);

        WorldEventManager manager = mock(WorldEventManager.class);
        when(manager.all()).thenReturn(List.of(event));
        when(harness.plugin.worldEvents()).thenReturn(manager);

        // Not event.stop(): that removes its own entities. This is the restart case, where the
        // event is gone and the mob it spawned is still standing.
        Entity stranded = spawn();
        tagAsEvent(stranded, "test_event");

        sweeper.sweepLoaded();

        assertTrue(stranded.isDead() || !stranded.isValid(),
                "an id no running event tracks is a leftover even when that event id is known");
    }

    @Test
    void aLeftoverIsRemovedWhenItsEntitiesLoadLater() {
        Entity leftover = spawn();
        tagAsEvent(leftover, "mob_wave");
        Entity cow = spawn();

        // What arrives is the event's list. The chunk itself may still report nothing.
        org.bukkit.Chunk chunk = mock(org.bukkit.Chunk.class);
        when(chunk.getEntities()).thenReturn(new Entity[0]);
        when(chunk.getWorld()).thenReturn(world);
        sweeper.onEntitiesLoad(new org.bukkit.event.world.EntitiesLoadEvent(
                chunk, List.of(leftover, cow)));

        assertTrue(leftover.isDead() || !leftover.isValid());
        assertFalse(cow.isDead() || !cow.isValid());
    }
}
