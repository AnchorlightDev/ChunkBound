package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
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

    /**
     * Not {@code ignoreCancelled}: a click on air arrives already cancelled, because vanilla has
     * nothing to do with it, and air is where most gadgets are fired. {@code useItemInHand} is what
     * says whether another plugin refused the item.
     */
    @EventHandler
    public void onUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR
                && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Gadgets.Gadget gadget = plugin.gadgets().gadgetOf(event.getItem());
        if (gadget == null || event.useItemInHand() == Event.Result.DENY) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            // Inert in the off hand, but still cancelled: some gadgets are blocks, and letting the
            // click through would place a real TNT or piston.
            return;
        }
        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItemInMainHand();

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
