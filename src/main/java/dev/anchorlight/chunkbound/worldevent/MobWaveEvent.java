package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.world.Terrain;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A wave of mobs, spawned in a ring around each player in the overworld.
 *
 * <p>Spawn points are validated through {@code Terrain}, so a wave near a cliff or a lake does not
 * put half of itself inside stone or drown it on arrival. Points that fail are skipped rather than
 * substituted - a smaller wave in sensible places beats a full one where a third of it is stuck.
 */
public final class MobWaveEvent extends WorldEvent {

    public MobWaveEvent(ChunkBoundPlugin plugin) {
        super(plugin, "mob_wave");
    }

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        List<Player> players = new ArrayList<>(world.getPlayers());
        if (players.isEmpty()) {
            stop();
            return;
        }
        List<EntityType> types = parseTypes();
        if (types.isEmpty()) {
            plugin.getLogger().warning("Mob wave has no valid mob types configured.");
            stop();
            return;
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
                track(entity);
                if (entity instanceof Mob mob) {
                    mob.setTarget(player);
                    mob.setRemoveWhenFarAway(false);
                }
                if (entity instanceof LivingEntity living) {
                    scaleHealth(living, config().getDouble("health_multiplier", 1.0));
                }
                spawnedForPlayer++;
                placed++;
            }
        }
        if (placed == 0) {
            plugin.getLogger().info("Mob wave skipped - no standable spawn points around players.");
            stop();
            return;
        }
        announce("event.mob_wave", "count", placed);
        sound("sound", "entity.zombie.ambient");
        plugin.getLogger().info("Mob wave: " + placed + " mob(s) spawned.");

        // Removes whatever is left, so an uncleared wave does not stand around for days.
        track(Bukkit.getScheduler().runTaskLater(plugin, this::finish,
                Math.max(600L, config().getLong("cleanup_seconds", 900) * 20L)));
    }

    @Override
    protected void end() {
        // The base class removes every tracked entity; there is nothing else to undo.
    }

    private List<EntityType> parseTypes() {
        List<EntityType> types = new ArrayList<>();
        for (String name : config().getStringList("mobs")) {
            EntityType type = entityType(name);
            if (type == null) {
                plugin.getLogger().warning("Mob wave lists unknown mob '" + name + "' - skipped.");
                continue;
            }
            types.add(type);
        }
        return types;
    }

    /** Parses an entity type leniently. Shared with the other events that spawn mobs. */
    static EntityType entityType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return EntityType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Applies a health multiplier and tops the mob up to it. */
    static void scaleHealth(LivingEntity living, double multiplier) {
        if (multiplier == 1.0) {
            return;
        }
        var attribute = living.getAttribute(Attribute.MAX_HEALTH);
        if (attribute != null) {
            attribute.setBaseValue(attribute.getBaseValue() * multiplier);
            living.setHealth(attribute.getValue());
        }
    }
}
