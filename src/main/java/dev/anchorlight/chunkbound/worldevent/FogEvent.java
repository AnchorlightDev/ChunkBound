package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.time.Durations;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * The ambush: Darkness on everyone, night forced, and hostiles that actively hunt rather than
 * wander.
 *
 * <p>Mobs you cannot see wipe people fast, so this is deliberately short and hard-capped. The
 * payout is meant to be large enough to justify the risk.
 *
 * <p>Note that this one does not spawn anything. It works on the mobs the world already has, which
 * is why it reads very differently on a normal world than on a superflat one: there is genuinely
 * something out there in the dark, and it was already there.
 */
public final class FogEvent extends WorldEvent {

    /** An absolute ceiling, whatever config says. */
    private static final int HARD_CAP_SECONDS = 600;

    private long previousTime = -1;
    private boolean previousDaylightCycle = true;

    public FogEvent(ChunkBoundPlugin plugin) {
        super(plugin, "fog");
    }

    public int durationSeconds() {
        int configured = config().getInt("duration_seconds", 300);
        int cap = Math.min(HARD_CAP_SECONDS, config().getInt("max_duration_seconds", 420));
        if (configured > cap) {
            plugin.getLogger().warning("Fog duration " + configured + "s exceeds the cap of "
                    + cap + "s - clamped. Silent unseeable mobs wipe people fast.");
            return cap;
        }
        return Math.max(30, configured);
    }

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        // Captured before anything is forced. The base class's running flag prevents a second
        // begin(), which would otherwise capture the already-forced night as the value to restore
        // and leave the world permanently dark.
        previousTime = world.getTime();
        Boolean cycle = world.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE);
        previousDaylightCycle = cycle == null || cycle;

        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setTime(config().getLong("night_time", 18000L));

        titleAll("event.fog_title", "event.fog_subtitle");
        sound("sound", "ambient.cave");
        announce("event.fog_start", "seconds", Durations.full(durationSeconds()));

        int amplifier = Math.max(0, config().getInt("darkness_amplifier", 0));
        // A refreshing loop rather than one long effect: a single long Darkness would survive a
        // death or a bucket of milk, and would outlast the event itself.
        track(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.getWorld().equals(world)) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS,
                            200, amplifier, false, false, false));
                }
            }
            retargetHostiles(world);
        }, 0L, 40L));

        track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            payAllOnline(payout(), "event.fog_end");
            finish();
        }, durationSeconds() * 20L));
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
        // Clear the Darkness immediately rather than letting it tick out, so the event ending is
        // something players can see happen.
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.removePotionEffect(PotionEffectType.DARKNESS);
        }
    }

    /** Keeps the hostiles that are already out there pointed at somebody. */
    private void retargetHostiles(World world) {
        double range = config().getDouble("hunt_range", 48.0);
        double rangeSquared = range * range;
        for (LivingEntity entity : world.getLivingEntities()) {
            if (!(entity instanceof Monster monster) || !(entity instanceof Mob mob)) {
                continue;
            }
            if (mob.getTarget() != null) {
                continue;
            }
            Player nearest = null;
            double best = rangeSquared;
            for (Player player : world.getPlayers()) {
                if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                    continue;
                }
                double distance = player.getLocation().distanceSquared(monster.getLocation());
                if (distance < best) {
                    best = distance;
                    nearest = player;
                }
            }
            if (nearest != null) {
                mob.setTarget(nearest);
            }
        }
    }
}
