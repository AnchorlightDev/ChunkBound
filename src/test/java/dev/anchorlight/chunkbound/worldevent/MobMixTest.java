package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.MagmaCube;
import org.bukkit.event.entity.SlimeSplitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The breach's mob list, and the one mob on it that needs a rule of its own. */
class MobMixTest {

    @TempDir
    Path tempDir;

    private final Logger logger = Logger.getLogger("MobMixTest");
    private ServerMock server;

    @BeforeEach
    void setUp() {
        logger.setLevel(Level.OFF);
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void everyMobInTheShippedConfigCanBePicked() throws IOException {
        YamlConfiguration events;
        try (var in = new InputStreamReader(
                getClass().getClassLoader().getResourceAsStream("events.yml"),
                StandardCharsets.UTF_8)) {
            events = YamlConfiguration.loadConfiguration(in);
        }
        MobMix mix = MobMix.from(events.getMapList("nether_breach.mobs"), logger);
        Random random = new Random(1);
        Set<EntityType> seen = EnumSet.noneOf(EntityType.class);
        for (int i = 0; i < 2000; i++) {
            seen.add(mix.pick(random, EntityType.COW));
        }

        assertEquals(EnumSet.of(EntityType.ZOMBIFIED_PIGLIN, EntityType.PIGLIN,
                EntityType.MAGMA_CUBE, EntityType.HOGLIN, EntityType.BLAZE,
                EntityType.WITHER_SKELETON), seen);
    }

    @Test
    void rowsThatAreNotMobsAreSkippedAndAnEmptyMixFallsBack() {
        MobMix mix = MobMix.from(List.of(Map.of("material", "NOT_A_MOB"),
                Map.of("material", "ARROW"), Map.of("weight", 3)), logger);

        assertEquals(EntityType.ZOMBIFIED_PIGLIN,
                mix.pick(new Random(), EntityType.ZOMBIFIED_PIGLIN));
    }

    @Test
    void onlyAnEventsOwnMagmaCubesAreStoppedFromSplitting() {
        PluginHarness harness = new PluginHarness(tempDir);
        WorldEventListener listener = new WorldEventListener(harness.plugin);
        MagmaCube cube = (MagmaCube) server.addSimpleWorld("world").spawnEntity(
                new org.bukkit.Location(server.getWorld("world"), 0, 5, 0), EntityType.MAGMA_CUBE);

        SlimeSplitEvent wild = new SlimeSplitEvent(cube, 2);
        listener.onSplit(wild);
        assertFalse(wild.isCancelled());

        cube.getPersistentDataContainer().set(WorldEvent.eventKey(harness.plugin),
                PersistentDataType.STRING, "nether_breach");
        SlimeSplitEvent ours = new SlimeSplitEvent(cube, 2);
        listener.onSplit(ours);
        assertTrue(ours.isCancelled());
    }
}
