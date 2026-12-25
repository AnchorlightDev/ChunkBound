package dev.anchorlight.chunkbound.display;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.tier.GateState;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.display.Bars;
import dev.anchorlight.stonelib.message.MiniMessages;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What the event looks like from the outside: the sidebar, and the filling-tier bossbar.
 *
 * <p>The bossbar is the one that matters here. The border only moves on tier completion, so
 * without a visible bar the long middle of a tier is a grind with no feedback at all - people
 * contribute into a void and cannot tell whether they are nearly there. It is global rather than
 * radius-scoped because the tier is a server-wide effort, unlike a boss fight.
 *
 * <p>Sidebar lines are backed by teams whose prefixes are updated in place, so a refresh is a
 * handful of string writes rather than a scoreboard rebuild every time.
 */
public final class DisplayManager {

    /** Sidebar lines created up front. The longest layout in {@link #buildLines} has to fit. */
    private static final int MAX_LINES = 13;

    /** Id of the filling-tier bossbar. */
    private static final String TIER_BAR = "tier_progress";

    private final ChunkBoundPlugin plugin;
    private final Map<UUID, Scoreboard> boards = new HashMap<>();
    private final PostHologram hologram;
    private BukkitTask task;

    public DisplayManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.hologram = new PostHologram(plugin);
    }

    /** The floating sign over the contribution post. */
    public PostHologram hologram() {
        return hologram;
    }

    /** Starts the refresh timer. Safe to call again: a config reload uses it to pick up changes. */
    public void start() {
        stop();
        long period = Math.max(10L, plugin.configs().main().getLong("display.refresh_ticks", 40L));
        if (plugin.configs().main().getBoolean("display.sidebar_enabled", true)) {
            Bukkit.getOnlinePlayers().forEach(this::addPlayer);
        }
        hologram.sweepStrays();
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            refreshAll();
            refreshTierBar();
            hologram.refresh();
            plugin.bars().tick();
        }, period, period);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        // Display entities are saved with the world, so a clean shutdown has to remove them.
        hologram.clear();
        for (UUID uuid : new ArrayList<>(boards.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
        }
        boards.clear();
    }

    // ------------------------------------------------------------- tier bar

    /**
     * The filling-tier bar.
     *
     * <p>Removed rather than emptied when no tier is taking contributions - a bar stuck at zero
     * while a gate boss is out reads as broken progress, when in fact stage one is finished.
     */
    private void refreshTierBar() {
        if (!plugin.configs().main().getBoolean("display.tier_bar_enabled", true)) {
            plugin.bars().remove(TIER_BAR);
            return;
        }
        if (!plugin.schedule().live() || !plugin.contributions().active()) {
            plugin.bars().remove(TIER_BAR);
            return;
        }
        Tier tier = plugin.ladder().at(plugin.contributions().activeTierIndex());
        if (tier == null) {
            plugin.bars().remove(TIER_BAR);
            return;
        }
        int banked = plugin.contributions().banked();
        int required = plugin.contributions().required();
        float fraction = Bars.fraction(banked, required);

        Component name = MiniMessages.parse(plugin.messages().raw("display.tier_bar"),
                "tier", tier.name(),
                "progress", banked,
                "target", required,
                "percent", Bars.percent(banked, required));

        if (!plugin.bars().has(TIER_BAR)) {
            plugin.bars().global(TIER_BAR, name, fraction,
                    BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_10);
        } else {
            plugin.bars().name(TIER_BAR, name);
            plugin.bars().progress(TIER_BAR, fraction);
        }
    }

    // -------------------------------------------------------------- sidebar

    public void addPlayer(Player player) {
        if (player == null || !plugin.configs().main().getBoolean("display.sidebar_enabled", true)) {
            return;
        }
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective objective = board.registerNewObjective("chunkbound", Criteria.DUMMY,
                MiniMessages.parse(plugin.messages().raw("display.title")));
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        for (int i = 0; i < MAX_LINES; i++) {
            Team team = board.registerNewTeam("line" + i);
            String entry = lineEntry(i);
            team.addEntry(entry);
            objective.getScore(entry).setScore(MAX_LINES - i);
        }
        boards.put(player.getUniqueId(), board);
        player.setScoreboard(board);
        refresh(player);
    }

    public void removePlayer(Player player) {
        if (player != null) {
            boards.remove(player.getUniqueId());
        }
    }

    /**
     * A different invisible entry for each line, so scores never collide: a colour code followed by
     * a reset code, which draws nothing.
     */
    private static String lineEntry(int index) {
        return "§" + Integer.toHexString(index % 16) + "§r";
    }

    private void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player);
        }
    }

    private void refresh(Player player) {
        Scoreboard board = boards.get(player.getUniqueId());
        if (board == null) {
            return;
        }
        List<String> lines = buildLines(player);
        for (int i = 0; i < MAX_LINES; i++) {
            Team team = board.getTeam("line" + i);
            if (team == null) {
                continue;
            }
            Component prefix = i < lines.size() ? MiniMessages.parse(lines.get(i)) : Component.empty();
            team.prefix(prefix);
        }
    }

    private List<String> buildLines(Player player) {
        var messages = plugin.messages();
        List<String> lines = new ArrayList<>();

        if (plugin.schedule().preEvent()) {
            lines.add(MiniMessages.plain(messages.raw("display.pre_event")));
        } else {
            lines.add(MiniMessages.plain(messages.raw("display.day"),
                    "day", plugin.clock().day(), "days", plugin.clock().totalDays()));
        }
        lines.add(MiniMessages.plain(messages.raw("display.time_left"),
                "time", plugin.schedule().remainingShort()));
        lines.add("");
        lines.add(MiniMessages.plain(messages.raw("display.points"),
                "points", plugin.points().balance(player.getUniqueId())));
        lines.add(MiniMessages.plain(messages.raw("display.contributed"),
                "units", plugin.contributions().lifetimeOf(player.getUniqueId())));
        lines.add("");

        int tierIndex = plugin.gates().currentTierIndex();
        Tier tier = plugin.ladder().at(tierIndex);
        if (tier == null) {
            lines.add(MiniMessages.plain(messages.raw("display.ladder_finished")));
        } else {
            GateState state = plugin.gates().state(tierIndex);
            lines.add(MiniMessages.plain(messages.raw("display.tier_name"),
                    "tier", tier.name(),
                    "number", tierIndex + 1,
                    "total", plugin.ladder().size()));

            if (state == GateState.FILLING) {
                int banked = plugin.contributions().banked();
                int required = plugin.contributions().required();
                lines.add(Bars.progress(banked, required, 10));
                lines.add(MiniMessages.plain(messages.raw("display.tier_progress"),
                        "progress", banked, "target", required));
            } else {
                lines.add(MiniMessages.plain(messages.raw("display.stage_two"),
                        "state", state.description()));
                // The name on its own line. "challenge running" alone tells a player the state but
                // not what they are meant to do about it.
                String stageTwoName = plugin.gates().stageTwoName(tierIndex);
                if (!stageTwoName.isBlank()) {
                    lines.add(MiniMessages.plain(messages.raw("display.stage_two_named"),
                            "reference", stageTwoName));
                }
            }
        }
        lines.add("");
        lines.add(MiniMessages.plain(messages.raw(
                        plugin.border().collapsing() ? "display.border_closing" : "display.border"),
                "diameter", Math.round(plugin.border().currentDiameter())));

        var gateBoss = plugin.bosses() == null ? null : plugin.bosses().activeGateBoss();
        if (gateBoss != null) {
            lines.add(MiniMessages.plain(messages.raw("display.gate_boss"),
                    "name", gateBoss.definition().plainName()));
        }
        return lines;
    }
}
