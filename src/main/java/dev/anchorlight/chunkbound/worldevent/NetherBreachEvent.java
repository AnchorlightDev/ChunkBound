package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.PiglinAbstract;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The Nether comes through: something on the other side forces the portal open and will not let
 * them back. Every one of them has to be put down before it closes.
 *
 * <p>Built around one vanilla lever - {@link Entity#setPortalCooldown} - which is the thing that
 * makes the premise work rather than just describing it. A mob spawned on top of a lit portal
 * walks straight back into it within a second and vanishes, so without the cooldown the event
 * would spend its mobs into the Nether faster than it could spawn them, and players would arrive
 * to an empty portal. Set to effectively forever, the same mob mills around the frame it came out
 * of, which is exactly the picture.
 *
 * <h2>Two vanilla behaviours that would quietly ruin it</h2>
 *
 * <p><strong>Zombification.</strong> A piglin or hoglin in the overworld converts after fifteen
 * seconds. That is not just cosmetic here: conversion replaces the entity, so the one being
 * counted dies and an untracked one takes its place - the event would think its wave was being
 * killed while the mobs were all still standing there. Every piglin and hoglin is spawned immune.
 *
 * <p><strong>Despawning.</strong> A hostile mob far from any player is removed by the server. An
 * objective that is "kill all of them" cannot have members quietly deleted, or the count never
 * reaches zero and the event runs to timeout with nothing visible to fight. They are persistent,
 * and they are leashed to the portal so they cannot wander out of the fight either.
 */
public final class NetherBreachEvent extends WorldEvent {

    /** Long enough to outlast any event. Not MAX_VALUE, which some versions treat as a wrap risk. */
    private static final int NEVER_RETURN = 20 * 60 * 60 * 24;

    private static final String BAR = "nether_breach";

    private final Random random = new Random();

    private Location portal;
    private int waves;
    private int wavesSpawned;
    private int totalSpawned;
    private boolean resolved;

    public NetherBreachEvent(ChunkBoundPlugin plugin) {
        super(plugin, "nether_breach");
    }

    // ------------------------------------------------------------------- start

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        portal = where != null ? where : choosePortal();
        if (portal == null) {
            // Not a failure. Before anybody has lit a portal there is nothing for this to come
            // out of, and that is the point of the event rather than a gap in it.
            plugin.getLogger().info("Nether breach skipped - no lit portal inside the border.");
            stop();
            return;
        }
        waves = Math.max(1, config().getInt("waves", 3));
        wavesSpawned = 0;
        totalSpawned = 0;
        resolved = false;

        announce("event.nether_breach_start",
                "x", portal.getBlockX(), "y", portal.getBlockY(), "z", portal.getBlockZ());
        titleAll("event.nether_breach_title", "event.nether_breach_subtitle");
        sound("start_sound", "block.portal.travel");

        spawnWave();
        scheduleWaves();
        scheduleTicking();
        scheduleTimeout();
    }

    private Location choosePortal() {
        List<Location> usable = plugin.netherPortals().usable();
        if (usable.isEmpty()) {
            return null;
        }
        return usable.get(random.nextInt(usable.size()));
    }

    // ------------------------------------------------------------------ waves

    private void scheduleWaves() {
        int gap = Math.max(5, config().getInt("wave_interval_seconds", 25));
        for (int wave = 1; wave < waves; wave++) {
            track(Bukkit.getScheduler().runTaskLater(plugin, this::spawnWave, wave * gap * 20L));
        }
    }

    /**
     * Spawns one wave around the portal frame.
     *
     * <p>Scaled by population through the same window everything else uses, so a breach on a quiet
     * night is not the same fight as a breach at peak and neither is impossible.
     */
    private void spawnWave() {
        if (!running() || portal == null || portal.getWorld() == null) {
            return;
        }
        wavesSpawned++;
        int perPlayer = Math.max(1, config().getInt("mobs_per_player", 3));
        int floor = Math.max(1, config().getInt("mobs_min", 4));
        int cap = Math.max(floor, config().getInt("mobs_max", 14));
        int count = Math.clamp((long) perPlayer * plugin.population().peak(), floor, cap);

        LootTable mix = LootTable.fromSection(config(), "mobs", plugin.getLogger());
        double spread = config().getDouble("spawn_spread", 3.0);
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            EntityType type = pickType(mix);
            if (type == null) {
                continue;
            }
            Location at = portal.clone().add(
                    (random.nextDouble() - 0.5) * spread * 2,
                    0,
                    (random.nextDouble() - 0.5) * spread * 2);
            if (spawnOne(type, at) != null) {
                spawned++;
            }
        }
        totalSpawned += spawned;
        portal.getWorld().spawnParticle(Particle.PORTAL, portal.clone().add(0, 1, 0),
                120, 1.5, 1.5, 1.5, 0.6);
        Sounds.atLocation(config().getString("wave_sound", "entity.wither.spawn"),
                portal, 1.2f, 0.7f);
        if (wavesSpawned > 1) {
            announce("event.nether_breach_wave", "wave", wavesSpawned, "waves", waves);
        }
        plugin.getLogger().info("Nether breach wave " + wavesSpawned + "/" + waves + ": "
                + spawned + " mob(s).");
    }

    /**
     * The mob mix, as a weighted table.
     *
     * <p>StoneLib's {@link LootTable} rather than a picker written here - it is already a weighted
     * table keyed by a Material-shaped name, and an entity type reads out of the same config shape
     * every other weighted list in this plugin uses.
     */
    private EntityType pickType(LootTable mix) {
        if (mix.isEmpty()) {
            return EntityType.ZOMBIFIED_PIGLIN;
        }
        String name = mix.pick().material().name();
        try {
            return EntityType.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Nether breach: '" + name + "' is not an entity type.");
            return null;
        }
    }

    /** Spawns one mob and applies everything that stops vanilla undoing the premise. */
    private LivingEntity spawnOne(EntityType type, Location at) {
        World world = at.getWorld();
        if (world == null) {
            return null;
        }
        Entity entity;
        try {
            entity = world.spawnEntity(at, type);
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("Nether breach cannot spawn " + type + ": " + ex.getMessage());
            return null;
        }
        if (!(entity instanceof LivingEntity living)) {
            entity.remove();
            return null;
        }
        // The lever the whole event rests on: it came out, it does not go back.
        living.setPortalCooldown(NEVER_RETURN);
        living.setRemoveWhenFarAway(false);
        living.setPersistent(true);

        // Conversion would replace the entity, so the one being counted dies and an untracked one
        // takes its place - the count would fall while the mobs were all still standing.
        if (living instanceof PiglinAbstract piglin) {
            piglin.setImmuneToZombification(true);
        }
        if (living instanceof Hoglin hoglin) {
            hoglin.setImmuneToZombification(true);
        }
        if (living instanceof Piglin piglin) {
            // An adult piglin with no gold ignores players wearing gold. Baby piglins do not, and
            // neither does one that has already been angered.
            piglin.setImmuneToZombification(true);
            piglin.setBaby(false);
        }
        double health = config().getDouble("health_multiplier", 1.0);
        if (health > 0 && Math.abs(health - 1.0) > 0.01) {
            var attribute = living.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            if (attribute != null) {
                attribute.setBaseValue(attribute.getBaseValue() * health);
                living.setHealth(Math.min(living.getHealth() * health, attribute.getValue()));
            }
        }
        track(living);
        return living;
    }

    // ------------------------------------------------------------------ ticking

    private void scheduleTicking() {
        track(Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L));
    }

    /**
     * Leash, bar, and the win check.
     *
     * <p>The win check is deliberately gated on every wave having spawned. Without that the event
     * would declare victory in the gap between waves one and two, when the count is legitimately
     * zero and the fight is not over.
     */
    private void tick() {
        if (!running() || resolved) {
            return;
        }
        List<LivingEntity> alive = alive();
        leash(alive);
        updateBar(alive.size());

        if (alive.isEmpty() && wavesSpawned >= waves && totalSpawned > 0) {
            succeed();
        }
    }

    private List<LivingEntity> alive() {
        List<LivingEntity> out = new ArrayList<>();
        for (Entity entity : spawnedEntities()) {
            if (entity instanceof LivingEntity living && !living.isDead()) {
                out.add(living);
            }
        }
        return out;
    }

    /**
     * Keeps the fight at the portal.
     *
     * <p>Not a teleport. Something yanked back to where it started every second is obviously on a
     * string, so a mob that strays is pushed back instead and only teleported once it is far
     * enough away that it has clearly lost the fight rather than wandered from it.
     */
    private void leash(List<LivingEntity> alive) {
        double soft = Math.max(8.0, config().getDouble("leash_distance", 28.0));
        double hard = soft * 2;
        for (LivingEntity mob : alive) {
            World world = mob.getWorld();
            if (!world.equals(portal.getWorld())) {
                mob.teleport(portal);
                continue;
            }
            double distance = mob.getLocation().distance(portal);
            if (distance > hard) {
                mob.teleport(portal);
            } else if (distance > soft && mob instanceof Mob walker) {
                Vector back = portal.toVector().subtract(mob.getLocation().toVector()).normalize();
                walker.setVelocity(back.multiply(0.25));
            }
        }
    }

    private void updateBar(int remaining) {
        if (!config().getBoolean("bar_enabled", true)) {
            return;
        }
        float fraction = totalSpawned <= 0 ? 1f
                : (float) Math.clamp((double) remaining / totalSpawned, 0.0, 1.0);
        var name = MiniMessages.parse(plugin.messages().raw("event.nether_breach_bar"),
                "remaining", remaining, "wave", Math.min(wavesSpawned, waves), "waves", waves);
        if (!plugin.bars().has(BAR)) {
            plugin.bars().global(BAR, name, fraction,
                    BossBar.Color.PURPLE, BossBar.Overlay.NOTCHED_10);
        } else {
            plugin.bars().name(BAR, name);
            plugin.bars().progress(BAR, fraction);
        }
    }

    // ------------------------------------------------------------- resolution

    private void scheduleTimeout() {
        int seconds = Math.max(60, config().getInt("duration_seconds", 300));
        track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (running() && !resolved) {
                fail();
            }
        }, seconds * 20L));
    }

    /** Everything is dead. Pay out. */
    private void succeed() {
        resolved = true;
        payAllOnline(payout(), "event.nether_breach_cleared", "points", payout());
        Sounds.toAll(config().getString("cleared_sound", "ui.toast.challenge_complete"),
                1.0f, 1.0f);
        if (portal != null && portal.getWorld() != null) {
            portal.getWorld().playSound(portal, Sound.BLOCK_PORTAL_TRIGGER, 1.0f, 1.4f);
        }
        finish();
    }

    /**
     * The window ran out with mobs still standing.
     *
     * <p>They are removed rather than left. This event deliberately makes its mobs persistent and
     * undespawnable, so abandoning them would leave a permanent pack of overworld-immune piglins
     * camped on somebody's portal - the event's own cleanup is the only thing that can undo that.
     */
    private void fail() {
        resolved = true;
        int left = alive().size();
        announce("event.nether_breach_failed", "count", left);
        Sounds.toAll(config().getString("failed_sound", "block.portal.travel"), 1.0f, 0.6f);
        plugin.getLogger().info("Nether breach timed out with " + left + " mob(s) left.");
        finish();
    }

    @Override
    protected void end() {
        plugin.bars().remove(BAR);
        // Blocks are untouched by this event; the base class removes the tracked mobs.
        keepBlocks();
        portal = null;
    }

    /** Whether a dying mob belongs to this breach, for the listener that reports progress. */
    public boolean owns(Entity entity) {
        return entity != null && running() && spawnedEntities().contains(entity);
    }

    /** Players near the breach, for anything that wants to reward being there. */
    public List<Player> defenders(double radius) {
        List<Player> out = new ArrayList<>();
        if (portal == null || portal.getWorld() == null) {
            return out;
        }
        for (Player player : portal.getWorld().getPlayers()) {
            if (player.getLocation().distanceSquared(portal) <= radius * radius) {
                out.add(player);
            }
        }
        return out;
    }
}
