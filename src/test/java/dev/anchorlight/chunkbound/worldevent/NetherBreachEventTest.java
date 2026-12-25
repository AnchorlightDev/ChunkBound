package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.stonelib.display.ProgressBars;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * That a breach spawns the mobs its config asks for.
 *
 * <p>The world is a plain mock because MockBukkit does not implement everything a breach does.
 */
class NetherBreachEventTest {

    @TempDir
    Path tempDir;

    private World world;
    private NetherBreachEvent breach;
    private PluginHarness harness;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        world = mock(World.class);
        when(world.spawnEntity(any(Location.class), any(EntityType.class))).thenAnswer(call -> {
            LivingEntity mob = mock(LivingEntity.class);
            when(mob.getUniqueId()).thenReturn(UUID.randomUUID());
            when(mob.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
            return mob;
        });
        harness = new PluginHarness(tempDir);
        when(harness.plugin.overworld()).thenReturn(world);
        when(harness.plugin.bars()).thenReturn(mock(ProgressBars.class));
        when(harness.plugin.worldEvents()).thenReturn(mock(WorldEventManager.class));
        harness.eventsConfig.set("nether_breach.mobs_min", 5);
        harness.eventsConfig.set("nether_breach.mobs_max", 5);
        breach = new NetherBreachEvent(harness.plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void theConfiguredMobIsWhatComesThrough() {
        harness.eventsConfig.set("nether_breach.mobs",
                List.of(Map.of("material", "BLAZE", "min", 1, "max", 1, "weight", 1)));

        assertTrue(breach.start(new Location(world, 0, 5, 0)));

        verify(world, times(5)).spawnEntity(any(Location.class), eq(EntityType.BLAZE));
        verify(world, never()).spawnEntity(any(Location.class), eq(EntityType.ZOMBIFIED_PIGLIN));
    }
}
