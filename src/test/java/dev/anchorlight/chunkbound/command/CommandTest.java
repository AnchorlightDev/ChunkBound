package dev.anchorlight.chunkbound.command;

import dev.anchorlight.chunkbound.border.BorderManager;
import dev.anchorlight.chunkbound.boss.BossManager;
import dev.anchorlight.chunkbound.challenge.ChallengeManager;
import dev.anchorlight.chunkbound.contribute.ContributionManager;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.worldevent.WorldEventManager;
import org.bukkit.command.Command;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The staff commands that can do real damage. */
class CommandTest {

    @TempDir
    Path tempDir;

    private PluginHarness harness;
    private BorderManager border;
    private AdminCommand command;
    private ConsoleCommandSender console;

    @BeforeEach
    void setUp() {
        ServerMock server = MockBukkit.mock();
        harness = new PluginHarness(tempDir);
        border = mock(BorderManager.class);
        when(harness.plugin.border()).thenReturn(border);
        command = new AdminCommand(harness.plugin);
        console = server.getConsoleSender();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void run(String... args) {
        command.onCommand(console, mock(Command.class), "chunkbound", args);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "-Infinity", "-5", "0", "1e300", "wide"})
    void aDiameterThatIsNotOneIsRefused(String diameter) {
        run("border", "set", diameter);

        verify(border, never()).manualSet(anyDouble(), anyInt());
    }

    @Test
    void anOrdinaryDiameterIsApplied() {
        run("border", "set", "64", "5");

        verify(border).manualSet(64.0, 5);
    }

    @Test
    void aResetStopsWhatIsRunningBeforeWipingAnything() {
        var worldEvents = mock(WorldEventManager.class);
        var bosses = mock(BossManager.class);
        var contributions = mock(ContributionManager.class);
        var portals = mock(dev.anchorlight.chunkbound.world.NetherPortals.class);
        when(harness.plugin.worldEvents()).thenReturn(worldEvents);
        when(harness.plugin.bosses()).thenReturn(bosses);
        when(harness.plugin.contributions()).thenReturn(contributions);
        when(harness.plugin.netherPortals()).thenReturn(portals);
        var points = mock(dev.anchorlight.chunkbound.points.PointsManager.class);
        var challenges = mock(ChallengeManager.class);
        var shop = mock(dev.anchorlight.chunkbound.shop.ShopService.class);
        var portal = mock(dev.anchorlight.chunkbound.world.PortalDecision.class);
        var hub = mock(dev.anchorlight.chunkbound.world.HubBuilding.class);
        var kit = mock(dev.anchorlight.chunkbound.world.StartingKit.class);
        var gates = mock(dev.anchorlight.chunkbound.tier.GateManager.class);
        var endgame = mock(dev.anchorlight.chunkbound.endgame.EndgameManager.class);
        when(harness.plugin.points()).thenReturn(points);
        when(harness.plugin.challenges()).thenReturn(challenges);
        when(harness.plugin.shop()).thenReturn(shop);
        when(harness.plugin.portal()).thenReturn(portal);
        when(harness.plugin.hubBuilding()).thenReturn(hub);
        when(harness.plugin.startingKit()).thenReturn(kit);
        when(harness.plugin.gates()).thenReturn(gates);
        when(harness.plugin.endgame()).thenReturn(endgame);

        run("reset", "confirm");

        var order = inOrder(worldEvents, bosses, contributions, gates);
        order.verify(worldEvents).stopActive();
        order.verify(bosses).shutdown();
        order.verify(contributions).reset();
        order.verify(gates).reset();
        verify(portals).reset();
    }
}
