package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Firing a gadget, and consuming it when it actually fires. */
public final class ShopListener implements Listener {

    private final ChunkBoundPlugin plugin;

    public ShopListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_AIR
                && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItemInMainHand();
        Gadgets.Gadget gadget = plugin.gadgets().gadgetOf(held);
        if (gadget == null) {
            return;
        }
        event.setCancelled(true);

        if (!plugin.schedule().live()) {
            plugin.messages().sendNamed(player, "shop.not_live");
            return;
        }
        // Consumed only when the gadget actually fires. A Position Swap with nothing in front of
        // you returns false and costs nothing, which is the difference between a miss and a loss.
        if (plugin.gadgets().use(player, gadget)) {
            held.setAmount(held.getAmount() - 1);
        }
    }
}
