package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A wave of mobs spawned in a ring around the players.
 *
 * <p>Spawn points are validated through {@code Terrain}, so a wave near a cliff or a lake does not
 * put half of itself inside stone or drown it on arrival. Points that fail are skipped rather than
 * substituted - a smaller wave in sensible places beats a full one where a third of it is stuck.
 *
 * <p>The wave is tracked and cleaned up on a timer. Untracked event mobs accumulate across an
 * event until the server is carrying hundreds of them.
 */
public final class MobWaveEvent {

    private final ChunkBoundPlugin plugin;
    private final List<UUID> spawned = new ArrayList<>();
    private BukkitTask cleanupTask;

    public MobWaveEvent(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private org.bukkit.configuration.ConfigurationSection config() {
        var section = plugin.configs().events().getConfigurationSection("mob_wave");
        return section == null ? plugin.configs().events().createSection("mob_wave") : section;
    }

    public boolean start() {
        World world = plugin.overworld();
        if (world == null) {
            return false;
        }
        List<Player> players = new ArrayList<>(world.getPlayers());
        if (players.isEmpty()) {
            return false;
        }
        List<EntityType> types = parseTypes();
        if (types.isEmpty()) {
            plugin.getLogger().warning("Mob wave has no valid mob types configured.");
            return false;
        }
        int perPlayer = Math.max(1, config().getInt("per_player", 4));
        double radius = config().getDouble("spawn_radius", 12.0);
        int placed = 0;

        for (Player player : players) {
            List<Location> ring = Terrain.ring(world, player.getLocation(), radius,
                    Math.max(perPlayer, config().getInt("ring_points", 8)));
            int spawnedForPlayer = 0;
            for (Location point : ring) {
                if (spawnedForPlayer >= perPlayer) {
                    break;
                }
                EntityType type = types.get(ThreadLocalRandom.current().nextInt(types.size()));
                Entity entity = world.spawnEntity(point, type);
                if (entity instanceof Mob mob) {
                    mob.setTarget(player);
                    mob.setRemoveWhenFarAway(false);
                }
                if (entity instanceof LivingEntity living) {
                    double health = config().getDouble("health_multiplier", 1.0);
                    var attribute = living.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                    if (attribute != null && health != 1.0) {
                        attribute.setBaseValue(attribute.getBaseValue() * health);
                        living.setHealth(attribute.getValue());
                    }
                }
                spawned.add(entity.getUniqueId());
                spawnedForPlayer++;
                placed++;
            }
        }
        if (placed == 0) {
            plugin.getLogger().info("Mob wave skipped - no standable spawn points around players.");
            return false;
        }
        plugin.messages().sendNamed(Bukkit.getServer(), "event.mob_wave", "count", placed);
        Sounds.toAll(config().getString("sound", "entity.zombie.ambient"), 1.0f, 0.6f);
        plugin.getLogger().info("Mob wave: " + placed + " mob(s) spawned.");

        scheduleCleanup();
        return true;
    }

    private List<EntityType> parseTypes() {
        List<EntityType> types = new ArrayList<>();
        for (String name : config().getStringList("mobs")) {
            try {
                types.add(EntityType.valueOf(name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Mob wave lists unknown mob '" + name + "' - skipped.");
            }
        }
        return types;
    }

    /** Despawns whatever is left, so an uncleared wave does not linger for the whole event. */
    private void scheduleCleanup() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
        }
        long ticks = Math.max(600L, config().getLong("cleanup_seconds", 900) * 20L);
        cleanupTask = Bukkit.getScheduler().runTaskLater(plugin, this::stop, ticks);
    }

    public void stop() {
        int removed = 0;
        for (UUID uuid : new ArrayList<>(spawned)) {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity != null && !entity.isDead()) {
                entity.remove();
                removed++;
            }
        }
        spawned.clear();
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
        if (removed > 0) {
            plugin.getLogger().info("Mob wave cleaned up: " + removed + " mob(s) removed.");
        }
    }
}
