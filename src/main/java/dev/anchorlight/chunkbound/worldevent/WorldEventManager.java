package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Schedules world events on a config-weighted roll.
 *
 * <p>None of them are dragon- or gate-dependent: an event that only fires during a boss fight is
 * an event most of the server never sees. What they <em>do</em> respect is a live stage two (the
 * boss, challenge or shard that finishes a tier) - dropping a mob wave on top of a gate boss makes
 * the one fight that gates progression unreadable, so scheduled events stand down while stage two
 * is running.
 *
 * <p>Only one event runs at a time. Two overlapping world events are indistinguishable from a bug
 * from the player's side, and two that both force the time of day would fight each other. The one
 * exception is a supply drop bought from the shop - see {@link #triggerSupplyDropAt}.
 *
 * <p>Intervals are stretched by the clock's {@code intervalScale}, so a frequency tuned for a
 * weekend does not become relentless over three weeks.
 */
public final class WorldEventManager {

    /** One configured, weighted event. */
    public record Weighted(String id, double weight, boolean enabled) {
    }

    private final ChunkBoundPlugin plugin;
    private final Map<String, WorldEvent> events = new LinkedHashMap<>();
    private final Map<String, Weighted> weights = new LinkedHashMap<>();

    private final BloodMoonEvent bloodMoon;
    private final SupplyDropEvent supplyDrop;
    private final SpawnerTowerEvent spawnerTower;
    private final ReflectionEvent reflection;

    private WorldEvent active;
    private BukkitTask task;

    public WorldEventManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.bloodMoon = new BloodMoonEvent(plugin);
        this.supplyDrop = new SupplyDropEvent(plugin);
        this.spawnerTower = new SpawnerTowerEvent(plugin);
        this.reflection = new ReflectionEvent(plugin);

        register(bloodMoon);
        register(new MobWaveEvent(plugin));
        register(supplyDrop);
        register(new MeteorEvent(plugin));
        register(new FogEvent(plugin));
        register(spawnerTower);
        register(reflection);
        register(new NetherBreachEvent(plugin));
    }

    private void register(WorldEvent event) {
        events.put(event.id(), event);
    }

    public void reload() {
        weights.clear();
        ConfigurationSection section = plugin.configs().events().getConfigurationSection("events");
        if (section == null) {
            plugin.getLogger().warning("events.yml has no events section - world events are off.");
            return;
        }
        for (String rawId : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(rawId);
            if (entry == null) {
                continue;
            }
            String id = rawId.toLowerCase(Locale.ROOT);
            if (!events.containsKey(id)) {
                plugin.getLogger().warning("events.yml configures unknown world event '" + id
                        + "' - ignored. Known: " + String.join(", ", events.keySet()));
                continue;
            }
            weights.put(id, new Weighted(id,
                    Math.max(0, entry.getDouble("weight", 1.0)),
                    entry.getBoolean("enabled", true)));
        }
        plugin.getLogger().info("World events: " + events.size() + " implemented, "
                + weights.values().stream().filter(Weighted::enabled).count() + " enabled.");
    }

    public void start() {
        stop();
        if (!plugin.configs().events().getBoolean("enabled", true)) {
            plugin.getLogger().info("World events are disabled in config.");
            return;
        }
        long base = Math.max(60L, plugin.configs().events().getLong("interval_seconds", 900));
        long scaled = Math.round(base * plugin.schedule().intervalScale());
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::roll,
                scaled * 20L, scaled * 20L);
        plugin.getLogger().info("World events every ~" + scaled + "s (base " + base
                + "s, scaled x" + String.format(Locale.ROOT, "%.2f",
                plugin.schedule().intervalScale()) + ").");
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /**
     * A crash can leave a previous run's entities standing. Swept on enable, before anything else
     * runs, so the morning after does not start with a field of leftover mannequins.
     */
    public void sweepStrays() {
        reflection.sweepStrays();
    }

    /** Picks and fires one event, if conditions allow. */
    private void roll() {
        if (!plugin.schedule().live() || active != null) {
            return;
        }
        if (plugin.gates().stageTwoLive()
                && plugin.configs().events().getBoolean("pause_during_stage_two", true)) {
            return;
        }
        if (plugin.getServer().getOnlinePlayers().isEmpty()) {
            return;
        }
        Weighted chosen = pickWeighted();
        if (chosen != null) {
            trigger(chosen.id(), null);
        }
    }

    private Weighted pickWeighted() {
        List<Weighted> candidates = new ArrayList<>();
        double total = 0;
        for (Weighted entry : weights.values()) {
            if (entry.enabled() && entry.weight() > 0) {
                candidates.add(entry);
                total += entry.weight();
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        double roll = ThreadLocalRandom.current().nextDouble() * total;
        double running = 0;
        for (Weighted entry : candidates) {
            running += entry.weight();
            if (roll <= running) {
                return entry;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    /**
     * Fires a named event.
     *
     * @param source who asked for it, or null when it was scheduled
     * @return false when the id is unknown, another event is running, or {@link WorldEvent#start}
     *         returned false
     */
    public boolean trigger(String id, String source) {
        return trigger(id, source, null);
    }

    /** As {@link #trigger(String, String)}, at a chosen place, or null to let the event choose. */
    public boolean trigger(String id, String source, Location where) {
        if (id == null) {
            return false;
        }
        WorldEvent event = events.get(id.toLowerCase(Locale.ROOT));
        if (event == null) {
            plugin.getLogger().warning("Unknown world event '" + id + "'. Known: "
                    + String.join(", ", events.keySet()));
            return false;
        }
        if (active != null) {
            plugin.getLogger().info("Refusing to start " + id + " - " + active.id()
                    + " is still running.");
            return false;
        }
        plugin.getLogger().info("World event: " + id
                + (source == null ? " (scheduled)" : " (triggered by " + source + ")"));
        if (!event.start(where)) {
            return false;
        }
        // start() can finish synchronously - an event with nothing to do stops itself - so only
        // hold it as active if it is genuinely still running.
        active = event.running() ? event : null;
        return true;
    }

    /** Called by an event when it has run its course. */
    public void onEventFinished(WorldEvent event) {
        event.stop();
        if (active == event) {
            active = null;
        }
    }

    public WorldEvent active() {
        return active;
    }

    /** Every registered event, running or not. The stray sweeper filters on {@code running()}. */
    public Collection<WorldEvent> all() {
        return events.values();
    }

    public List<String> eventIds() {
        return new ArrayList<>(events.keySet());
    }

    public boolean bloodMoonActive() {
        return bloodMoon.running();
    }

    public SpawnerTowerEvent spawnerTower() {
        return spawnerTower;
    }

    public ReflectionEvent reflection() {
        return reflection;
    }

    /**
     * A supply drop at a specific place, for a shop purchase.
     *
     * <p>Starts the event directly rather than through {@link #trigger(String, String)}, so it can
     * run alongside another event and does not become the active one.
     */
    public boolean triggerSupplyDropAt(Location where, String source) {
        return supplyDrop.dropAt(where, source);
    }

    /** Stops whatever is running and unwinds it. Scheduled rolls carry on. */
    public void stopActive() {
        for (WorldEvent event : events.values()) {
            event.stop();
        }
        active = null;
    }

    public void shutdown() {
        stop();
        stopActive();
    }
}
