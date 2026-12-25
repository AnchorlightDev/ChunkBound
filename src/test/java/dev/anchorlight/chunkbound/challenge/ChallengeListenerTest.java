package dev.anchorlight.chunkbound.challenge;

import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Noticing that the community has reached the End, which is what lets a tier ask for End stone. */
class ChallengeListenerTest {

    @TempDir
    Path tempDir;

    private PluginHarness harness;
    private EventSchedule schedule;
    private ChallengeListener listener;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        harness = new PluginHarness(tempDir);
        schedule = mock(EventSchedule.class);
        when(schedule.live()).thenReturn(true);
        when(harness.plugin.schedule()).thenReturn(schedule);
        listener = new ChallengeListener(harness.plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void enter(World.Environment environment) {
        World world = mock(World.class);
        when(world.getEnvironment()).thenReturn(environment);
        Player player = mock(Player.class);
        when(player.getWorld()).thenReturn(world);
        listener.onWorldChange(new PlayerChangedWorldEvent(player, mock(World.class)));
    }

    @Test
    void enteringTheEndUnlocksEndMaterials() {
        assertFalse(harness.dimensions.endReached());

        enter(World.Environment.THE_END);

        assertTrue(harness.dimensions.endReached());
    }

    @Test
    void enteringAnotherWorldDoesNot() {
        enter(World.Environment.NETHER);
        enter(World.Environment.NORMAL);

        assertFalse(harness.dimensions.endReached());
    }

    @Test
    void enteringTheEndOutsideTheEventDoesNot() {
        when(schedule.live()).thenReturn(false);

        enter(World.Environment.THE_END);

        assertFalse(harness.dimensions.endReached());
    }
}
