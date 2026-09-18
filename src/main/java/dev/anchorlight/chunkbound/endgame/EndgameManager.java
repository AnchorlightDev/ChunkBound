package dev.anchorlight.chunkbound.endgame;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.clock.EventPhase;
import dev.anchorlight.stonelib.sound.Sounds;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;

/**
 * Watches the clock and fires the things that happen once, at a boundary.
 *
 * <p>Always runs, whatever the phase - it is the thing that notices the event opening, closing, or
 * already being under way. Everything it drives is gated on the phase it reads.
 *
 * <p>Boundaries are fired from observed <em>transitions</em> rather than from scheduled tasks, so
 * a restart mid-event does not replay an announcement and a simulated clock jump fires the right
 * boundaries in the right order.
 */
public final class EndgameManager {

    private final ChunkBoundPlugin plugin;

    private EventPhase lastPhase;
    private boolean collapseStarted;
    private long lastCountdownAnnounced = -1;
    private BukkitTask task;

    public EndgameManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        lastPhase = plugin.schedule().phase();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tick() {
        EventPhase phase = plugin.schedule().phase();
        if (phase != lastPhase) {
            onPhaseChange(lastPhase, phase);
            lastPhase = phase;
        }
        if (plugin.schedule().inCountdown()) {
            announceCountdown();
        }
        if (plugin.schedule().inCollapse() && !collapseStarted) {
            collapseStarted = true;
            plugin.border().beginCollapse(plugin.schedule().remaining().toSeconds());
            plugin.messages().sendNamed(Bukkit.getServer(), "endgame.collapse_start");
        }
        plugin.gates().checkShardValve();
    }

    private void onPhaseChange(EventPhase from, EventPhase to) {
        plugin.getLogger().info("Event phase: " + from + " -> " + to
                + " (p=" + plugin.clock().progressLabel() + ").");

        switch (to) {
            case OPENING -> {
                plugin.messages().sendNamed(Bukkit.getServer(), "event.started");
                Sounds.toAll(plugin.configs().main()
                        .getString("event.start_sound", "ui.toast.challenge_complete"), 1.0f, 1.0f);
                plugin.gates().advance(false);
            }
            case MAIN -> plugin.messages().sendNamed(Bukkit.getServer(), "event.death_penalty_armed",
                    "points", plugin.configs().main().getInt("points.death_penalty.amount", 5));
            case LATE -> {
                plugin.messages().sendNamed(Bukkit.getServer(), "event.late_shop_open");
                Sounds.toAll(plugin.configs().shop()
                        .getString("frontier.open_sound", "block.beacon.activate"), 1.0f, 1.0f);
            }
            case ENDGAME -> plugin.messages().sendNamed(Bukkit.getServer(), "endgame.begins");
            case CLOSED -> onClosed();
            default -> {
                // PRE_EVENT is the starting state and needs no announcement.
            }
        }
    }

    /**
     * The countdown.
     *
     * <p>Announced at configured marks rather than every tick, and each mark only once, so a
     * 40-tick poll does not repeat the same line three times.
     */
    private void announceCountdown() {
        long remaining = plugin.schedule().remaining().toSeconds();
        List<Integer> marks = plugin.configs().main().getIntegerList("endgame.countdown_marks");
        if (marks.isEmpty()) {
            marks = List.of(3600, 1800, 900, 600, 300, 60, 30, 10);
        }
        for (int mark : marks) {
            if (remaining <= mark && lastCountdownAnnounced != mark
                    && (lastCountdownAnnounced == -1 || mark < lastCountdownAnnounced)) {
                lastCountdownAnnounced = mark;
                plugin.messages().sendNamed(Bukkit.getServer(), "endgame.countdown",
                        "time", plugin.schedule().remainingShort());
                Sounds.toAll(plugin.configs().main()
                        .getString("endgame.countdown_sound", "block.note_block.pling"), 1.0f, 1.0f);
                return;
            }
        }
    }

    private void onClosed() {
        plugin.messages().sendNamed(Bukkit.getServer(), "event.closed");
        Sounds.toAll(plugin.configs().main()
                .getString("event.end_sound", "entity.ender_dragon.death"), 1.0f, 1.0f);
        plugin.getLogger().info("Event closed. Final standings follow.");
        int shown = 0;
        for (var entry : plugin.points().sortedBalances()) {
            if (shown++ >= 10) {
                break;
            }
            plugin.getLogger().info("  " + shown + ". " + plugin.points().name(entry.getKey())
                    + " - " + entry.getValue() + " points, "
                    + plugin.contributions().lifetimeOf(entry.getKey()) + " units contributed");
        }
    }

    /** Resets the once-only latches, for a staff reset or a schedule simulation rewind. */
    public void resetLatches() {
        collapseStarted = false;
        lastCountdownAnnounced = -1;
        lastPhase = plugin.schedule().phase();
    }
}
