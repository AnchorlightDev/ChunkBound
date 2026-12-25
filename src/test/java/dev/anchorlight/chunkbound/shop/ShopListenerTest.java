package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.support.PluginHarness;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Firing a gadget. Goes through the plugin manager, because that is where the bug was. */
class ShopListenerTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private Gadgets gadgets;
    private PlayerMock player;
    private ItemStack item;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        PluginHarness harness = new PluginHarness(tempDir);
        EventSchedule schedule = mock(EventSchedule.class);
        when(schedule.live()).thenReturn(true);
        when(harness.plugin.schedule()).thenReturn(schedule);
        gadgets = mock(Gadgets.class);
        when(harness.plugin.gadgets()).thenReturn(gadgets);
        item = new ItemStack(Material.TNT, 2);
        when(gadgets.gadgetOf(any())).thenReturn(Gadgets.Gadget.SAFE_TNT);
        when(gadgets.use(any(), any())).thenReturn(true);
        player = server.addPlayer();
        server.getPluginManager().registerEvents(new ShopListener(harness.plugin),
                MockBukkit.createMockPlugin());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerInteractEvent clickAir(EquipmentSlot hand) {
        player.getInventory().setItem(hand, item);
        // No block clicked, so this is cancelled from the moment it is built, as on a server.
        PlayerInteractEvent event = new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR,
                player.getInventory().getItem(hand), null, BlockFace.SELF, hand);
        assertTrue(event.isCancelled());
        return event;
    }

    @Test
    void aGadgetFiresWhenAimedAtOpenAir() {
        server.getPluginManager().callEvent(clickAir(EquipmentSlot.HAND));

        verify(gadgets).use(player, Gadgets.Gadget.SAFE_TNT);
        assertEquals(1, player.getInventory().getItemInMainHand().getAmount());
    }

    @Test
    void aGadgetAnotherPluginRefusedDoesNotFire() {
        PlayerInteractEvent event = clickAir(EquipmentSlot.HAND);
        event.setUseItemInHand(Event.Result.DENY);

        server.getPluginManager().callEvent(event);

        verify(gadgets, never()).use(any(), any());
    }

    @Test
    void anOffHandGadgetIsBlockedRatherThanPlaced() {
        PlayerInteractEvent event = clickAir(EquipmentSlot.OFF_HAND);

        server.getPluginManager().callEvent(event);

        verify(gadgets, never()).use(any(), any());
        assertEquals(Event.Result.DENY, event.useItemInHand());
    }
}
