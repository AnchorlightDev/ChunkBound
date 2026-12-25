package dev.anchorlight.chunkbound.border;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.chunkbound.tier.TierLadder;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Owns the vanilla world border.
 *
 * <p>Expansions are <strong>queued</strong>. A second {@code setSize} landing mid-animation
 * overrides the first and the ring visibly snaps instead of gliding, so the next one is held until
 * the current animation finishes. Two tiers completing close together is rare, but it is exactly the
 * moment the event is at its most dramatic, so it is the worst place to see the ring snap.
 *
 * <h2>Two deliberate choices</h2>
 *
 * <p><strong>The minimum diameter is configurable and defaults low.</strong> The vanilla border
 * renders poorly below about 48 blocks, so clamping to 48 would be the easy fix. But ChunkBound
 * starts at a single chunk, and a silent clamp would quietly break the premise of the event. So the
 * floor comes from config, defaults to 16, and a diameter below the rendering threshold is warned
 * about once rather than corrected behind your back. <em>This needs to be looked at in game before
 * the event</em> - the warning tells you it may look wrong, not that it does.
 *
 * <p><strong>The shop does not sell border expansions.</strong> The tier pipeline is the entire
 * game, so an entry that buys past it is not a shortcut but a bypass: if one large balance can skip
 * a tier, nobody else has a reason to push the shared bar.
 */
public final class BorderManager {

    /**
     * Below this the vanilla border overlay renders poorly - the warning shader and the ring
     * itself misbehave at very small sizes. Not a clamp, just the threshold for warning.
     */
    private static final double RENDERING_THRESHOLD = 48.0;

    /** A hard floor, only to stop a zero or negative diameter reaching the server. */
    private static final double ABSOLUTE_MIN = 1.0;

    /** Two diameters closer than this, in blocks, count as the same size. */
    private static final double SIZE_TOLERANCE = 0.5;

    private static final long TICKS_PER_SECOND = 20L;

    private final ChunkBoundPlugin plugin;
    private final Deque<Double> queue = new ArrayDeque<>();
    private final Deque<String> pendingReasons = new ArrayDeque<>();

    private BukkitTask animationTask;
    private double animatingTo = -1;
    private boolean collapsing;
    private boolean warnedAboutRendering;

    public BorderManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private World world() {
        String name = plugin.configs().main().getString("worlds.overworld", "world");
        World world = Bukkit.getWorld(name);
        if (world == null) {
            plugin.getLogger().severe("Overworld '" + name + "' not found - border operations skipped.");
        }
        return world;
    }

    /** The configured floor. Defaults to one chunk, because that is the premise of the event. */
    private double minimumDiameter() {
        return Math.max(ABSOLUTE_MIN,
                plugin.configs().border().getDouble("minimum_diameter", 16.0));
    }

    /**
     * Applies the floor, and warns once if the result is small enough to render poorly.
     *
     * <p>It does not quietly raise a small border to the rendering threshold. A start advertised as
     * one chunk that silently became 3x3 chunks would undercut the event's headline mechanic.
     */
    private double clamp(double diameter) {
        double floor = minimumDiameter();
        double result = Math.max(floor, diameter);
        if (result < RENDERING_THRESHOLD && !warnedAboutRendering) {
            warnedAboutRendering = true;
            plugin.getLogger().warning("Border diameter " + result + " is below " + RENDERING_THRESHOLD
                    + ", where the vanilla border overlay renders poorly. This is ALLOWED on"
                    + " purpose - ChunkBound starts at one chunk. Check how it actually looks in"
                    + " game before the event, and raise border.minimum_diameter if it is bad.");
        }
        if (diameter < floor) {
            plugin.getLogger().warning("Border diameter " + diameter + " is below the configured"
                    + " minimum " + floor + " - raised. Lower border.minimum_diameter if this"
                    + " was intended.");
        }
        return result;
    }

    // ------------------------------------------------------------- lifecycle

    /**
     * Applies the starting border. The border lives in {@code level.dat} and survives restarts, so
     * this runs only on a fresh event start or an explicit staff reset - never on every boot.
     *
     * @return {@code false} when the overworld was missing and nothing was applied. The caller must
     *     not record the event as started on a {@code false}, or the one boot where the world was
     *     not loaded yet would permanently consume the only chance to set the border.
     */
    public boolean applyStartingBorder() {
        World world = world();
        if (world == null) {
            return false;
        }
        WorldBorder border = world.getWorldBorder();
        Location hub = plugin.hubLocation();
        border.setCenter(hub == null ? world.getSpawnLocation() : hub);
        border.setSize(clamp(plugin.configs().border().getDouble("starting_diameter", 16.0)));
        border.setWarningDistance(plugin.configs().border().getInt("warning_distance", 4));
        border.setDamageAmount(plugin.configs().border().getDouble("damage_amount", 0.5));
        border.setDamageBuffer(plugin.configs().border().getDouble("damage_buffer", 2.0));
        queue.clear();
        pendingReasons.clear();
        collapsing = false;
        plugin.getLogger().info("Border reset to diameter " + border.getSize()
                + " centred on " + describe(border.getCenter()) + ".");
        return true;
    }

    /** The held pre-event state: tier 0, so the world is not sitting at a late diameter. */
    public void applyPreEventBorder() {
        World world = world();
        if (world == null) {
            return;
        }
        double starting = clamp(plugin.configs().border().getDouble("starting_diameter", 16.0));
        WorldBorder border = world.getWorldBorder();
        Location hub = plugin.hubLocation();
        border.setCenter(hub == null ? world.getSpawnLocation() : hub);
        if (Math.abs(border.getSize() - starting) > SIZE_TOLERANCE) {
            border.setSize(starting);
            plugin.getLogger().info("Pre-event hold: border pinned to tier 0 (" + starting + ").");
        }
    }

    /**
     * Startup fast-forward.
     *
     * <p>The border normally survives a restart intact in {@code level.dat}, so this is a
     * correction rather than an expansion: no animation, no announcement.
     *
     * <p>It corrects in <strong>both</strong> directions, and the downward case is the one that
     * matters. Nothing but a staff override ({@link #manualSet}) makes the border wider than the
     * ladder entitles, so a border that is too wide usually means the plugin never got to set it: a
     * world swapped underneath a surviving {@code state.yml}, a {@code level.dat} reset, or an
     * earlier boot where the overworld was not loaded when {@link #applyStartingBorder()} ran. Left
     * alone, the whole event would run at the vanilla default of 59,999,968 blocks, which is no
     * border at all.
     *
     * <p>An empty set of opened tiers is not a reason to skip the check: the starting diameter is
     * still an entitlement.
     */
    public void restoreForOpenedTiers(Set<Integer> openedTiers, TierLadder ladder) {
        restoreForOpenedTiers(openedTiers, ladder, true);
    }

    /**
     * As {@link #restoreForOpenedTiers(Set, TierLadder)}, for a caller that knows the border may be
     * narrow on purpose.
     *
     * @param mayWiden false during the endgame collapse
     */
    public void restoreForOpenedTiers(Set<Integer> openedTiers, TierLadder ladder,
                                      boolean mayWiden) {
        World world = world();
        if (world == null) {
            return;
        }
        // Before any tier opens, players are still entitled to the starting diameter.
        double entitled = plugin.configs().border().getDouble("starting_diameter", 16.0);
        for (int index : openedTiers) {
            Tier tier = ladder.at(index);
            if (tier != null) {
                entitled = Math.max(entitled, tier.diameter());
            }
        }
        double target = clamp(entitled);
        double current = world.getWorldBorder().getSize();
        if (Math.abs(current - target) <= SIZE_TOLERANCE) {
            return;
        }
        if (current < target) {
            if (!mayWiden) {
                return;
            }
            world.getWorldBorder().setSize(target);
            plugin.getLogger().info("Fast-forward: border restored to " + Math.round(target)
                    + " for " + openedTiers.size() + " opened tier(s), silently.");
            return;
        }
        plugin.getLogger().warning("Border was " + Math.round(current) + " but the ladder only"
                + " entitles " + Math.round(target) + " (" + openedTiers.size() + " tier(s) opened)."
                + " Nothing in the plugin widens the border on its own, so it was never applied to"
                + " this world - correcting it now. If this world was replaced, run"
                + " /chunkbound reset confirm so the rest of the event state matches it.");
        Location hub = plugin.hubLocation();
        world.getWorldBorder().setCenter(hub == null ? world.getSpawnLocation() : hub);
        world.getWorldBorder().setSize(target);
        world.getWorldBorder().setWarningDistance(
                plugin.configs().border().getInt("warning_distance", 4));
        world.getWorldBorder().setDamageAmount(
                plugin.configs().border().getDouble("damage_amount", 0.5));
        world.getWorldBorder().setDamageBuffer(
                plugin.configs().border().getDouble("damage_buffer", 2.0));
        rescueStranded(world);
    }

    /**
     * Pulls anyone the correction just left outside back to the hub.
     *
     * <p>Narrowing from the vanilla maximum to one chunk can strand a player thirty thousand blocks
     * out, where the border deals damage they cannot walk away from. Whoever was exploring an
     * unbordered world did nothing wrong, so they get moved rather than killed.
     */
    private void rescueStranded(World world) {
        WorldBorder border = world.getWorldBorder();
        Location centre = border.getCenter();
        double half = border.getSize() / 2.0;
        Location hub = plugin.hubLocation();
        Location destination = hub == null ? world.getSpawnLocation() : hub;
        for (var player : Bukkit.getOnlinePlayers()) {
            Location at = player.getLocation();
            if (!world.equals(at.getWorld())) {
                continue;
            }
            if (Math.abs(at.getX() - centre.getX()) <= half
                    && Math.abs(at.getZ() - centre.getZ()) <= half) {
                continue;
            }
            player.teleport(destination);
            plugin.getLogger().info("Border correction left " + player.getName()
                    + " outside - moved to the hub.");
        }
    }

    /**
     * Staff re-apply: put the border back to what the opened tiers entitle, right now.
     *
     * <p>Exists because the alternative, {@code /chunkbound reset confirm}, also wipes points,
     * contributions and the ladder - far too much to pay for a border that is merely the wrong
     * size.
     */
    public void reapply(Set<Integer> openedTiers, TierLadder ladder) {
        cancelAnimation();
        queue.clear();
        pendingReasons.clear();
        collapsing = false;
        restoreForOpenedTiers(openedTiers, ladder);
    }

    // ------------------------------------------------------------------ reads

    public double currentDiameter() {
        World world = world();
        return world == null ? 0 : world.getWorldBorder().getSize();
    }

    public boolean expanding() {
        return animationTask != null;
    }

    /** The diameter the current expansion is heading for, or -1 when none is running. */
    public double animatingTo() {
        return animatingTo;
    }

    public boolean collapsing() {
        return collapsing;
    }

    // -------------------------------------------------------------- expansion

    /**
     * Queues an expansion, starting it now if nothing else is animating.
     *
     * @param reason the tier name shown to players in the expansion announcement
     */
    public void enqueue(double diameter, String reason) {
        if (collapsing) {
            plugin.getLogger().info("Ignoring border expansion to " + diameter
                    + " - the endgame collapse has started and the ring only closes from here.");
            return;
        }
        double target = clamp(diameter);
        if (!expanding() && target <= currentDiameter()) {
            plugin.getLogger().info("Ignoring border expansion to " + target
                    + " - the border is already at least that wide.");
            return;
        }
        queue.addLast(target);
        pendingReasons.addLast(reason == null ? "" : reason);
        drain();
    }

    /** Starts the next queued expansion, if the ring is not already moving. */
    private void drain() {
        if (expanding() || queue.isEmpty()) {
            return;
        }
        World world = world();
        if (world == null) {
            queue.clear();
            pendingReasons.clear();
            return;
        }
        // Checked again here because a tier queued behind a wider one is out of date by its turn,
        // and applying it would pull the ring back in.
        while (!queue.isEmpty() && queue.peekFirst() <= currentDiameter()) {
            queue.pollFirst();
            pendingReasons.pollFirst();
        }
        if (queue.isEmpty()) {
            return;
        }
        double target = queue.pollFirst();
        String reason = pendingReasons.isEmpty() ? "" : pendingReasons.pollFirst();
        int seconds = Math.max(1, plugin.configs().border().getInt("expansion_seconds", 45));
        animatingTo = target;

        announce(target, reason);
        world.getWorldBorder().setSize(target, TimeUnit.SECONDS, seconds);

        // One second longer than the animation, so the next one cannot cut off its end.
        animationTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            animationTask = null;
            animatingTo = -1;
            drain();
        }, seconds * TICKS_PER_SECOND + TICKS_PER_SECOND);
    }

    private void announce(double target, String reason) {
        var messages = plugin.messages();
        Title title = Title.title(
                MiniMessages.parse(messages.raw("border.expansion_title")),
                MiniMessages.parse(messages.raw("border.expansion_subtitle"),
                        "diameter", (long) target, "tier", reason),
                Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofMillis(750)));

        for (var player : Bukkit.getOnlinePlayers()) {
            player.showTitle(title);
        }
        Sounds.toAll(plugin.configs().border().getString("expansion_sound",
                "entity.ender_dragon.growl"), 1.0f, 1.0f);
        messages.sendNamed(Bukkit.getServer(), "border.expansion_broadcast",
                "diameter", (long) target, "tier", reason);
    }

    /** Staff override. Animated over {@code seconds}, or applied at once when that is 0 or less. */
    public void manualSet(double diameter, int seconds) {
        World world = world();
        if (world == null) {
            return;
        }
        double target = clamp(diameter);
        if (seconds <= 0) {
            world.getWorldBorder().setSize(target);
            return;
        }
        world.getWorldBorder().setSize(target, TimeUnit.SECONDS, seconds);
    }

    // ---------------------------------------------------------------- endgame

    /**
     * The border contracts over the final stretch instead of expanding, pushing everyone toward the
     * hub for a closing moment.
     *
     * <p>One smooth vanilla interpolation over the whole remaining window rather than a series of
     * jumps, so being caught outside is a warning rather than a death sentence.
     */
    public void beginCollapse(long seconds) {
        World world = world();
        if (world == null) {
            return;
        }
        cancelAnimation();
        queue.clear();
        pendingReasons.clear();

        double current = currentDiameter();
        double target = clamp(plugin.configs().border().getDouble("endgame.closing_diameter", 96.0));

        /*
         * The configured ring assumes the ladder got somewhere. If it did not - a short event, a
         * quiet server, a community that stalled on tier two - then a fixed 96 is WIDER than the
         * border and the collapse would quietly do nothing at all, skipping the whole ending.
         *
         * So fall back to a fraction of wherever the border actually is. The endgame is a set
         * piece; it should happen whether or not the community got far.
         *
         * Measured against what the ladder opened rather than the live size, so a restart partway
         * through aims for the same ring instead of a fraction of a fraction.
         */
        double reference = Math.max(current, entitledDiameter());
        if (target >= reference) {
            double fraction = Math.clamp(
                    plugin.configs().border().getDouble("endgame.closing_fraction", 0.5), 0.1, 0.9);
            double fallback = clamp(Math.max(minimumDiameter(), reference * fraction));
            plugin.getLogger().info("endgame.closing_diameter (" + Math.round(target)
                    + ") is not smaller than the current border (" + Math.round(reference)
                    + ") - the ladder did not get that far. Closing to "
                    + Math.round(fallback) + " instead (" + Math.round(fraction * 100) + "% of it).");
            target = fallback;
        }
        if (target >= current) {
            // At the configured floor, or a restart after the ring had finished closing. Still
            // marked as collapsing, so nothing widens it again.
            collapsing = true;
            plugin.getLogger().warning("Border is already at " + Math.round(current)
                    + ", at or inside the closing ring of " + Math.round(target)
                    + " - nothing left to collapse.");
            return;
        }
        collapsing = true;
        long span = Math.max(1, seconds);
        world.getWorldBorder().setSize(target, TimeUnit.SECONDS, span);
        // Expansions have a sound, so the one contraction needs its own: it means the ending has
        // started.
        Sounds.toAll(plugin.configs().border().getString("collapse_sound",
                "block.end_portal.spawn"), 1.0f, 0.6f);
        plugin.getLogger().info("Border collapse started: " + Math.round(current) + " -> "
                + Math.round(target) + " over " + span + "s.");
    }

    /** The widest ring the opened tiers have earned, or the starting one before any have. */
    private double entitledDiameter() {
        double entitled = plugin.configs().border().getDouble("starting_diameter", 16.0);
        for (Tier tier : plugin.ladder().tiers()) {
            if (plugin.gates().isOpen(tier.index())) {
                entitled = Math.max(entitled, tier.diameter());
            }
        }
        return entitled;
    }

    private void cancelAnimation() {
        if (animationTask != null) {
            animationTask.cancel();
            animationTask = null;
        }
        animatingTo = -1;
    }

    public void shutdown() {
        cancelAnimation();
        queue.clear();
        pendingReasons.clear();
    }

    private static String describe(Location location) {
        if (location == null) {
            return "unknown";
        }
        return location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ();
    }
}
