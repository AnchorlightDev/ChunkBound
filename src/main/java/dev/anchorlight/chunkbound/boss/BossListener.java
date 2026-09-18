package dev.anchorlight.chunkbound.boss;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;

/** The no-build bubble, the shared health pool, and boss death routing. */
public final class BossListener implements Listener {

    private final ChunkBoundPlugin plugin;

    public BossListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * The bubble follows the boss rather than sitting on a fixed arena, so anyone who wanders into
     * a fight inherits the restriction and everyone else on the map is unaffected.
     */
    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        BossManager bosses = plugin.bosses();
        if (bosses == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player.hasPermission("chunkbound.admin")) {
            return;
        }
        BossInstance instance = bosses.blockingInstanceAt(event.getBlockPlaced().getLocation());
        if (instance == null) {
            return;
        }
        event.setCancelled(true);
        plugin.messages().sendNamed(player, "boss.no_build",
                "name", instance.definition().plainName());
    }

    /**
     * The attrition valve's "takes a little more" half.
     *
     * <p>Runs before the MONITOR pass below so the shared health pool sees the scaled figure, and
     * only touches the event while a boss is actually being worn down - at vulnerability 1.0 this
     * is a no-op.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBossHurt(EntityDamageEvent event) {
        BossManager bosses = plugin.bosses();
        if (bosses == null || !(event.getEntity() instanceof LivingEntity living)) {
            return;
        }
        BossInstance instance = bosses.instanceOf(living);
        if (instance == null || instance.vulnerability() == 1.0) {
            return;
        }
        event.setDamage(event.getDamage() * instance.vulnerability());
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onDamage(EntityDamageEvent event) {
        BossManager bosses = plugin.bosses();
        if (bosses == null || !(event.getEntity() instanceof LivingEntity living)) {
            return;
        }
        BossInstance instance = bosses.instanceOf(living);
        if (instance != null) {
            instance.onMemberDamaged(living, event.getFinalDamage());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        BossManager bosses = plugin.bosses();
        if (bosses == null) {
            return;
        }
        BossInstance instance = bosses.instanceOf(event.getEntity());
        if (instance != null) {
            instance.onMemberDied(event.getEntity(), event.getEntity().getKiller());
        }
    }
}
