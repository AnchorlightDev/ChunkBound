package dev.anchorlight.chunkbound.village;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Talking to a questgiver, and arriving somewhere with a parcel.
 *
 * <p>Two hooks, and both are deliberately cheap. The move handler in particular runs on every step
 * every player takes, so it does nothing at all unless the player has actually changed block.
 */
public final class VillageListener implements Listener {

    private final ChunkBoundPlugin plugin;

    public VillageListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Right-clicking a questgiver.
     *
     * <p>Cancelled so the villager's trade window does not open over the top of the quest. A
     * questgiver is not a shop.
     */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND
                || !(event.getRightClicked() instanceof Villager villager)) {
            return;
        }
        Village village = plugin.villages().villageOf(villager);
        if (village == null) {
            return;
        }
        event.setCancelled(true);

        if (!plugin.schedule().live()) {
            plugin.messages().sendNamed(event.getPlayer(), "village.not_live");
            return;
        }
        plugin.villages().interact(event.getPlayer(), village);
    }

    /**
     * Arriving at a village: claims a questgiver if one has not been found, and completes any
     * delivery the player is carrying.
     *
     * <p>Gated on a block change, so standing still or looking around costs nothing. A villager
     * only exists once its chunk is loaded, which is why the questgiver is claimed here rather
     * than when the village was adopted from a structure lookup.
     */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!event.hasChangedBlock() || !plugin.schedule().live()) {
            return;
        }
        Player player = event.getPlayer();
        double radius = plugin.configs().villages().getDouble("arrival_radius", 32.0);
        Village village = plugin.villages().nearest(player.getLocation(), radius);
        if (village == null) {
            return;
        }
        plugin.villages().ensureQuestgiver(village);
        plugin.villages().onArrival(player, village);
    }
}
