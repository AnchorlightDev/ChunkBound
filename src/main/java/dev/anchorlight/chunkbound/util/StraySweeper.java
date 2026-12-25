package dev.anchorlight.chunkbound.util;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.boss.BossInstance;
import dev.anchorlight.chunkbound.boss.BossManager;
import dev.anchorlight.chunkbound.worldevent.WorldEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Removes event and boss mobs that nothing is accounting for any more.
 *
 * <h2>Why this exists</h2>
 *
 * <p>Every mob the world events and the bosses spawn is marked
 * {@code setRemoveWhenFarAway(false)}, and some, such as the boss and the Nether breach mobs, are
 * {@code setPersistent(true)} on top of that. That is deliberate and correct while the thing is
 * running: an event mob that despawns because the last defender walked away turns the event into a
 * no-op, and a gate boss that vanishes on a chunk unload softlocks the tier behind it.
 *
 * <p>The cost is that none of them can ever go away by themselves. The only thing that removes
 * them is the owning {@code WorldEvent.stop()} or {@code BossInstance.cleanup()}, and both of those
 * work off a list of ids held <em>in memory</em>. A crash skips them altogether. A clean restart or a
 * {@code /reload} does run them, but can miss mobs in chunks that are not loaded. Either way the list
 * is then gone while the mobs stay in the world: never despawning, unowned, and invisible to every
 * later cleanup pass.
 *
 * <p>Inside a border a couple of hundred blocks across, over a multi-day event with restarts, that
 * accumulates. The symptom is not a crash: it is the server spending its tick budget on entity AI
 * and the client being handed thousands of entity packets a second, which reads to players as lag
 * and bad framerate rather than as leftover mobs.
 *
 * <h2>Why a tag sweep, and why it is safe</h2>
 *
 * <p>Both spawners already stamp what they create - {@code chunkbound:world_event} on event mobs,
 * {@code chunkbound:boss_id} on bosses and their guards - precisely so a stray could be identified
 * later. This class is what reads those tags.
 *
 * <p>A tagged entity is removed only when no running event and no live boss claims its id, so a
 * mob that belongs to something happening right now is never touched. On enable that check is
 * trivially true for everything, because nothing has started yet.
 *
 * <p>The entity-load hook is the half that matters in practice. An enable-time pass only sees
 * chunks that happen to be loaded at that moment, which for a leaked mob sitting in the far corner
 * of the border is usually none of them - the same "gone, or merely not loaded?" trap that the
 * boss tick has its own note about. Sweeping as chunks come in catches the rest whenever a player
 * next wanders near.
 */
public final class StraySweeper implements Listener {

    private final ChunkBoundPlugin plugin;
    private final NamespacedKey eventKey;
    private final NamespacedKey bossKey;

    public StraySweeper(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.eventKey = WorldEvent.eventKey(plugin);
        this.bossKey = BossManager.bossKey(plugin);
    }

    /**
     * Sweeps everything currently loaded. Called on enable, before any event or boss starts.
     *
     * @return how many strays were removed
     */
    public int sweepLoaded() {
        Set<UUID> live = liveIds();
        int removed = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (removeIfStray(entity, live)) {
                    removed++;
                }
            }
        }
        if (removed > 0) {
            plugin.getLogger().warning("Removed " + removed + " leftover event/boss mob(s) that no"
                    + " running event or fight owns. These survive a crash or restart because they"
                    + " are spawned non-despawning on purpose; left alone they accumulate and the"
                    + " server ticks all of them.");
        }
        return removed;
    }

    /**
     * The other half: chunks that were not loaded when the sweep above ran.
     *
     * <p>Entities load separately from their chunk and usually after it, so a chunk-load event
     * would look at a chunk whose mobs have not arrived yet.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        Chunk chunk = event.getChunk();
        Set<UUID> live = null;
        int removed = 0;
        for (Entity entity : event.getEntities()) {
            if (!tagged(entity)) {
                continue;
            }
            // Resolved lazily: the overwhelming majority of chunks hold nothing tagged at all, and
            // this runs every time a chunk's entities load.
            if (live == null) {
                live = liveIds();
            }
            if (removeIfStray(entity, live)) {
                removed++;
            }
        }
        if (removed > 0) {
            plugin.getLogger().info("Swept " + removed + " leftover event/boss mob(s) from chunk "
                    + chunk.getX() + "," + chunk.getZ() + " in " + chunk.getWorld().getName() + ".");
        }
    }

    // --------------------------------------------------------------- helpers

    private boolean tagged(Entity entity) {
        PersistentDataContainer data = entity.getPersistentDataContainer();
        return data.has(eventKey, PersistentDataType.STRING)
                || data.has(bossKey, PersistentDataType.STRING);
    }

    private boolean removeIfStray(Entity entity, Set<UUID> live) {
        if (!tagged(entity) || live.contains(entity.getUniqueId())) {
            return false;
        }
        entity.remove();
        return true;
    }

    /** Ids that something running still claims. Anything tagged and not in here is a leftover. */
    private Set<UUID> liveIds() {
        Set<UUID> live = new HashSet<>();
        if (plugin.worldEvents() != null) {
            for (WorldEvent event : plugin.worldEvents().all()) {
                if (event.running()) {
                    live.addAll(event.trackedIds());
                }
            }
        }
        if (plugin.bosses() != null) {
            for (BossInstance instance : plugin.bosses().active()) {
                live.addAll(instance.trackedIds());
            }
        }
        return live;
    }
}
