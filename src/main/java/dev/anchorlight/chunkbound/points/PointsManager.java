package dev.anchorlight.chunkbound.points;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Individual points: the personal progression running alongside the shared bar.
 *
 * <p>Flat file only. Nothing here outlives the event, and there is deliberately no database and no
 * path back to the main survival server.
 *
 * <p>Points matter more in ChunkBound than they do in RuinRun, because the community bar is the
 * headline and a grind tier could otherwise leave individual progression dead for an hour at a
 * time. Contributing pays a small amount per unit for exactly that reason - see
 * {@code contribute.points_per_unit}.
 */
public final class PointsManager {

    private static final String KEY_BALANCE = "balances";
    private static final String KEY_DEATHS = "deaths";
    private static final String KEY_NAMES = "names";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;

    private final Map<UUID, Integer> balances = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> deaths = new ConcurrentHashMap<>();
    private final Map<UUID, String> names = new ConcurrentHashMap<>();

    private BukkitTask autosaveTask;

    public PointsManager(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    public void load() {
        balances.clear();
        deaths.clear();
        names.clear();
        balances.putAll(store.getUuidInts(KEY_BALANCE));
        deaths.putAll(store.getUuidInts(KEY_DEATHS));
        for (String key : store.keys(KEY_NAMES)) {
            try {
                names.put(UUID.fromString(key), store.getString(KEY_NAMES + "." + key, key));
            } catch (IllegalArgumentException ignored) {
                // A malformed key costs one display name, not the whole file.
            }
        }
        plugin.getLogger().info("Points loaded for " + balances.size() + " player(s).");
    }

    public void save() {
        store.setUuidInts(KEY_BALANCE, balances);
        store.setUuidInts(KEY_DEATHS, deaths);
        store.set(KEY_NAMES, null);
        names.forEach((uuid, name) -> store.set(KEY_NAMES + "." + uuid, name));
        store.save();
    }

    public void startAutosave(long intervalSeconds) {
        stopAutosave();
        long ticks = Math.max(20L, intervalSeconds * 20L);
        autosaveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::flushIfDirty, ticks, ticks);
    }

    public void stopAutosave() {
        if (autosaveTask != null) {
            autosaveTask.cancel();
            autosaveTask = null;
        }
    }

    public void flushIfDirty() {
        if (store.dirty()) {
            save();
        }
    }

    /** A blocking save for shutdown, where an autosave tick will never come. */
    public void saveNowBlocking() {
        save();
    }

    // ------------------------------------------------------------------ reads

    public boolean known(UUID uuid) {
        return balances.containsKey(uuid);
    }

    public int balance(UUID uuid) {
        return balances.getOrDefault(uuid, 0);
    }

    public int deaths(UUID uuid) {
        return deaths.getOrDefault(uuid, 0);
    }

    public String name(UUID uuid) {
        String tracked = names.get(uuid);
        if (tracked != null) {
            return tracked;
        }
        var player = Bukkit.getOfflinePlayer(uuid);
        return player.getName() == null ? uuid.toString().substring(0, 8) : player.getName();
    }

    /** Balances highest first, for the leaderboard. */
    public List<Map.Entry<UUID, Integer>> sortedBalances() {
        List<Map.Entry<UUID, Integer>> rows = new ArrayList<>(balances.entrySet());
        rows.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return rows;
    }

    /** Everything, for a state dump. */
    public Map<UUID, Integer> all() {
        return new LinkedHashMap<>(balances);
    }

    // ----------------------------------------------------------------- writes

    /** Remembers a player's name so the leaderboard reads properly when they are offline. */
    public void track(UUID uuid, String name) {
        if (name != null && !name.equals(names.put(uuid, name))) {
            store.markDirty();
        }
        balances.putIfAbsent(uuid, 0);
    }

    public int add(UUID uuid, int amount) {
        if (amount == 0) {
            return balance(uuid);
        }
        int updated = balances.merge(uuid, amount, Integer::sum);
        // A balance must never go negative: a death penalty that put someone in debt would make
        // the shop permanently unusable for them, which is a punishment nobody designed.
        if (updated < 0) {
            balances.put(uuid, 0);
            updated = 0;
        }
        store.markDirty();
        return updated;
    }

    public void set(UUID uuid, int amount) {
        balances.put(uuid, Math.max(0, amount));
        store.markDirty();
    }

    /** Takes {@code cost} if the player can afford it. */
    public boolean trySpend(UUID uuid, int cost) {
        if (cost <= 0) {
            return true;
        }
        int current = balance(uuid);
        if (current < cost) {
            return false;
        }
        balances.put(uuid, current - cost);
        store.markDirty();
        return true;
    }

    /**
     * Records a death and applies the penalty if the grace period is over.
     *
     * @return the points actually lost
     */
    public int recordDeath(UUID uuid) {
        deaths.merge(uuid, 1, Integer::sum);
        store.markDirty();
        if (!plugin.schedule().deathPenaltyActive()) {
            return 0;
        }
        int penalty = plugin.configs().main().getInt("points.death_penalty.amount", 5);
        if (penalty <= 0) {
            return 0;
        }
        int before = balance(uuid);
        add(uuid, -penalty);
        return before - balance(uuid);
    }

    /** Staff reset. */
    public void reset() {
        balances.clear();
        deaths.clear();
        save();
    }
}
