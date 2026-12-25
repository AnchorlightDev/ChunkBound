package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.crate.CrateManager;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The Reflection: for a window, every online player is hunted by a copy of themselves.
 *
 * <p>Filed as a world event rather than a boss because it hits the whole population at once and
 * gates nothing. It is not announced - it simply happens.
 *
 * <p>Mannequins are living entities with <em>no AI and no pathfinding</em> - they are summon-only.
 * Everything they do here is driven by the plugin on a tick: straight-line movement toward their
 * own player with a step-up check. No attempt is made to give them combat AI.
 *
 * <p>A reflection only ever targets its own player: it will not attack anyone else and cannot be
 * damaged by anyone else. That keeps the event personal and stops a strong player from clearing
 * the field for everybody.
 *
 * <p>The mannequin entity arrived in Minecraft 1.21.9, so this event cannot run on anything older.
 * ChunkBound builds against 26.2, well past that, but it matters if the plugin is ever
 * backported.
 *
 * <h2>The dark</h2>
 *
 * <p>Optionally the window runs in forced night with Darkness on everyone being hunted. A
 * reflection is a silhouette wearing your own skin, and in daylight you can see at a glance that it is one -
 * which is the whole tension of the thing gone in the first second. In the dark it is a shape
 * moving toward you that looks like a player, and you have to decide what it is.
 *
 * <p>This deliberately overlaps {@code FogEvent}, which is the same darkness on its own. They are
 * different events and stay that way: fog is about the hostiles already out there becoming a
 * threat, and this is about one specific thing hunting one specific person. Sharing the mechanic
 * is not the same as being the same event.
 *
 * <p><strong>Restoring the world is the fragile part</strong>, and the lesson is borrowed from
 * fog: the previous time and daylight-cycle rule are captured <em>before</em> anything is forced.
 * Capturing them afterwards reads back the already-forced night and restores the world to
 * permanent darkness - and the base class's running flag is what stops a second {@code begin}
 * from doing exactly that.
 */
public final class ReflectionEvent extends WorldEvent {

    /** Marks a mannequin as ours, so a crash cannot leave a field of red-armoured players standing. */
    private static final String OWNER_KEY = "reflection_owner";

    /** One reflection and the player it belongs to. */
    private static final class Mirror {

        private final UUID owner;
        private final UUID entity;
        private long lastAttack;

        private Mirror(UUID owner, UUID entity) {
            this.owner = owner;
            this.entity = entity;
        }
    }

    private final Random random = new Random();
    /** Keyed by owner UUID: a player has at most one reflection. */
    private final Map<UUID, Mirror> mirrors = new HashMap<>();

    /** World state captured before the dark is forced, so end() can put it back. -1 when unset. */
    private long previousTime = -1;
    private boolean previousDaylightCycle = true;

    public ReflectionEvent(ChunkBoundPlugin plugin) {
        super(plugin, "reflection");
    }

    public static NamespacedKey ownerKey(ChunkBoundPlugin plugin) {
        return new NamespacedKey(plugin, OWNER_KEY);
    }

    // ------------------------------------------------------------------ start

    @Override
    protected void begin(Location where) {
        World world = plugin.overworld();
        if (world == null) {
            stop();
            return;
        }
        mirrors.clear();

        // No announcement. No title, no broadcast. The only cue is a sound, and even that is
        // configurable off - the event is meant to land as a thing you notice behind you.
        String sound = config().getString("spawn_sound", "");
        if (sound != null && !sound.isBlank()) {
            Sounds.toAll(sound, 0.6f, 0.5f);
        }
        int spawned = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            if (spawnFor(player) != null) {
                spawned++;
            }
        }
        if (spawned == 0) {
            plugin.getLogger().info("The Reflection found nobody to mirror - ending immediately.");
            finish();
            return;
        }
        plugin.getLogger().info("The Reflection spawned " + spawned + " mannequin(s).");

        // After the spawn, not before: an event that finds nobody to mirror ends immediately, and
        // forcing night only to restore it in the same tick is a visible flicker in the sky for
        // no reason. It also means the darkness loop's first pass already has mirrors to read.
        applyDark(world);

        track(Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L));
        track(Bukkit.getScheduler().runTaskLater(plugin, this::finish,
                Math.max(20L, config().getInt("window_seconds", 120) * 20L)));
    }

    /**
     * Forces night and Darkness for the window, if configured.
     *
     * <p>Captured before anything is changed - see the note on the class. The Darkness is applied
     * as a short effect on a refreshing loop rather than one long one, again as fog does it: a
     * single effect covering the whole window could be shed by dying or drinking milk, and would
     * outlast the event for anyone who logged out before it ended.
     */
    private void applyDark(World world) {
        if (!config().getBoolean("dark.enabled", true)) {
            return;
        }
        if (config().getBoolean("dark.force_night", true)) {
            previousTime = world.getTime();
            Boolean cycle = world.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE);
            previousDaylightCycle = cycle == null || cycle;
            world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            world.setTime(config().getLong("dark.night_time", 18000L));
        }
        int amplifier = Math.max(0, config().getInt("dark.darkness_amplifier", 0));
        track(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.getGameMode() == GameMode.SPECTATOR
                        || !player.getWorld().equals(world)) {
                    continue;
                }
                // Only the people actually being hunted. Somebody in the Nether is not part of
                // this, and blinding them would be the event reaching outside its own premise.
                if (mirrors.containsKey(player.getUniqueId())) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS,
                            200, amplifier, false, false, false));
                }
            }
        }, 20L, 40L));
    }

    /** Puts the sky and everyone's vision back. Safe when the dark was never applied. */
    private void clearDark() {
        World world = plugin.overworld();
        if (world != null && previousTime >= 0) {
            world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, previousDaylightCycle);
            world.setTime(config().getBoolean("dark.dawn_on_end", false)
                    ? config().getLong("dark.end_time", 0L)
                    : previousTime);
        }
        previousTime = -1;
        // Cleared rather than left to tick out, so the window closing is something players see.
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.removePotionEffect(PotionEffectType.DARKNESS);
        }
    }

    /**
     * One mannequin near one player: their name, their skin, red-dyed leather armour and a sword.
     *
     * <p>The red leather is the chosen visual marker. Deliberately not a glowing outline or a
     * coloured nameplate - the point is that it reads as a player at a glance and wrong on a
     * second look.
     */
    private Mannequin spawnFor(Player player) {
        Location at = pickSpawn(player);
        if (at == null || at.getWorld() == null) {
            return null;
        }
        Entity entity = at.getWorld().spawnEntity(at, EntityType.MANNEQUIN);
        if (!(entity instanceof Mannequin mannequin)) {
            entity.remove();
            plugin.getLogger().warning("EntityType.MANNEQUIN did not spawn a Mannequin - "
                    + "the server is older than this event needs.");
            return null;
        }
        try {
            mannequin.setProfile(ResolvableProfile.resolvableProfile(player.getPlayerProfile()));
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Could not copy " + player.getName()
                    + "'s profile onto their reflection: " + ex.getMessage());
        }
        mannequin.customName(MiniMessages.parse(
                plugin.messages().raw("event.reflection_name"), "player", player.getName()));
        mannequin.setCustomNameVisible(config().getBoolean("show_name", false));
        // It has to be movable: we drive it by teleporting it every tick.
        mannequin.setImmovable(false);
        mannequin.setRemoveWhenFarAway(false);
        mannequin.setPersistent(true);
        mannequin.getPersistentDataContainer().set(ownerKey(plugin), PersistentDataType.STRING,
                player.getUniqueId().toString());

        var attribute = mannequin.getAttribute(Attribute.MAX_HEALTH);
        double health = config().getDouble("health", 20.0);
        if (attribute != null) {
            attribute.setBaseValue(health);
            mannequin.setHealth(Math.min(health, attribute.getValue()));
        }
        equip(mannequin);

        mirrors.put(player.getUniqueId(), new Mirror(player.getUniqueId(), mannequin.getUniqueId()));
        track(mannequin);
        return mannequin;
    }

    private void equip(Mannequin mannequin) {
        var equipment = mannequin.getEquipment();
        if (equipment == null) {
            return;
        }
        Color colour = Color.fromRGB(config().getInt("armour_colour", 0xB02020) & 0xFFFFFF);
        equipment.setHelmet(dyed(Material.LEATHER_HELMET, colour));
        equipment.setChestplate(dyed(Material.LEATHER_CHESTPLATE, colour));
        equipment.setLeggings(dyed(Material.LEATHER_LEGGINGS, colour));
        equipment.setBoots(dyed(Material.LEATHER_BOOTS, colour));
        equipment.setItemInMainHand(new ItemStack(swordForProgress()));
    }

    private static ItemStack dyed(Material material, Color colour) {
        ItemStack piece = new ItemStack(material);
        if (piece.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(colour);
            piece.setItemMeta(meta);
        }
        return piece;
    }

    /**
     * Sword tier walks up the configured curve with event progress, so a reflection late on is a
     * real threat and one on the first evening is not.
     */
    private Material swordForProgress() {
        List<String> curve = config().getStringList("sword_curve");
        if (curve.isEmpty()) {
            curve = List.of("WOODEN_SWORD", "STONE_SWORD", "IRON_SWORD", "DIAMOND_SWORD");
        }
        int index = (int) Math.floor(plugin.schedule().progress() * curve.size());
        index = Math.clamp(index, 0, curve.size() - 1);
        Material material = LootTable.material(curve.get(index));
        return material == null ? Material.STONE_SWORD : material;
    }

    /**
     * On solid ground, close by, and in front of the player where possible.
     *
     * <p>{@code getHighestBlockAt} alone is not enough on generated terrain: the highest block is
     * just as likely to be a treetop or the surface of a lake as ground. Candidates are validated
     * through {@code Terrain}, and if none of them are standable the player simply gets no
     * reflection this window - better than one that spawns inside a hillside and never arrives.
     */
    private Location pickSpawn(Player player) {
        World world = player.getWorld();
        double min = config().getDouble("spawn_distance_min", 8.0);
        double max = Math.max(min, config().getDouble("spawn_distance_max", 15.0));
        Location from = player.getLocation();

        Location fallback = null;
        for (int attempt = 0; attempt < 16; attempt++) {
            // First few attempts stay within the player's field of view, then open to any bearing.
            double bearing = attempt < 6
                    ? Math.toRadians(from.getYaw()) + (random.nextDouble() - 0.5) * 1.2
                    : random.nextDouble() * Math.PI * 2;
            double distance = min + random.nextDouble() * (max - min);
            int x = (int) Math.round(from.getX() - Math.sin(bearing) * distance);
            int z = (int) Math.round(from.getZ() + Math.cos(bearing) * distance);

            Location candidate = Terrain.surface(world, x, z);
            if (candidate == null || !Terrain.standable(candidate)
                    || !world.getWorldBorder().isInside(candidate)) {
                continue;
            }
            if (fallback == null) {
                fallback = candidate;
            }
            if (player.hasLineOfSight(candidate)) {
                return candidate;
            }
        }
        return fallback;
    }

    // ------------------------------------------------------------------- tick

    /** No AI, so the plugin is the AI: walk, step up, swing. */
    private void tick() {
        if (mirrors.isEmpty()) {
            return;
        }
        double speed = config().getDouble("move_speed", 0.22);
        double reach = config().getDouble("attack_reach", 2.2);
        long cooldownMillis = Math.max(200L, config().getInt("attack_cooldown_ticks", 20) * 50L);
        double damage = config().getDouble("attack_damage", 4.0);

        for (Mirror mirror : new ArrayList<>(mirrors.values())) {
            Entity entity = Bukkit.getEntity(mirror.entity);
            Player owner = Bukkit.getPlayer(mirror.owner);
            if (!(entity instanceof Mannequin mannequin) || mannequin.isDead()) {
                mirrors.remove(mirror.owner);
                continue;
            }
            if (owner == null || !owner.isOnline() || owner.isDead()
                    || !owner.getWorld().equals(mannequin.getWorld())) {
                // Owner gone: the reflection has nothing to chase. Left standing until the window
                // closes rather than removed, so a quick respawn walks back into it.
                continue;
            }
            step(mannequin, owner, speed);

            if (mannequin.getLocation().distanceSquared(owner.getLocation()) > reach * reach) {
                continue;
            }
            if (System.currentTimeMillis() - mirror.lastAttack < cooldownMillis) {
                continue;
            }
            mirror.lastAttack = System.currentTimeMillis();
            mannequin.swingMainHand();
            owner.damage(damage, mannequin);
        }
    }

    /**
     * Straight line toward the player with a single step-up check.
     *
     * <p>Anything cleverer would be pretending the mannequin has pathfinding it does not have. On
     * generated terrain this means a reflection can be lost by climbing something it cannot
     * follow, which is a legitimate way to survive one rather than a bug.
     */
    private void step(Mannequin mannequin, Player owner, double speed) {
        Location from = mannequin.getLocation();
        Vector direction = owner.getLocation().toVector().subtract(from.toVector());
        direction.setY(0);
        if (direction.lengthSquared() < 0.0004) {
            return;
        }
        direction.normalize().multiply(speed);

        Location next = from.clone().add(direction);
        World world = next.getWorld();
        if (world == null) {
            return;
        }
        Block ahead = world.getBlockAt(next.getBlockX(), next.getBlockY(), next.getBlockZ());
        if (ahead.getType().isSolid()) {
            Block above = world.getBlockAt(next.getBlockX(), next.getBlockY() + 1, next.getBlockZ());
            if (above.getType().isSolid()) {
                // A two-block wall: nothing to climb. Hold position rather than jitter into it.
                return;
            }
            next.add(0, 1, 0);
        } else {
            // Follow the ground down so it does not hover after walking off a lip.
            Block below = world.getBlockAt(next.getBlockX(), next.getBlockY() - 1, next.getBlockZ());
            if (!below.getType().isSolid()) {
                next.subtract(0, 1, 0);
            }
        }
        next.setYaw((float) Math.toDegrees(Math.atan2(-direction.getX(), direction.getZ())));
        next.setPitch(0);
        mannequin.teleport(next);
    }

    // --------------------------------------------------------------- outcomes

    /** The owner recorded on a mannequin, or null if it is not one of ours. */
    public UUID ownerOf(Entity entity) {
        if (entity == null) {
            return null;
        }
        String raw = entity.getPersistentDataContainer()
                .get(ownerKey(plugin), PersistentDataType.STRING);
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * Whether {@code damager} is allowed to hurt {@code entity}.
     *
     * <p>Only the owner may. Anyone else gets no damage and no knockback, which is what keeps the
     * fight personal and stops a geared player from clearing everyone else's reflection for them.
     */
    public boolean canDamage(Entity entity, Entity damager) {
        UUID owner = ownerOf(entity);
        if (owner == null) {
            return true;
        }
        // An arrow is the damager in its own right, so look through it to whoever fired it.
        Object source = damager instanceof Projectile projectile
                ? projectile.getShooter() : damager;
        return source instanceof Player player && player.getUniqueId().equals(owner);
    }

    /** Player killed their reflection: roll its own table, separate from the crate tables. */
    public void onReflectionKilled(Entity entity, Player killer) {
        UUID owner = ownerOf(entity);
        if (owner == null) {
            return;
        }
        mirrors.remove(owner);
        Player player = killer != null ? killer : Bukkit.getPlayer(owner);
        if (player == null) {
            return;
        }
        LootTable table = LootTable.fromSection(config(), "loot_table", plugin.getLogger());
        if (!table.isEmpty()) {
            for (ItemStack item : table.roll(Math.max(1, config().getInt("loot_rolls", 3)))) {
                CrateManager.give(player, item);
            }
        }
        int payout = config().getInt("kill_payout", 8);
        if (payout > 0) {
            plugin.points().add(player.getUniqueId(), payout);
        }
        plugin.messages().sendNamed(player, "event.reflection_killed",
                "points", payout, "balance", plugin.points().balance(player.getUniqueId()));
        Sounds.toPlayer(player, config().getString("kill_sound", "entity.player.levelup"),
                0.8f, 0.6f);
    }

    /**
     * The reflection killed the player. Applies the configured effects on top of the normal death
     * cost.
     *
     * <p>Explicitly: this is ONE death and it costs ONE death penalty. The effects below are the
     * extra sting; they never touch a balance. {@code PointsListener} owns the point cost.
     */
    public void onPlayerDeath(Player player) {
        if (player == null || !running()) {
            return;
        }
        Mirror mirror = mirrors.get(player.getUniqueId());
        if (mirror == null) {
            return;
        }
        // Only penalise a death the reflection actually caused: the player may simply have fallen
        // in a hole while it was chasing them, and that is an ordinary death.
        boolean killedByReflection = player.getLastDamageCause()
                instanceof EntityDamageByEntityEvent byEntity
                && byEntity.getDamager().getUniqueId().equals(mirror.entity);
        if (!killedByReflection) {
            return;
        }
        penaltyEffects().forEach(player::addPotionEffect);
        plugin.messages().sendNamed(player, "event.reflection_beat_you");
    }

    private List<PotionEffect> penaltyEffects() {
        List<PotionEffect> out = new ArrayList<>();
        int seconds = Math.max(1, config().getInt("penalty_seconds", 45));
        ConfigurationSection section = config().getConfigurationSection("penalty_effects");
        if (section == null) {
            return out;
        }
        for (String key : section.getKeys(false)) {
            PotionEffectType type = resolveEffect(key);
            if (type == null) {
                plugin.getLogger().warning("Unknown reflection penalty effect '" + key
                        + "' - skipped.");
                continue;
            }
            out.add(new PotionEffect(type, seconds * 20, Math.max(0, section.getInt(key)),
                    false, true, true));
        }
        return out;
    }

    private static PotionEffectType resolveEffect(String key) {
        NamespacedKey namespaced = NamespacedKey.fromString(key.toLowerCase(Locale.ROOT));
        return namespaced == null ? null : Registry.EFFECT.get(namespaced);
    }

    // ---------------------------------------------------------------- cleanup

    @Override
    protected void end() {
        clearDark();
        // Anything still standing vanishes in particles: no penalty, no reward.
        for (Mirror mirror : mirrors.values()) {
            Entity entity = Bukkit.getEntity(mirror.entity);
            if (entity == null) {
                continue;
            }
            entity.getWorld().spawnParticle(Particle.CLOUD,
                    entity.getLocation().add(0, 1, 0), 30, 0.3, 0.9, 0.3, 0.01);
            Sounds.atLocation(config().getString("vanish_sound", "entity.illusioner.mirror_move"),
                    entity.getLocation(), 0.8f, 1.0f);
            entity.remove();
        }
        mirrors.clear();
        // The base class removes tracked entities too; this sweep also catches any whose owner left.
        sweepStrays();
    }

    /**
     * Removes every mannequin carrying our key from the loaded chunks of every world. One in an
     * unloaded chunk is caught by {@code StraySweeper} when that chunk loads.
     *
     * <p>Run on enable as well as on close, so a crash mid-window cannot leave a field of
     * red-armoured players standing around in the morning.
     */
    public int sweepStrays() {
        int removed = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntitiesByClasses(Mannequin.class)) {
                if (ownerOf(entity) == null) {
                    continue;
                }
                entity.remove();
                removed++;
            }
        }
        if (removed > 0) {
            plugin.getLogger().info("Swept " + removed + " leftover reflection mannequin(s).");
        }
        return removed;
    }
}
