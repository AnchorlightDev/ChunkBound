package dev.anchorlight.chunkbound.points;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.sound.Sounds;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Tracking who is playing, the join grant, and the death penalty. */
public final class PointsListener implements Listener {

    private final ChunkBoundPlugin plugin;

    /** Who has already been told that deaths are free this session. See {@link #onDeath}. */
    private final Set<UUID> toldAboutFreeDeaths = new HashSet<>();

    public PointsListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        boolean firstTime = !plugin.points().known(player.getUniqueId());
        plugin.points().track(player.getUniqueId(), player.getName());

        /*
         * The kit comes first, and is NOT gated on the event being live: a player who joins during
         * the pre-event hold is already standing in a one-chunk border, and if that chunk has no
         * trees they cannot make a pickaxe - and without one, nothing else in the event is
         * reachable. Issued once per player, ever.
         */
        if (!plugin.schedule().finished()) {
            plugin.startingKit().giveIfOwed(player);
        }

        /*
         * A late joiner starts at zero while everyone else has an event's worth of points, which
         * makes the shop unreachable for them on arrival. A small starting grant is not about
         * fairness on the leaderboard - it is so a new arrival can buy anything at all.
         */
        if (firstTime && plugin.schedule().live()) {
            int grant = plugin.configs().main().getInt("points.join_grant", 0);
            if (grant > 0) {
                plugin.points().add(player.getUniqueId(), grant);
                plugin.messages().sendNamed(player, "points.join_grant",
                        "points", grant, "balance", plugin.points().balance(player.getUniqueId()));
                Sounds.toPlayer(player, plugin.configs().main()
                        .getString("points.join_grant_sound", "entity.experience_orb.pickup"),
                        0.7f, 1.2f);
            }
        }
        plugin.display().addPlayer(player);

        if (plugin.schedule().preEvent()) {
            plugin.messages().sendNamed(player, "event.pre_event_join",
                    "start", plugin.clock().formatted(plugin.clock().start()));
        } else if (plugin.schedule().finished()) {
            plugin.messages().sendNamed(player, "event.closed_join");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.display().removePlayer(event.getPlayer());
        plugin.bars().forget(event.getPlayer().getUniqueId());
        toldAboutFreeDeaths.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        int lost = plugin.points().recordDeath(player.getUniqueId());
        if (lost > 0) {
            plugin.messages().sendNamed(player, "points.death_penalty",
                    "points", lost, "balance", plugin.points().balance(player.getUniqueId()));
            // A death that costs points should not feel like a free one. The grace period ending
            // is a rule change the player is told about once; this is what makes it audible every
            // time after that, on the death screen where the message is easy to scroll past.
            Sounds.toPlayer(player, plugin.configs().main()
                    .getString("points.death_penalty.sound", "entity.villager.no"), 0.8f, 0.7f);
        } else if (plugin.schedule().live() && toldAboutFreeDeaths.add(player.getUniqueId())) {
            // Once per session. It is reassurance about the rules, not news, and repeating it on
            // every death during the grace period turns a run of bad luck into a wall of identical
            // grey lines - exactly when the player most wants to read what actually killed them.
            plugin.messages().sendNamed(player, "points.death_free");
        }
    }
}
