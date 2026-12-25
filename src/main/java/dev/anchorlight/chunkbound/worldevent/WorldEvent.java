package dev.anchorlight.chunkbound.worldevent;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * Base for the world events: lifecycle, bookkeeping and cleanup, so each concrete event only has
 * to describe what it actually does.
 *
 * <h2>Why cleanup is the whole point</h2>
 *
 * <p>An event that spawns things and does not reliably remove them is a slow leak. Over a
 * multi-day run, untracked event mobs accumulate until the server is carrying hundreds of them,
 * and a crash mid-event leaves whatever it built standing with nothing that remembers it exists.
 * So three kinds of thing are tracked here and unwound on {@link #stop()}: scheduled tasks,
 * spawned entities, and <em>placed blocks</em>.
 *
 * <p><strong>Why blocks are tracked one by one.</strong> The simple way to demolish a structure is
 * to clear the box it stood in. That only works on an empty, flat map. On generated terrain it
 * also removes the hillside the structure was built into, and anything a player built nearby.
 * Recording each block that was actually changed, and restoring exactly those, is the difference
 * between a demolition and a crater.
 */
public abstract class WorldEvent {

    /**
     * One block this event changed, and what was there before.
     *
     * @param contents the full state of a chest, sign or similar, or null for an ordinary block.
     *                 Block data alone would bring a chest back empty.
     */
    private record Placed(Location at, BlockData previous, TileState contents) {

        static Placed of(Block block) {
            return new Placed(block.getLocation(), block.getBlockData().clone(),
                    block.getState() instanceof TileState tile ? tile : null);
        }
    }

    /**
     * How far inside the border placements stay, so nothing lands on the ring itself. Must match
     * the inset {@code Terrain.randomInsideBorder} applies.
     */
    private static final double BORDER_INSET = 6.0;

    protected final ChunkBoundPlugin plugin;
    protected final String id;

    private final List<BukkitTask> tasks = new ArrayList<>();
    private final List<UUID> spawned = new ArrayList<>();
    /** LIFO, so restoring unwinds in the reverse order it was built. */
    private final Deque<Placed> placed = new ArrayDeque<>();

    private boolean running;

    protected WorldEvent(ChunkBoundPlugin plugin, String id) {
        this.plugin = plugin;
        this.id = id;
    }

    public String id() {
        return id;
    }

    public boolean running() {
        return running;
    }

    public ConfigurationSection config() {
        ConfigurationSection section =
                plugin.configs().events().getConfigurationSection(id);
        return section == null ? plugin.configs().events().createSection(id) : section;
    }

    public boolean enabled() {
        ConfigurationSection entry =
                plugin.configs().events().getConfigurationSection("events." + id);
        return entry == null || entry.getBoolean("enabled", true);
    }

    public int payout() {
        return config().getInt("payout", 5);
    }

    /**
     * Starts the event.
     *
     * @param where where it should happen, or null to let the event choose
     * @return false when it was already running, is disabled, or threw while starting. An event that
     *         declines on its own (nowhere to land, say) stops itself and still returns true, so
     *         check {@link #running()} to know whether it is really under way.
     */
    public final boolean start(Location where) {
        if (running || !enabled()) {
            return false;
        }
        running = true;
        try {
            begin(where);
        } catch (RuntimeException ex) {
            plugin.getLogger().severe("World event " + id + " failed to start: " + ex);
            stop();
            return false;
        }
        return true;
    }

    /** Stops the event and unwinds everything it created. Safe to call twice. */
    public final void stop() {
        if (!running) {
            cancelTasks();
            return;
        }
        running = false;
        try {
            end();
        } catch (RuntimeException ex) {
            plugin.getLogger().severe("World event " + id + " failed to clean up: " + ex);
        } finally {
            // Ordered: stop the ticking first, then remove what it made, then put the world back.
            cancelTasks();
            removeSpawned();
            restoreBlocks();
        }
    }

    /**
     * Sets the event going. Call {@link #stop()} and return to decline.
     *
     * @param where where it should happen, or null to choose
     */
    protected abstract void begin(Location where);

    /**
     * Undoes whatever the base class does not track, such as a forced time of day. Tasks, entities
     * and tracked blocks are cleaned up straight after this returns.
     */
    protected abstract void end();

    // -------------------------------------------------------------- utilities

    protected void track(BukkitTask task) {
        if (task != null) {
            tasks.add(task);
        }
    }

    /** Marks an entity as ours, so it can be cleaned up and identified by listeners. */
    protected void track(Entity entity) {
        if (entity == null) {
            return;
        }
        spawned.add(entity.getUniqueId());
        entity.getPersistentDataContainer()
                .set(eventKey(plugin), PersistentDataType.STRING, id);
    }

    public static NamespacedKey eventKey(ChunkBoundPlugin plugin) {
        return new NamespacedKey(plugin, "world_event");
    }

    /**
     * The ids this event is still accounting for.
     *
     * <p>Read by the stray sweeper, which removes tagged entities that no running event claims.
     * Without this the sweeper could not tell a leftover from a mob the event is using right now.
     */
    public List<UUID> trackedIds() {
        return List.copyOf(spawned);
    }

    protected List<Entity> spawnedEntities() {
        List<Entity> out = new ArrayList<>();
        for (UUID uuid : spawned) {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity != null && !entity.isDead()) {
                out.add(entity);
            }
        }
        return out;
    }

    /**
     * Changes a block, remembering what was there.
     *
     * <p>Use this for every block that should be undone when the event ends. {@link #restoreBlocks()} then puts the world
     * back exactly, including the terrain the structure was built into.
     */
    protected void setTracked(Block block, Material material) {
        if (block == null || block.getType() == material) {
            return;
        }
        placed.push(Placed.of(block));
        block.setType(material, false);
    }

    /** As {@link #setTracked(Block, Material)}, for a block that needs its own data. */
    protected void setTracked(Block block, BlockData data) {
        if (block == null) {
            return;
        }
        placed.push(Placed.of(block));
        block.setBlockData(data, false);
    }

    /** How many blocks this event has changed and not yet put back. */
    protected int trackedBlockCount() {
        return placed.size();
    }

    /**
     * Puts every tracked block back as it was, newest first.
     *
     * <p>Reverse order matters: a block that was overwritten twice has two entries, and only the
     * older one holds the original. Going newest first means the original is written last.
     */
    protected void restoreBlocks() {
        int restored = 0;
        while (!placed.isEmpty()) {
            Placed entry = placed.pop();
            World world = entry.at().getWorld();
            if (world == null) {
                continue;
            }
            world.getBlockAt(entry.at()).setBlockData(entry.previous(), false);
            if (entry.contents() != null) {
                entry.contents().update(true, false);
            }
            restored++;
        }
        if (restored > 0) {
            plugin.getLogger().info("World event " + id + " restored " + restored + " block(s).");
        }
    }

    /** Forgets tracked blocks without restoring them, for a change meant to be permanent. */
    protected void keepBlocks() {
        placed.clear();
    }

    private void cancelTasks() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }

    private void removeSpawned() {
        List<Entity> live = spawnedEntities();
        live.forEach(Entity::remove);
        spawned.clear();
        if (!live.isEmpty()) {
            plugin.getLogger().info("World event " + id + " removed " + live.size() + " entity(s).");
        }
    }

    // ------------------------------------------------------------- placement

    /**
     * Whether the border is wide enough to put this event down clear of the hub.
     *
     * <p>{@code Terrain.randomInsideBorder} takes a keep-out distance around the centre and
     * <em>clamps it to the border radius</em>. That is the only sane thing it can do on its own,
     * but it means the keep-out silently stops being a keep-out once the border is small: inside
     * the one-chunk starting ring the usable radius is 2, so a {@code min_distance_from_hub} of 32
     * clamps to 2 and every placement lands two blocks from the middle of the hub.
     *
     * <p>Without this check a meteor once cratered spawn and set the platform on fire. Nothing
     * threw and nothing was logged - the event did exactly what it was told, and what it was told
     * had quietly become "land on the hub".
     *
     * <p>So an event that needs room has to ask for it rather than assume the keep-out held. The
     * honest answer early on is that there is nowhere to put it, and it should decline.
     *
     * @param minFromHub how far from the hub this event must land
     * @param footprint  how far its effects reach from that point
     */
    protected boolean borderHasRoomFor(double minFromHub, double footprint) {
        World world = plugin.overworld();
        if (world == null) {
            return false;
        }
        double usable = world.getWorldBorder().getSize() / 2.0 - BORDER_INSET;
        return usable >= minFromHub + footprint;
    }

    /** Logs the decline and stops, for an event with nowhere to go. */
    protected void declineForSpace(double minFromHub, double footprint) {
        World world = plugin.overworld();
        double size = world == null ? 0 : world.getWorldBorder().getSize();
        plugin.getLogger().info("World event " + id + " skipped - the border is "
                + Math.round(size) + " across, which cannot hold it " + Math.round(minFromHub)
                + " blocks from the hub with a reach of " + Math.round(footprint)
                + ". It would land on the hub.");
        stop();
    }

    // ------------------------------------------------------------ announcing

    protected void announce(String messagePath, Object... placeholders) {
        plugin.messages().sendNamed(Bukkit.getServer(), messagePath, placeholders);
    }

    protected void titleAll(String titlePath, String subtitlePath, Object... placeholders) {
        Title title = Title.title(
                MiniMessages.parse(plugin.messages().raw(titlePath), placeholders),
                MiniMessages.parse(plugin.messages().raw(subtitlePath), placeholders),
                Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3),
                        Duration.ofMillis(700)));
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(title);
        }
    }

    protected void sound(String configPath, String fallback) {
        Sounds.toAll(config().getString(configPath, fallback), 1.0f, 1.0f);
    }

    /** Pays every online player. */
    protected void payAllOnline(int amount, String messagePath, Object... placeholders) {
        if (amount <= 0) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            plugin.points().add(player.getUniqueId(), amount);
            plugin.messages().sendNamed(player, messagePath, merge(placeholders,
                    "points", amount, "balance", plugin.points().balance(player.getUniqueId())));
        }
    }

    protected static Object[] merge(Object[] base, Object... extra) {
        Object[] out = new Object[base.length + extra.length];
        System.arraycopy(base, 0, out, 0, base.length);
        System.arraycopy(extra, 0, out, base.length, extra.length);
        return out;
    }

    /** Tells the manager this event has finished of its own accord. */
    protected void finish() {
        plugin.worldEvents().onEventFinished(this);
    }
}
