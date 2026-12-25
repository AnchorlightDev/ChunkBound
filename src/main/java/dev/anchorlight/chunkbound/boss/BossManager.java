package dev.anchorlight.chunkbound.boss;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.boss.BossDefinition.AntiCheese;
import dev.anchorlight.stonelib.message.MiniMessages;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads boss definitions and tracks the live fights.
 *
 * <p>No boss-plugin dependency: each boss is one or more vanilla base mobs with cranked
 * attributes, composed abilities on a timer, and a bossbar.
 */
public final class BossManager {

    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    private final ChunkBoundPlugin plugin;
    private final Map<String, BossDefinition> definitions = new LinkedHashMap<>();
    private final List<BossInstance> active = new ArrayList<>();

    private org.bukkit.scheduler.BukkitTask trackerTask;

    public BossManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    public static NamespacedKey bossKey(ChunkBoundPlugin plugin) {
        return new NamespacedKey(plugin, "boss_id");
    }

    public void reload() {
        definitions.clear();
        ConfigurationSection root = plugin.configs().bosses().getConfigurationSection("bosses");
        if (root == null) {
            plugin.getLogger().warning("bosses.yml has no bosses section - no bosses are available.");
            return;
        }
        ConfigurationSection defaults =
                plugin.configs().bosses().getConfigurationSection("anti_cheese_defaults");

        for (String rawId : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(rawId);
            if (section == null) {
                continue;
            }
            String id = rawId.toLowerCase(Locale.ROOT);
            List<EntityType> members = parseMembers(section, id);
            if (members.isEmpty()) {
                plugin.getLogger().warning("Boss " + id + " has no valid base mob - skipped.");
                continue;
            }
            ConfigurationSection antiCheeseSection = section.getConfigurationSection("anti_cheese");
            AntiCheese antiCheese = antiCheeseSection != null
                    ? AntiCheese.from(antiCheeseSection)
                    : AntiCheese.from(defaults);

            definitions.put(id, new BossDefinition(
                    id,
                    section.getString("display_name", rawId),
                    members,
                    section.getDouble("health", 200.0),
                    section.getDouble("damage", 8.0),
                    section.getDouble("speed_multiplier", 1.0),
                    section.getDouble("knockback_resistance", 0.6),
                    Math.max(20, section.getInt("ability_interval_ticks", 400)),
                    BossAbility.parseList(section.getStringList("abilities"), id, plugin.getLogger()),
                    BossAura.parseList(section.getStringList("auras"), id, plugin.getLogger()),
                    section.getDouble("aura_radius", 12.0),
                    section.getInt("aura_amplifier", 1),
                    section.getBoolean("shared_pool", members.size() > 1),
                    section.getInt("payout", 25),
                    section.getInt("killer_bonus", 5),
                    section.getDouble("bossbar_radius", 64.0),
                    antiCheese,
                    section));
        }
        plugin.getLogger().info("Loaded " + definitions.size() + " boss definitions.");
    }

    private List<EntityType> parseMembers(ConfigurationSection section, String id) {
        List<EntityType> out = new ArrayList<>();
        List<String> configured = section.getStringList("members");
        if (configured.isEmpty()) {
            String single = section.getString("mob");
            if (single != null) {
                configured = List.of(single);
            }
        }
        for (String name : configured) {
            try {
                out.add(EntityType.valueOf(name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Boss " + id + " names unknown mob '" + name + "' - skipped.");
            }
        }
        return out;
    }

    public List<String> bossIds() {
        return new ArrayList<>(definitions.keySet());
    }

    public BossDefinition definition(String id) {
        return id == null ? null : definitions.get(id.toLowerCase(Locale.ROOT));
    }

    public List<BossInstance> active() {
        active.removeIf(BossInstance::dead);
        return new ArrayList<>(active);
    }

    /**
     * Spawns an ordinary boss. Returns the live instance, or null if the id or location is no good
     * or the event is not live.
     */
    public BossInstance spawn(String id, Location where) {
        return spawn(id, where, -1);
    }

    /**
     * Spawns a boss that gates a border tier.
     *
     * <p>Killing it is what opens the ring, so it also gets the actionbar tracker. Pursuit and the
     * deadlock valves are not special to gate bosses: every boss has them.
     */
    public BossInstance spawnGate(String id, Location where, int tierIndex) {
        return spawn(id, where, Math.max(0, tierIndex));
    }

    private BossInstance spawn(String id, Location where, int gateTier) {
        BossDefinition definition = definition(id);
        if (definition == null) {
            plugin.getLogger().warning("Unknown boss id: " + id);
            return null;
        }
        if (where == null || where.getWorld() == null) {
            plugin.getLogger().warning("Boss " + id + " has nowhere to spawn.");
            return null;
        }
        if (!plugin.schedule().live()) {
            plugin.getLogger().warning("Refusing to spawn " + id + " - the event is "
                    + plugin.schedule().phase() + ".");
            return null;
        }
        BossInstance instance = new BossInstance(plugin, definition, where, gateTier);
        active.add(instance);
        instance.spawn();
        startTracker();
        return instance;
    }

    /** The live gate boss, or null. The actionbar tracker and the displays at the hub use this. */
    public BossInstance activeGateBoss() {
        for (BossInstance instance : active()) {
            if (instance.gateBoss()) {
                return instance;
            }
        }
        return null;
    }

    /** Kills whatever boss is out. Staff valve of last resort - prefers the gate boss. */
    public boolean killActive() {
        BossInstance gate = activeGateBoss();
        if (gate != null) {
            gate.forceDefeat();
            return true;
        }
        List<BossInstance> live = active();
        if (live.isEmpty()) {
            return false;
        }
        live.get(0).forceDefeat();
        return true;
    }

    // ------------------------------------------------------ actionbar tracker

    /**
     * While a gate boss is alive, every player in its world gets a refreshed actionbar with the
     * distance and compass direction to it - the boss is a progression dependency, so nobody
     * should have to guess where it is.
     *
     * <p>This runs a few times a second for every player, so the boss position and the flattened
     * name are resolved once per pass rather than per player, and the task stops itself once no
     * gate boss is out.
     *
     * <p>Bossbars stay radius-only and are deliberately NOT made server-wide: the bar is for the
     * people at the fight, the actionbar is for everyone else.
     */
    private void startTracker() {
        if (trackerTask != null) {
            return;
        }
        long period = Math.max(5L, plugin.configs().bosses().getLong("tracker.refresh_ticks", 8L));
        trackerTask = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshTracker, period, period);
    }

    private void refreshTracker() {
        BossInstance gate = activeGateBoss();
        if (gate == null) {
            stopTracker();
            return;
        }
        if (!plugin.configs().bosses().getBoolean("tracker.enabled", true)) {
            return;
        }
        Location at = gate.currentLocation();
        World world = at.getWorld();
        if (world == null) {
            return;
        }
        String name = gate.definition().plainName();
        double bossX = at.getX();
        double bossZ = at.getZ();

        for (Player player : world.getPlayers()) {
            Location from = player.getLocation();
            double dx = bossX - from.getX();
            double dz = bossZ - from.getZ();
            int metres = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
            player.sendActionBar(MiniMessages.parse(
                    plugin.messages().raw("boss.tracker"),
                    "name", name,
                    "distance", metres,
                    "direction", compass(dx, dz)));
        }
    }

    /**
     * Eight-point compass from the vector between player and boss.
     *
     * <p>Minecraft's north is -Z, so the bearing is measured from -Z toward +X.
     */
    private static String compass(double dx, double dz) {
        double degrees = Math.toDegrees(Math.atan2(dx, -dz));
        int index = (int) Math.floor(((degrees + 360.0) % 360.0) / 45.0 + 0.5) % 8;
        return COMPASS[index];
    }

    private void stopTracker() {
        if (trackerTask != null) {
            trackerTask.cancel();
            trackerTask = null;
        }
    }

    /** The instance that owns this entity, if any. */
    public BossInstance instanceOf(Entity entity) {
        if (entity == null) {
            return null;
        }
        for (BossInstance instance : active) {
            if (instance.owns(entity)) {
                return instance;
            }
        }
        return null;
    }

    /**
     * The live boss whose no-build bubble covers this location, or null if building is allowed.
     *
     * <p>Checked against the boss's live position, so the bubble travels with the fight.
     */
    public BossInstance blockingInstanceAt(Location location) {
        if (location == null) {
            return null;
        }
        for (BossInstance instance : active()) {
            var rules = instance.definition().antiCheese();
            if (!rules.noBuildBubble()) {
                continue;
            }
            Location at = instance.currentLocation();
            if (at.getWorld() == null || !at.getWorld().equals(location.getWorld())) {
                continue;
            }
            if (at.distanceSquared(location) <= rules.noBuildRadius() * rules.noBuildRadius()) {
                return instance;
            }
        }
        return null;
    }

    void forget(BossInstance instance) {
        active.remove(instance);
    }

    public void shutdown() {
        stopTracker();
        for (BossInstance instance : new ArrayList<>(active)) {
            instance.cleanup();
        }
        active.clear();
    }
}
