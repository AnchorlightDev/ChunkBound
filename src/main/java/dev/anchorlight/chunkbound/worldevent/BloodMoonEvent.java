package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * A blood moon: night falls and holds, and a mob-kill target becomes worth chasing.
 *
 * <p>Pairs with a {@code MOB_KILLS_BLOOD_MOON} server goal and a {@code MOB_KILLS} timed
 * challenge, which is the combination a {@code CHALLENGE} tier can use as its stage two.
 *
 * <p>Ends on a timer rather than at dawn. Tying it to the in-game clock means a blood moon
 * declared just before sunrise lasts ninety seconds and one declared at dusk lasts ten minutes.
 */
public final class BloodMoonEvent extends WorldEvent {

    private long previousTime = -1;
    private boolean previousDaylightCycle = true;

    public BloodMoonEvent(ChunkBoundPlugin plugin) {
        super(plugin, "blood_moon");
    }

    public boolean active() {
        return running();
    }

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        /*
         * Captured before anything is forced. The base class's running flag already prevents a
         * second begin(), which matters more than it looks: capturing the ALREADY-FORCED night as
         * "previous" would restore the world to permanent night with the daylight cycle off, and
         * nothing would ever put it back.
         */
        previousTime = world.getTime();
        Boolean cycle = world.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE);
        previousDaylightCycle = cycle == null || cycle;

        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setTime(config().getLong("set_time", 18000L));

        long seconds = Math.max(60, config().getLong("duration_seconds", 600));
        announce("event.blood_moon_start", "minutes", seconds / 60);
        titleAll("event.blood_moon_title", "event.blood_moon_subtitle");
        sound("start_sound", "entity.wither.spawn");

        track(Bukkit.getScheduler().runTaskLater(plugin, this::finish, seconds * 20L));
    }

    @Override
    protected void end() {
        World world = plugin.overworld();
        if (world != null && previousTime >= 0) {
            world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, previousDaylightCycle);
            world.setTime(config().getBoolean("dawn_on_end", true)
                    ? config().getLong("end_time", 0L)
                    : previousTime);
        }
        previousTime = -1;
        announce("event.blood_moon_end");
        sound("end_sound", "entity.player.levelup");
    }
}
