package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Schedules world events on a config-weighted roll.
 *
 * <p>None of them are dragon- or gate-dependent: an event that only fires during a boss fight is
 * an event most of the server never sees. What they <em>do</em> respect is a live stage two -
 * dropping a mob wave on top of a gate boss makes the one fight that gates progression
 * unreadable, so events stand down while stage two is running.
 *
 * <p>Intervals are stretched by the clock's {@code intervalScale}, so a frequency tuned for a
 * weekend does not become relentless over three weeks.
 */
public final class WorldEventManager {

    /** One configured, weighted event. */
    public record Entry(String id, double weight, boolean enabled) {
    }

    private final ChunkBoundPlugin plugin;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private final BloodMoonEvent bloodMoon;
    private final MobWaveEvent mobWave;
    private final SupplyDropEvent supplyDrop;
    private final MeteorEvent meteor;

    private BukkitTask task;

    public WorldEventManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.bloodMoon = new BloodMoonEvent(plugin);
        this.mobWave = new MobWaveEvent(plugin);
        this.supplyDrop = new SupplyDropEvent(plugin);
        this.meteor = new MeteorEvent(plugin);
    }

    public void reload() {
        entries.clear();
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
            entries.put(id, new Entry(id,
                    Math.max(0, entry.getDouble("weight", 1.0)),
                    entry.getBoolean("enabled", true)));
        }
        plugin.getLogger().info("World events loaded: " + entries.size() + " configured, "
                + entries.values().stream().filter(Entry::enabled).count() + " enabled.");
    }

    public void start() {
        stop();
        if (!plugin.configs().events().getBoolean("enabled", true)) {
            plugin.getLogger().info("World events are disabled in config.");
            return;
        }
        long base = Math.max(60L, plugin.configs().events().getLong("interval_seconds", 900));
        long scaled = Math.round(base * plugin.schedule().intervalScale());
        long ticks = scaled * 20L;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::roll, ticks, ticks);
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

    /** Picks and fires one event, if conditions allow. */
    private void roll() {
        if (!plugin.schedule().live()) {
            return;
        }
        if (plugin.gates().stageTwoLive()
                && plugin.configs().events().getBoolean("pause_during_stage_two", true)) {
            return;
        }
        if (plugin.getServer().getOnlinePlayers().isEmpty()) {
            return;
        }
        Entry chosen = pickWeighted();
        if (chosen != null) {
            trigger(chosen.id(), null);
        }
    }

    private Entry pickWeighted() {
        List<Entry> candidates = new ArrayList<>();
        double total = 0;
        for (Entry entry : entries.values()) {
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
        for (Entry entry : candidates) {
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
     * @return false when the id is unknown, so a staff command can say so
     */
    public boolean trigger(String id, String source) {
        if (id == null) {
            return false;
        }
        String key = id.toLowerCase(Locale.ROOT);
        plugin.getLogger().info("World event: " + key
                + (source == null ? " (scheduled)" : " (triggered by " + source + ")"));
        return switch (key) {
            case "blood_moon" -> bloodMoon.start();
            case "mob_wave" -> mobWave.start();
            case "supply_drop" -> supplyDrop.dropSomewhere();
            case "meteor" -> meteor.strikeSomewhere();
            default -> {
                plugin.getLogger().warning("Unknown world event '" + key + "'.");
                yield false;
            }
        };
    }

    public List<String> eventIds() {
        return new ArrayList<>(entries.keySet());
    }

    public boolean bloodMoonActive() {
        return bloodMoon.active();
    }

    /** A supply drop at a specific place, for a shop purchase. */
    public boolean triggerSupplyDropAt(Location where, String source) {
        return supplyDrop.dropAt(where, source);
    }

    public void shutdown() {
        stop();
        bloodMoon.stop();
        mobWave.stop();
    }
}
