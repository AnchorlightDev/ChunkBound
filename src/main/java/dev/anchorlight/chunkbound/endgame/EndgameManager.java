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
 * <p>Phase changes are fired from observed <em>transitions</em> rather than from scheduled tasks, so
 * a restart mid-event does not replay a phase announcement, and a simulated clock jump fires the
 * phase it lands in. Phases skipped over by a jump are not announced.
 */
public final class EndgameManager {

    /** How often the clock is checked. */
    private static final long POLL_TICKS = 40L;

    private final ChunkBoundPlugin plugin;

    private EventPhase lastPhase;
    private boolean collapseStarted;

    /** The last countdown mark announced, in seconds before the end, or -1 for none yet. */
    private long lastCountdownAnnounced = -1;
    private BukkitTask task;

    public EndgameManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        lastPhase = plugin.schedule().phase();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, POLL_TICKS, POLL_TICKS);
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

        if (!from.live() && to.live()) {
            onOpened();
        }
        switch (to) {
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
                // PRE_EVENT is the starting state, and OPENING is covered by onOpened.
            }
        }
    }

    /**
     * The event has gone live while the server was running.
     *
     * <p>Keyed on going live rather than on reaching OPENING, because a server that was hung over
     * the start, or a clock jump, can land in a later phase and still has to start the ladder. The
     * End route is decided here too: startup only does it when the event is already under way.
     */
    private void onOpened() {
        plugin.messages().sendNamed(Bukkit.getServer(), "event.started");
        Sounds.toAll(plugin.configs().main()
                .getString("event.start_sound", "ui.toast.challenge_complete"), 1.0f, 1.0f);
        plugin.gates().advance(false);
        plugin.portal().decideIfNeeded();
    }

    /**
     * The countdown.
     *
     * <p>Announced at configured marks rather than on every poll, and each mark only once. Only the
     * latest mark passed is ever announced, so a restart in the last hour does not read out all the
     * earlier ones in a row.
     */
    private void announceCountdown() {
        long remaining = plugin.schedule().remaining().toSeconds();
        List<Integer> marks = plugin.configs().main().getIntegerList("endgame.countdown_marks");
        if (marks.isEmpty()) {
            marks = List.of(3600, 1800, 900, 600, 300, 60, 30, 10);
        }
        int latest = -1;
        for (int mark : marks) {
            if (remaining <= mark && (latest == -1 || mark < latest)) {
                latest = mark;
            }
        }
        if (latest == -1 || (lastCountdownAnnounced != -1 && latest >= lastCountdownAnnounced)) {
            return;
        }
        lastCountdownAnnounced = latest;
        plugin.messages().sendNamed(Bukkit.getServer(), "endgame.countdown",
                "time", plugin.schedule().remainingShort());
        Sounds.toAll(plugin.configs().main()
                .getString("endgame.countdown_sound", "block.note_block.pling"), 1.0f, 1.0f);
    }

    private void onClosed() {
        plugin.worldEvents().stopActive();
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

    /**
     * Resets the once-only latches, for a staff reset, a config reload or a schedule simulation.
     *
     * <p>Leaves the last observed phase alone. Overwriting it would hide the change from the next
     * tick, so an event opened by moving its start time and reloading would never start its
     * ladder.
     */
    public void resetLatches() {
        collapseStarted = false;
        lastCountdownAnnounced = -1;
    }
}
