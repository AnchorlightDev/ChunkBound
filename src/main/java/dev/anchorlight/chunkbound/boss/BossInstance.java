package dev.anchorlight.chunkbound.boss;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.util.Gear;
import dev.anchorlight.stonelib.cooldown.CooldownService;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.SmallFireball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * One live boss fight.
 *
 * <p>Most of the code here is not the boss's attacks. It is the answer to the ways players break a
 * scripted boss, and the ways a boss can stall an event that depends on it:
 *
 * <ul>
 *   <li><strong>Anti-cheese.</strong> Pillaring, boxing in, trenching and hiding are four different
 *       exploits with four different answers, all on by default.</li>
 *   <li><strong>Pursuit.</strong> A gate boss standing in an empty field is a stalled event, so it
 *       hunts, and it goes for whoever can actually fight it rather than the nearest or the
 *       weakest.</li>
 *   <li><strong>Attrition.</strong> The gate is a hard dependency, so a boss that cannot be killed
 *       stops the event. Past a soft timer the fight quietly turns.</li>
 * </ul>
 *
 * <p>Nothing here is specific to one boss. Abilities and auras are composed from config - see
 * {@link BossAbility} and {@link BossAura}.
 *
 * <p>"Tick" in this class usually means one run of {@link #tick()}, which happens every half
 * second, not one server tick (a twentieth of a second).
 */
public final class BossInstance {

    /** Server ticks between runs of {@link #tick()}: half a second. */
    private static final long TICK_PERIOD = 10L;

    /** Runs of {@link #tick()} per second, for turning a configured number of seconds into a count. */
    private static final int TICKS_PER_SECOND = 2;

    /** Runs of {@link #tick()} a boss must be confirmed absent before it counts as defeated. */
    private static final int GONE_CONFIRM_TICKS = 4;

    /** How far away a player can be and still draw the ranged fallback. */
    private static final double RANGED_FALLBACK_RADIUS = 40;

    /** Within this distance, and in sight, a boss counts as able to reach a player. */
    private static final double REACHABLE_DISTANCE = 6;

    private final ChunkBoundPlugin plugin;
    private final BossDefinition definition;
    private final Location spawnPoint;
    /**
     * What the leash is measured from: where the fight is, not where the boss first appeared.
     *
     * <p>It follows the boss while it hunts. Pinned to the spawn point, the leash hauled a gate
     * boss back the moment it set off after somebody, so it never reached anyone far away.
     */
    private Location leashPoint;
    private final int gateTier;

    private final List<UUID> members = new ArrayList<>();
    private final List<UUID> minions = new ArrayList<>();
    private final Map<UUID, Integer> campTicks = new HashMap<>();

    /**
     * Where each member was last actually observed.
     *
     * <p>{@link Bukkit#getEntity(UUID)} returns null for an entity in an unloaded chunk exactly as
     * it does for one that no longer exists, and the boss is persistent precisely so it survives
     * that. Without a last-known position there is no way to tell "gone" from "not loaded right
     * now", and the tick would read the second as the first.
     */
    private final Map<UUID, Location> lastSeen = new HashMap<>();

    /**
     * Rate limit for chatter lines, so a repeating mechanic does not repeat in chat.
     *
     * <p>StoneLib's, rather than a map of timestamps kept here. It is keyed by UUID and then by
     * string, so this fight's own id is the owner and the message key is the key - one instance's
     * cooldowns cannot leak into another's, which a static map would have got wrong the first time
     * two bosses were out at once.
     */
    private final CooldownService chatterCooldowns = new CooldownService();
    private final UUID chatterOwner = UUID.randomUUID();

    /** Consecutive ticks on which every member has been confirmed gone. See {@link #tick()}. */
    private int goneTicks;

    /** This fight's bossbar in the plugin's shared bar service, shown only to players in radius. */
    private final String barId;

    private BukkitTask abilityTask;
    private BukkitTask tickTask;

    private double sharedMaxHealth;
    private double sharedHealth;

    private final long spawnedAt = System.currentTimeMillis();
    private long lastEngagement = System.currentTimeMillis();

    private UUID pursuitTarget;
    private Location lastPosition;
    private int stuckTicks;
    private int noPathTicks;

    /** Deadlock valve: output falls and vulnerability rises once the fight overruns. */
    private double outputScale = 1.0;
    private double vulnerability = 1.0;

    private boolean dead;

    BossInstance(ChunkBoundPlugin plugin, BossDefinition definition, Location spawnPoint, int gateTier) {
        this.plugin = plugin;
        this.definition = definition;
        this.spawnPoint = spawnPoint.clone();
        this.leashPoint = spawnPoint.clone();
        this.gateTier = gateTier;
        this.barId = "boss:" + definition.id() + ":" + UUID.randomUUID();
    }

    // ------------------------------------------------------------------ reads

    public boolean gateBoss() {
        return gateTier >= 0;
    }

    public int gateTier() {
        return gateTier;
    }

    public BossDefinition definition() {
        return definition;
    }

    /** Damage multiplier applied to incoming hits by the deadlock valve. */
    public double vulnerability() {
        return vulnerability;
    }

    public long aliveSeconds() {
        return (System.currentTimeMillis() - spawnedAt) / 1000L;
    }

    public boolean dead() {
        return dead;
    }

    public List<LivingEntity> members() {
        List<LivingEntity> out = new ArrayList<>();
        for (UUID uuid : members) {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity instanceof LivingEntity living && !living.isDead()) {
                lastSeen.put(uuid, living.getLocation());
                out.add(living);
            }
        }
        return out;
    }

    /**
     * True only when every member is <em>confirmed</em> gone - not merely unresolvable.
     *
     * <p>A member that will not resolve is only treated as gone if the chunk it was last seen in is
     * loaded, because then the server would have handed it back if it still existed. If that chunk
     * is unloaded the boss is simply out of view: still alive, still hostile, and about to be
     * handed back the moment somebody walks over.
     *
     * <p>Treating an empty {@code members()} as a death is a bug this class once had. A boss wandered
     * out of any loaded chunk, the tick read that as a kill and paid everyone out - then
     * {@link #cleanup()} iterated the same empty list and removed nothing, so the "dead" boss
     * walked back in and carried on killing people.
     */
    private boolean membersConfirmedGone() {
        for (UUID uuid : members) {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity != null && !entity.isDead()) {
                return false;
            }
            if (entity != null) {
                continue; // resolved and dead: genuinely gone.
            }
            Location where = lastSeen.get(uuid);
            if (where == null || where.getWorld() == null) {
                // Never observed at all - assume loading, not death. Not expected in practice:
                // spawnMember records a position for everything it adds.
                return false;
            }
            if (!where.getWorld().isChunkLoaded(where.getBlockX() >> 4, where.getBlockZ() >> 4)) {
                return false;
            }
        }
        return true;
    }

    public boolean owns(Entity entity) {
        return entity != null && members.contains(entity.getUniqueId());
    }

    public Location currentLocation() {
        List<LivingEntity> live = members();
        return live.isEmpty() ? spawnPoint : live.get(0).getLocation();
    }

    // ------------------------------------------------------------------ spawn

    void spawn() {
        World world = spawnPoint.getWorld();
        if (world == null) {
            plugin.getLogger().severe("Boss " + definition.id() + " has no world to spawn into.");
            return;
        }
        List<EntityType> types = definition.members();
        for (int i = 0; i < types.size(); i++) {
            // A pack is spread around the spawn point so its members do not suffocate in each other.
            double angle = (Math.PI * 2 / types.size()) * i;
            Location at = types.size() == 1 ? spawnPoint
                    : spawnPoint.clone().add(Math.cos(angle) * 2.0, 0, Math.sin(angle) * 2.0);
            spawnMember(world, types.get(i), at);
        }
        sharedMaxHealth = members().stream()
                .mapToDouble(BossInstance::maxHealth)
                .sum();
        sharedHealth = sharedMaxHealth;
        lastPosition = currentLocation();

        announceSpawn();
        startTasks();
    }

    /** Spawns one base mob, gives it the boss's attributes and starts tracking it as a member. */
    private void spawnMember(World world, EntityType type, Location at) {
        Entity entity = world.spawnEntity(at, type);
        if (!(entity instanceof LivingEntity living)) {
            entity.remove();
            return;
        }
        living.customName(MiniMessages.parse(definition.displayName()));
        living.setCustomNameVisible(true);
        living.setRemoveWhenFarAway(false);
        living.setPersistent(true);
        living.getPersistentDataContainer().set(BossManager.bossKey(plugin),
                PersistentDataType.STRING, definition.id());

        setAttribute(living, Attribute.MAX_HEALTH, definition.health());
        living.setHealth(Math.min(definition.health(), maxHealth(living)));
        setAttribute(living, Attribute.ATTACK_DAMAGE, definition.damage());
        setAttribute(living, Attribute.KNOCKBACK_RESISTANCE, definition.knockbackResistance());
        var speed = living.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) {
            speed.setBaseValue(speed.getBaseValue() * definition.speedMultiplier());
        }
        members.add(living.getUniqueId());
        lastSeen.put(living.getUniqueId(), living.getLocation());
        protectFromDaylight(living);
    }

    /**
     * Stops an undead boss burning away in the sun.
     *
     * <p>Zombies, skeletons and their kin ignite at sunrise, which for a <em>gate</em> boss is not
     * a difficulty knob - it is the fight resolving itself while nobody is looking. The tier is a
     * hard dependency for the border, so a boss that quietly cooked to death at dawn hands the ring
     * to a community that never swung at it, and a boss that burns down to a sliver makes the same
     * fight trivial or impossible depending on the hour it happened to spawn.
     *
     * <p>Two ways to stop it, both in config:
     * <ul>
     *   <li>{@code HELMET} - a genuine vanilla helmet, unbreakable and undroppable. Reads as
     *       deliberate in game, and other mobs already do it.</li>
     *   <li>{@code IMMUNE} - fire ticks cleared on the half-second tick. Invisible, and also covers
     *       lava and a fire aspect sword, which a helmet does not.</li>
     * </ul>
     * {@code BURN} keeps vanilla behaviour for anyone who wants it.
     */
    private void protectFromDaylight(LivingEntity living) {
        if (daylightRule() != DaylightRule.HELMET || !burnsInDaylight(living.getType())) {
            return;
        }
        var equipment = living.getEquipment();
        if (equipment == null || equipment.getHelmet() != null) {
            return;
        }
        String material = definition.raw().getString("daylight_helmet",
                plugin.configs().bosses().getString("daylight_helmet", "IRON_HELMET"));
        Material type = Material.matchMaterial(material == null ? "" : material);
        if (type == null) {
            plugin.getLogger().warning("Boss " + definition.id() + ": daylight_helmet '" + material
                    + "' is not a material - falling back to IRON_HELMET.");
            type = Material.IRON_HELMET;
        }
        ItemStack helmet = new ItemStack(type);
        var meta = helmet.getItemMeta();
        if (meta != null) {
            // Without this the helmet burns through in a few minutes and the boss starts cooking
            // anyway, which is worse than not fitting one: it depends on how long the fight ran.
            meta.setUnbreakable(true);
            helmet.setItemMeta(meta);
        }
        equipment.setHelmet(helmet);
        // A boss that drops its own helmet is a free armour piece for standing near it.
        equipment.setHelmetDropChance(0f);
    }

    /**
     * Whether this mob would actually catch fire at sunrise.
     *
     * <p>Only the ones that burn get a helmet. Fitting one to the Warden or the Ravagers would be
     * armour on a mob that was never in danger - visible in game, and confusing about what the
     * helmet is for. Note the omissions: a wither skeleton, a husk and a zombified piglin are all
     * undead and none of them burn, so an "is it undead" test would put helmets on all three.
     */
    private static boolean burnsInDaylight(EntityType type) {
        return switch (type) {
            case ZOMBIE, ZOMBIE_VILLAGER, DROWNED, SKELETON, STRAY, BOGGED, PHANTOM -> true;
            default -> false;
        };
    }

    /** How this boss should be kept from burning. Per-boss, falling back to the file-wide default. */
    private DaylightRule daylightRule() {
        String configured = definition.raw().getString("daylight",
                plugin.configs().bosses().getString("daylight_default", "HELMET"));
        try {
            return DaylightRule.valueOf(configured.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException ex) {
            plugin.getLogger().warning("Boss " + definition.id() + ": daylight '" + configured
                    + "' is not one of BURN, HELMET, IMMUNE - using HELMET.");
            return DaylightRule.HELMET;
        }
    }

    /** What to do about a boss that would otherwise burn in daylight. */
    private enum DaylightRule {
        /** Vanilla. The boss burns. */
        BURN,
        /** An unbreakable, undroppable helmet - vanilla's own answer. */
        HELMET,
        /** Fire put out every half second: covers lava and fire aspect too, not just the sun. */
        IMMUNE
    }

    private static double maxHealth(LivingEntity entity) {
        var attribute = entity.getAttribute(Attribute.MAX_HEALTH);
        return attribute == null ? entity.getHealth() : attribute.getValue();
    }

    private static void setAttribute(LivingEntity entity, Attribute attribute, double value) {
        var instance = entity.getAttribute(attribute);
        if (instance != null && value > 0) {
            instance.setBaseValue(value);
        }
    }

    private void announceSpawn() {
        Location at = currentLocation();
        plugin.messages().sendNamed(Bukkit.getServer(), "boss.spawned",
                "name", definition.plainName(),
                "x", at.getBlockX(), "y", at.getBlockY(), "z", at.getBlockZ());
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(Title.title(
                    MiniMessages.parse(plugin.messages().raw("boss.spawn_title"),
                            "name", definition.plainName()),
                    MiniMessages.parse(plugin.messages().raw("boss.spawn_subtitle")),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3),
                            Duration.ofMillis(700))));
        }
        Sounds.toAll(definition.raw().getString("spawn_sound", "entity.wither.spawn"), 1.0f, 0.8f);
    }

    private void startTasks() {
        abilityTask = Bukkit.getScheduler().runTaskTimer(plugin, this::ability,
                definition.abilityIntervalTicks(), definition.abilityIntervalTicks());
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, TICK_PERIOD, TICK_PERIOD);
    }

    /** Half-second housekeeping: bossbar, auras, anti-cheese, pursuit, attrition, death check. */
    private void tick() {
        List<LivingEntity> live = members();
        if (live.isEmpty()) {
            if (!membersConfirmedGone()) {
                // Out of view, not dead. Say nothing and wait for the chunk to come back.
                goneTicks = 0;
                return;
            }
            // Confirmed over two seconds rather than on one tick, so a member mid-teleport between
            // worlds is not paid out as a kill.
            if (++goneTicks < GONE_CONFIRM_TICKS) {
                return;
            }
            onDefeated(null);
            return;
        }
        goneTicks = 0;
        if (daylightRule() == DaylightRule.IMMUNE) {
            live.forEach(member -> member.setFireTicks(0));
            liveMinions().forEach(minion -> minion.setFireTicks(0));
        }
        updateBossBar(live);
        auras();
        antiCheese(live);
        pursue(live);
        attrition(live);
    }

    /**
     * Refreshes the bar and its audience.
     *
     * <p>The radius-scoped show/hide is StoneLib's {@code ProgressBars}, which applies the
     * audience as a delta. Re-showing a bossbar to someone who already has it every half second is
     * what makes a scoped bar flicker.
     */
    private void updateBossBar(List<LivingEntity> live) {
        double current = definition.sharedPool()
                ? sharedHealth
                : live.stream().mapToDouble(LivingEntity::getHealth).sum();
        float progress = sharedMaxHealth <= 0 ? 1f
                : (float) Math.clamp(current / sharedMaxHealth, 0.0, 1.0);

        if (!plugin.bars().has(barId)) {
            plugin.bars().scoped(barId, MiniMessages.parse(definition.displayName()), progress,
                    BossBar.Color.RED, BossBar.Overlay.PROGRESS,
                    currentLocation(), definition.bossbarRadius());
        } else {
            plugin.bars().progress(barId, progress);
            plugin.bars().moveTo(barId, currentLocation());
        }
    }

    // -------------------------------------------------------------- abilities

    /** Continuous effects, applied to everyone in aura range. */
    private void auras() {
        if (definition.auras().isEmpty()) {
            return;
        }
        Location at = currentLocation();
        List<Player> nearby = nearbyPlayers(at, definition.auraRadius());
        if (nearby.isEmpty()) {
            return;
        }
        int amplifier = definition.auraAmplifier();
        for (BossAura aura : definition.auras()) {
            for (PotionEffectType effect : aura.effects()) {
                for (Player player : nearby) {
                    // 120 ticks with a 10-tick refresh: comfortably longer than the gap, so the
                    // effect never visibly stutters, but short enough to drop off on leaving.
                    player.addPotionEffect(new PotionEffect(effect, 120, amplifier, false, true, true));
                }
            }
        }
    }

    /** Every ability the boss has, fired together on the shared timer. */
    private void ability() {
        List<LivingEntity> live = members();
        if (live.isEmpty()) {
            return;
        }
        Location at = currentLocation();
        for (BossAbility ability : definition.abilities()) {
            switch (ability) {
                case SUMMON_GUARDS -> summonGuards(at);
                case HEAL_WHILE_GUARDED -> healWhileGuarded(live);
                case PULL_PLAYERS -> pullNearbyPlayers(at);
                case RETARGET -> retarget(live, at);
                case BLIND_NEARBY -> blindNearby(at);
                case SHOCKWAVE -> shockwave(at);
            }
        }
    }

    /** A ring of skeleton guards. Kill them or get overwhelmed - the boss heals while they live. */
    private void summonGuards(Location at) {
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        int alive = liveMinions().size();
        int max = definition.raw().getInt("max_guards", 8);
        if (alive >= max) {
            return;
        }
        int count = Math.min(max - alive, definition.raw().getInt("guards_per_summon", 4));
        double radius = definition.raw().getDouble("guard_ring_radius", 4.0);
        for (int i = 0; i < count; i++) {
            double angle = (Math.PI * 2 / Math.max(1, count)) * i;
            Location spot = at.clone().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            Entity guard = world.spawnEntity(spot, EntityType.SKELETON);
            if (guard instanceof Skeleton skeleton) {
                skeleton.setRemoveWhenFarAway(false);
                skeleton.getPersistentDataContainer().set(BossManager.bossKey(plugin),
                        PersistentDataType.STRING, definition.id() + "_guard");
                // Guards burn at dawn like anything else undead, and for HEAL_WHILE_GUARDED that
                // silently decides the fight: the boss stops healing because the sun came up.
                protectFromDaylight(skeleton);
                minions.add(skeleton.getUniqueId());
            }
        }
        chatter("boss.guards_summoned", 20_000L, "name", definition.plainName());
    }

    private void healWhileGuarded(List<LivingEntity> live) {
        if (liveMinions().isEmpty()) {
            return;
        }
        double heal = definition.raw().getDouble("heal_per_interval", 20.0);
        for (LivingEntity member : live) {
            member.setHealth(Math.min(maxHealth(member), member.getHealth() + heal));
        }
        if (definition.sharedPool()) {
            sharedHealth = Math.min(sharedMaxHealth, sharedHealth + heal);
        }
    }

    /** Drags everyone toward the boss, which doubles as its answer to being kited. */
    private void pullNearbyPlayers(Location at) {
        double radius = definition.raw().getDouble("pull_radius", 20.0);
        double strength = definition.raw().getDouble("pull_strength", 0.9);
        for (Player player : nearbyPlayers(at, radius)) {
            Vector direction = at.toVector().subtract(player.getLocation().toVector());
            if (direction.lengthSquared() < 0.01) {
                continue;
            }
            player.setVelocity(direction.normalize().multiply(strength).setY(0.35));
        }
    }

    private void retarget(List<LivingEntity> live, Location at) {
        Player nearest = nearestPlayer(at, definition.raw().getDouble("retarget_radius", 40.0));
        if (nearest == null) {
            return;
        }
        for (LivingEntity member : live) {
            if (member instanceof Mob mob) {
                mob.setTarget(nearest);
            }
        }
    }

    private void blindNearby(Location at) {
        int seconds = definition.raw().getInt("blind_seconds", 4);
        for (Player player : nearbyPlayers(at, definition.auraRadius())) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                    seconds * 20, 0, false, true, true));
        }
    }

    /** Throws everyone in close up and back, breaking up a melee pile-on. */
    private void shockwave(Location at) {
        double radius = definition.raw().getDouble("shockwave_radius", 6.0);
        double strength = definition.raw().getDouble("shockwave_strength", 1.1);
        World world = at.getWorld();
        if (world != null) {
            world.spawnParticle(Particle.EXPLOSION, at.clone().add(0, 1, 0), 10, 1.5, 0.5, 1.5, 0.01);
        }
        for (Player player : nearbyPlayers(at, radius)) {
            Vector away = player.getLocation().toVector().subtract(at.toVector());
            if (away.lengthSquared() < 0.01) {
                away = new Vector(0, 1, 0);
            }
            player.setVelocity(away.normalize().multiply(strength).setY(0.6));
        }
        Sounds.atLocation(definition.raw().getString("shockwave_sound",
                "entity.generic.explode"), at, 1.0f, 0.7f);
    }

    // ------------------------------------------------------------ anti-cheese

    private void antiCheese(List<LivingEntity> live) {
        var rules = definition.antiCheese();
        Location at = currentLocation();

        if (rules.leash()) {
            for (LivingEntity member : live) {
                // World first: distance() throws across worlds, and a boss can walk into a portal.
                if (!member.getWorld().equals(leashPoint.getWorld())
                        || member.getLocation().distance(leashPoint) > rules.leashDistance()) {
                    member.teleport(leashPoint);
                    // Once per leash event, not once per pack member per tick.
                    chatter("boss.leashed", 30_000L, "name", definition.plainName());
                }
            }
        }
        if (rules.antiCamp()) {
            checkCamping(at, rules.campHeight(), rules.campSeconds());
        }
        if (rules.stuckCheck()) {
            checkStuck(live, at, rules.stuckSeconds(), rules.stuckDistance());
        }
        if (rules.rangedFallback()) {
            checkRangedFallback(live, at, rules.rangedAfterSeconds());
        }
    }

    /** Pillaring is answered by pulling the player back down toward the boss. */
    private void checkCamping(Location at, double heightAboveGround, int seconds) {
        int threshold = Math.max(1, seconds * TICKS_PER_SECOND);
        for (Player player : nearbyPlayers(at, definition.antiCheese().noBuildRadius())) {
            World world = player.getWorld();
            int ground = world.getHighestBlockYAt(player.getLocation());
            boolean high = player.getLocation().getY() - ground > heightAboveGround;
            if (!high) {
                campTicks.remove(player.getUniqueId());
                continue;
            }
            int ticks = campTicks.merge(player.getUniqueId(), 1, Integer::sum);
            if (ticks < threshold) {
                continue;
            }
            campTicks.remove(player.getUniqueId());
            Vector pull = at.toVector().subtract(player.getLocation().toVector());
            player.setVelocity(pull.lengthSquared() < 0.01 ? new Vector(0, -0.6, 0)
                    : pull.normalize().multiply(0.7).setY(-0.4));
            plugin.messages().sendNamed(player, "boss.anti_camp", "name", definition.plainName());
        }
    }

    /**
     * A boss that has not moved while players are in range is in a trench, a pit or a box.
     *
     * <p>Either it teleports out or it starts eating the walls - one mechanic that kills all three.
     */
    private void checkStuck(List<LivingEntity> live, Location at, int seconds, double minMovement) {
        Player nearest = nearestPlayer(at, definition.antiCheese().noBuildRadius() * 2);
        if (nearest == null) {
            stuckTicks = 0;
            lastPosition = at;
            return;
        }
        if (lastPosition != null && lastPosition.getWorld() != null
                && lastPosition.getWorld().equals(at.getWorld())
                && lastPosition.distance(at) < minMovement) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
        }
        lastPosition = at;
        if (stuckTicks < seconds * TICKS_PER_SECOND) {
            return;
        }
        stuckTicks = 0;
        if (definition.raw().getBoolean("stuck_teleports", true)) {
            live.forEach(member -> member.teleport(nearest.getLocation()));
            chatter("boss.unstuck", 30_000L, "name", definition.plainName());
        } else {
            breakSurroundings(at);
        }
    }

    private void breakSurroundings(Location at) {
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        int radius = 2;
        for (int x = -radius; x <= radius; x++) {
            for (int y = 0; y <= 2; y++) {
                for (int z = -radius; z <= radius; z++) {
                    Block block = world.getBlockAt(at.getBlockX() + x, at.getBlockY() + y,
                            at.getBlockZ() + z);
                    if (block.getType() != Material.AIR && block.getType().getHardness() >= 0) {
                        block.breakNaturally();
                    }
                }
            }
        }
    }

    /** If the boss cannot reach anybody, hiding stops working: it starts throwing things instead. */
    private void checkRangedFallback(List<LivingEntity> live, Location at, int afterSeconds) {
        Player nearest = nearestPlayer(at, RANGED_FALLBACK_RADIUS);
        if (nearest == null) {
            noPathTicks = 0;
            return;
        }
        boolean reachable = live.stream().anyMatch(member ->
                member.hasLineOfSight(nearest)
                        && member.getLocation().distance(nearest.getLocation()) < REACHABLE_DISTANCE);
        if (reachable) {
            noPathTicks = 0;
            return;
        }
        noPathTicks++;
        if (noPathTicks < afterSeconds * TICKS_PER_SECOND) {
            return;
        }
        noPathTicks = 0;
        for (LivingEntity member : live) {
            Vector direction = nearest.getEyeLocation().toVector()
                    .subtract(member.getEyeLocation().toVector()).normalize();
            SmallFireball projectile = member.getWorld().spawn(
                    member.getEyeLocation().add(direction), SmallFireball.class);
            projectile.setShooter(member);
            projectile.setDirection(direction);
        }
    }

    // --------------------------------------------------------------- pursuit

    /**
     * A gate boss standing still in an empty field is a stalled event, so bosses hunt.
     *
     * <p>Target selection is weighted toward the better-geared player rather than the nearest or
     * the weakest, so it does not end up farming the least equipped person on the server. Beyond a
     * walking-distance cap it teleports, telegraphed.
     *
     * <p>There is no de-aggro and no reset. If it loses everyone it re-targets and keeps walking.
     */
    private void pursue(List<LivingEntity> live) {
        if (!pursuitEnabled()) {
            return;
        }
        Location at = currentLocation();
        double engagement = pursuitDouble("engagement_range", 24.0);
        if (!nearbyPlayers(at, engagement).isEmpty()) {
            lastEngagement = System.currentTimeMillis();
            return;
        }
        long idleSeconds = (System.currentTimeMillis() - lastEngagement) / 1000L;
        if (idleSeconds < pursuitInt("no_engagement_seconds", 15)) {
            return;
        }
        Player target = resolveTarget(at);
        if (target == null) {
            return;
        }
        double distance = target.getWorld().equals(at.getWorld())
                ? target.getLocation().distance(at) : Double.MAX_VALUE;

        if (distance > pursuitDouble("teleport_distance", 200.0)) {
            teleportTo(live, target);
            leashPoint = target.getLocation();
            return;
        }
        leashPoint = at.clone();
        for (LivingEntity member : live) {
            if (!(member instanceof Mob mob)) {
                continue;
            }
            mob.setTarget(target);
            try {
                mob.getPathfinder().moveTo(target, pursuitDouble("walk_speed_multiplier", 1.1));
            } catch (RuntimeException ex) {
                // Pathfinding can refuse a target across a world edge. Walking is best-effort; the
                // teleport cap above is what guarantees the boss arrives eventually.
                mob.getPathfinder().stopPathfinding();
            }
        }
    }

    /**
     * Keeps the current target while it is still valid, so the boss does not dither between
     * players every half second, and otherwise picks a new one weighted by gear.
     */
    private Player resolveTarget(Location at) {
        Player existing = pursuitTarget == null ? null : Bukkit.getPlayer(pursuitTarget);
        if (isValidTarget(existing, at)) {
            return existing;
        }
        Player chosen = pickByGear(at);
        pursuitTarget = chosen == null ? null : chosen.getUniqueId();
        return chosen;
    }

    private boolean isValidTarget(Player player, Location at) {
        return player != null && player.isOnline() && !player.isDead()
                && player.getGameMode() != GameMode.SPECTATOR
                && player.getWorld().equals(at.getWorld());
    }

    /**
     * Weighted random over gear score.
     *
     * <p>Weighted rather than "pick the best" so the same player is not hounded for a whole fight,
     * and so a well-equipped group shares the attention.
     */
    private Player pickByGear(Location at) {
        World world = at.getWorld();
        if (world == null) {
            return null;
        }
        List<Player> candidates = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double total = 0;
        for (Player player : world.getPlayers()) {
            if (!isValidTarget(player, at)) {
                continue;
            }
            double weight = Math.pow(Gear.score(player), pursuitDouble("gear_weight_exponent", 2.0));
            candidates.add(player);
            weights.add(weight);
            total += weight;
        }
        if (candidates.isEmpty() || total <= 0) {
            return null;
        }
        double roll = Math.random() * total;
        double running = 0;
        for (int i = 0; i < candidates.size(); i++) {
            running += weights.get(i);
            if (roll <= running) {
                return candidates.get(i);
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    /** Telegraphed: particles and a sound at the origin, and a warning to anyone in radius. */
    private void teleportTo(List<LivingEntity> live, Player target) {
        Location origin = currentLocation();
        World world = origin.getWorld();
        if (world != null) {
            world.spawnParticle(Particle.LARGE_SMOKE, origin.clone().add(0, 1, 0),
                    60, 1.0, 1.5, 1.0, 0.02);
            Sounds.atLocation(definition.raw().getString("teleport_sound",
                    "entity.enderman.teleport"), origin, 1.2f, 0.6f);
        }
        Location destination = target.getLocation();
        for (LivingEntity member : live) {
            member.teleport(destination.clone().add(
                    (Math.random() - 0.5) * 4, 0, (Math.random() - 0.5) * 4));
        }
        lastEngagement = System.currentTimeMillis();
        for (Player nearby : nearbyPlayers(destination, definition.bossbarRadius())) {
            plugin.messages().sendNamed(nearby, "boss.pursuit_teleport",
                    "name", definition.plainName());
        }
        Sounds.atLocation(definition.raw().getString("teleport_sound",
                "entity.enderman.teleport"), destination, 1.2f, 0.6f);
    }

    private boolean pursuitEnabled() {
        if (!plugin.configs().bosses().getBoolean("pursuit.enabled", true)) {
            return false;
        }
        return definition.raw().getBoolean("pursuit.enabled", true);
    }

    private double pursuitDouble(String key, double fallback) {
        return definition.raw().getDouble("pursuit." + key,
                plugin.configs().bosses().getDouble("pursuit." + key, fallback));
    }

    private int pursuitInt(String key, int fallback) {
        return definition.raw().getInt("pursuit." + key,
                plugin.configs().bosses().getInt("pursuit." + key, fallback));
    }

    // ------------------------------------------------------- deadlock valves

    /**
     * The gate is a hard dependency, so a boss that cannot be killed stops the event.
     *
     * <p>Past the soft timer the fight quietly begins to turn: the boss deals a little less and
     * takes a little more, capped so it never becomes trivial. Nothing is announced - it should
     * feel like the fight is turning, not like a switch was flipped.
     */
    private void attrition(List<LivingEntity> live) {
        if (!plugin.configs().bosses().getBoolean("deadlock.enabled", true)) {
            return;
        }
        long soft = plugin.configs().bosses().getLong("deadlock.soft_timer_seconds", 2400);
        if (aliveSeconds() < soft) {
            return;
        }
        double step = plugin.configs().bosses().getDouble("deadlock.step_per_tick", 0.002);
        double minOutput = plugin.configs().bosses().getDouble("deadlock.min_damage_output", 0.6);
        double maxVulnerability = plugin.configs().bosses().getDouble("deadlock.max_vulnerability", 1.5);

        double previousOutput = outputScale;
        outputScale = Math.max(minOutput, outputScale - step);
        vulnerability = Math.min(maxVulnerability, vulnerability + step);

        if (previousOutput == outputScale) {
            return;
        }
        for (LivingEntity member : live) {
            var attack = member.getAttribute(Attribute.ATTACK_DAMAGE);
            if (attack != null) {
                attack.setBaseValue(Math.max(1.0, definition.damage() * outputScale));
            }
        }
    }

    /**
     * The kill payout climbs over the same window, so a long fight draws more people in rather
     * than fewer. Capped, so a stalled boss does not become the whole economy.
     */
    public int currentPayout() {
        if (!plugin.configs().bosses().getBoolean("deadlock.enabled", true)) {
            return definition.payout();
        }
        long soft = plugin.configs().bosses().getLong("deadlock.soft_timer_seconds", 2400);
        long over = aliveSeconds() - soft;
        if (over <= 0) {
            return definition.payout();
        }
        double perMinute = plugin.configs().bosses().getDouble("deadlock.payout_bonus_per_minute", 0.05);
        double cap = plugin.configs().bosses().getDouble("deadlock.payout_multiplier_cap", 2.0);
        double multiplier = Math.min(cap, 1.0 + (over / 60.0) * perMinute);
        return (int) Math.round(definition.payout() * multiplier);
    }

    /**
     * Staff override. Resolves the fight exactly as a real kill would, payout and broadcast
     * included, so nothing on the player side reveals that it was forced. The console says so.
     */
    public void forceDefeat() {
        plugin.getLogger().warning("STAFF OVERRIDE: " + definition.id()
                + " killed by command after " + aliveSeconds()
                + "s alive. Players see the normal defeat broadcast.");
        onDefeated(null);
    }

    // ---------------------------------------------------------------- damage

    /** Routes damage through the shared pool for a pack; a single boss uses vanilla health. */
    public void onMemberDamaged(LivingEntity member, double finalDamage) {
        if (!definition.sharedPool()) {
            return;
        }
        sharedHealth = Math.max(0, sharedHealth - finalDamage);
        List<LivingEntity> live = members();
        if (live.isEmpty()) {
            return;
        }
        double perMember = sharedHealth / live.size();
        for (LivingEntity entity : live) {
            entity.setHealth(Math.max(0.5, Math.min(maxHealth(entity), perMember)));
        }
        if (sharedHealth <= 0) {
            live.forEach(entity -> entity.setHealth(0));
        }
    }

    /**
     * Drops a dead member. In a pack with a shared health pool the survivors speed up; the last
     * death ends the fight.
     */
    public void onMemberDied(LivingEntity member, Player killer) {
        members.remove(member.getUniqueId());
        if (definition.sharedPool()) {
            double boost = definition.raw().getDouble("speed_boost_per_death", 1.25);
            for (LivingEntity survivor : members()) {
                var speed = survivor.getAttribute(Attribute.MOVEMENT_SPEED);
                if (speed != null) {
                    speed.setBaseValue(speed.getBaseValue() * boost);
                }
            }
            if (!members().isEmpty()) {
                chatter("boss.pack_enraged", 10_000L, "name", definition.plainName());
                return;
            }
        }
        if (members().isEmpty()) {
            onDefeated(killer);
        }
    }

    /**
     * Fight chatter: sent to the people who can see the fight, and never twice inside its cooldown.
     *
     * <p>These lines used to be {@code sendNamed(Bukkit.getServer(), ...)} - a server-wide
     * broadcast, uncapped. Inside a one-chunk border the boss is cornered by definition, so the
     * stuck check fires on its timer forever and "has found its way out" went to everyone on the
     * server every ten seconds. Eight identical lines in a row is not atmosphere, it is a wall that
     * buries the death messages and the points a player actually needs to read.
     *
     * <p>Scoped rather than merely throttled, because somebody mining two thousand blocks away has
     * no use for the state of a fight they cannot see. The beats that <em>are</em> everyone's
     * business - a boss spawning, a boss dying, the border moving - stay server-wide.
     */
    private void chatter(String key, long cooldownMillis, Object... pairs) {
        if (chatterCooldowns.isOnCooldown(chatterOwner, key)) {
            return;
        }
        chatterCooldowns.applyMillis(chatterOwner, key, cooldownMillis);
        var message = plugin.messages().getNamed(key, pairs);
        for (Player player : nearbyPlayers(currentLocation(), definition.bossbarRadius())) {
            player.sendMessage(message);
        }
    }

    private void onDefeated(Player killer) {
        if (dead) {
            return;
        }
        dead = true;
        int payout = currentPayout();
        plugin.messages().sendNamed(Bukkit.getServer(), "boss.defeated",
                "name", definition.plainName(), "points", payout);
        Sounds.toAll(definition.raw().getString("death_sound", "ui.toast.challenge_complete"),
                1.0f, 1.0f);

        for (Player player : Bukkit.getOnlinePlayers()) {
            plugin.points().add(player.getUniqueId(), payout);
            plugin.messages().sendNamedActionBar(player, "boss.payout",
                    "points", payout,
                    "balance", plugin.points().balance(player.getUniqueId()));
        }
        if (killer != null && definition.killerBonus() > 0) {
            plugin.points().add(killer.getUniqueId(), definition.killerBonus());
            plugin.messages().sendNamed(killer, "boss.killer_bonus",
                    "points", definition.killerBonus());
        }
        cleanup();
        plugin.bosses().forget(this);

        // The boss was stage two of its tier (stage one is the contributions), so the ring opens.
        if (gateBoss()) {
            plugin.gates().onGateBossDefeated(gateTier);
        }
    }

    /** Removes the boss, its minions and the bossbar. Called on defeat and on plugin disable. */
    public void cleanup() {
        if (abilityTask != null) {
            abilityTask.cancel();
            abilityTask = null;
        }
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        plugin.bars().remove(barId);
        for (UUID uuid : members) {
            removeEvenIfUnloaded(uuid);
        }
        for (Entity minion : liveMinions()) {
            minion.remove();
        }
        members.clear();
        minions.clear();
        campTicks.clear();
        lastSeen.clear();
    }

    /**
     * Removes a member, loading the chunk it was last seen in if it is not currently resolvable.
     *
     * <p>Cleanup works from the stored ids rather than from {@code members()}, which only returns
     * loaded entities. With nobody near the boss that list is empty, so cleanup would do nothing
     * to a boss that was still alive.
     */
    private void removeEvenIfUnloaded(UUID uuid) {
        Entity entity = Bukkit.getEntity(uuid);
        if (entity == null) {
            Location where = lastSeen.get(uuid);
            if (where == null || where.getWorld() == null) {
                return;
            }
            where.getWorld().getChunkAt(where).load();
            entity = Bukkit.getEntity(uuid);
        }
        if (entity != null) {
            entity.remove();
        }
    }

    /**
     * Every id this fight owns - the boss's own members and its guards.
     *
     * <p>Read by the stray sweeper. A boss is persistent and never despawns, so the sweeper has to
     * be able to tell the one that is being fought from the one a restart left standing.
     */
    public List<UUID> trackedIds() {
        List<UUID> out = new ArrayList<>(members);
        out.addAll(minions);
        return out;
    }

    private List<Entity> liveMinions() {
        List<Entity> out = new ArrayList<>();
        for (UUID uuid : minions) {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity != null && !entity.isDead()) {
                out.add(entity);
            }
        }
        return out;
    }

    private List<Player> nearbyPlayers(Location at, double radius) {
        List<Player> out = new ArrayList<>();
        World world = at.getWorld();
        if (world == null) {
            return out;
        }
        double squared = radius * radius;
        for (Player player : world.getPlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            if (player.getLocation().distanceSquared(at) <= squared) {
                out.add(player);
            }
        }
        return out;
    }

    private Player nearestPlayer(Location at, double radius) {
        Player best = null;
        double bestDistance = radius * radius;
        for (Player player : nearbyPlayers(at, radius)) {
            double distance = player.getLocation().distanceSquared(at);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = player;
            }
        }
        return best;
    }
}
