package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.SlimeSplitEvent;
import org.bukkit.persistence.PersistentDataType;

/**
 * The hooks the world events need from ordinary play: breaking the tower spawner, and the rules
 * that keep a reflection personal to its own player.
 */
public final class WorldEventListener implements Listener {

    private final ChunkBoundPlugin plugin;

    public WorldEventListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    /** Breaking the spawner at the top of the tower is the objective. */
    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() != Material.SPAWNER) {
            return;
        }
        SpawnerTowerEvent tower = plugin.worldEvents().spawnerTower();
        if (tower.running() && tower.isSpawner(event.getBlock().getLocation())) {
            tower.onSpawnerBroken(event.getPlayer());
        }
    }

    /**
     * Only a reflection's owner may damage it.
     *
     * <p>Anyone else gets nothing - no damage and no knockback - which is what stops one geared
     * player clearing everybody else's reflection for them and turning a personal fight into a
     * spectator sport.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onDamage(EntityDamageByEntityEvent event) {
        ReflectionEvent reflection = plugin.worldEvents().reflection();
        if (!reflection.running()) {
            return;
        }
        if (!reflection.canDamage(event.getEntity(), event.getDamager())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent event) {
        ReflectionEvent reflection = plugin.worldEvents().reflection();
        if (reflection.ownerOf(event.getEntity()) != null) {
            reflection.onReflectionKilled(event.getEntity(), event.getEntity().getKiller());
        }
    }

    /**
     * Stops an event's magma cubes splitting when they die.
     *
     * <p>The small ones would not belong to the event, so they would not count towards clearing it,
     * and since event mobs never despawn they would be left behind for good.
     */
    @EventHandler(ignoreCancelled = true)
    public void onSplit(SlimeSplitEvent event) {
        if (event.getEntity().getPersistentDataContainer()
                .has(WorldEvent.eventKey(plugin), PersistentDataType.STRING)) {
            event.setCancelled(true);
        }
    }

    /**
     * A reflection killing its owner applies the configured effects.
     *
     * <p>It does <em>not</em> take points: that is one death and it costs one death penalty, which
     * {@code PointsListener} already applied.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        plugin.worldEvents().reflection().onPlayerDeath(player);
    }
}
