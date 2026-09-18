package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.sound.Sounds;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

/**
 * A blood moon: night falls, mobs get harder, and a mob-kill target becomes worth chasing.
 *
 * <p>Pairs with a {@code MOB_KILLS_BLOOD_MOON} server goal and with a {@code MOB_KILLS} timed
 * challenge, which is the combination a {@code CHALLENGE} tier can use as its stage two.
 *
 * <p>Ends on a timer rather than at dawn. Tying it to the in-game clock means a blood moon
 * declared just before sunrise lasts ninety seconds, and one declared at dusk lasts ten minutes.
 */
public final class BloodMoonEvent {

    private final ChunkBoundPlugin plugin;
    private BukkitTask endTask;
    private boolean active;

    public BloodMoonEvent(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private org.bukkit.configuration.ConfigurationSection config() {
        var section = plugin.configs().events().getConfigurationSection("blood_moon");
        return section == null ? plugin.configs().events().createSection("blood_moon") : section;
    }

    public boolean active() {
        return active;
    }

    public boolean start() {
        if (active) {
            return false;
        }
        World world = plugin.overworld();
        if (world == null) {
            return false;
        }
        active = true;
        // Midnight, so it is unambiguously night whatever the time was.
        world.setTime(config().getLong("set_time", 18000));
        if (config().getBoolean("stop_daylight_cycle", true)) {
            world.setGameRuleValue("doDaylightCycle", "false");
        }
        plugin.messages().sendNamed(Bukkit.getServer(), "event.blood_moon_start",
                "minutes", config().getLong("duration_seconds", 600) / 60);
        Sounds.toAll(config().getString("start_sound", "entity.wither.spawn"), 1.0f, 0.5f);

        long ticks = Math.max(200L, config().getLong("duration_seconds", 600) * 20L);
        endTask = Bukkit.getScheduler().runTaskLater(plugin, this::stop, ticks);
        return true;
    }

    public void stop() {
        if (!active) {
            return;
        }
        active = false;
        if (endTask != null) {
            endTask.cancel();
            endTask = null;
        }
        World world = plugin.overworld();
        if (world != null) {
            if (config().getBoolean("stop_daylight_cycle", true)) {
                world.setGameRuleValue("doDaylightCycle", "true");
            }
            if (config().getBoolean("dawn_on_end", true)) {
                world.setTime(config().getLong("end_time", 0));
            }
        }
        plugin.messages().sendNamed(Bukkit.getServer(), "event.blood_moon_end");
        Sounds.toAll(config().getString("end_sound", "entity.player.levelup"), 0.8f, 1.2f);
    }
}
