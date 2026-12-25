package dev.anchorlight.chunkbound.tier;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.boss.BossInstance;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.time.Durations;
import dev.anchorlight.stonelib.world.Terrain;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Border progression: the two-stage pipeline that is the whole event.
 *
 * <ol>
 *   <li><strong>Stage one</strong>, always the same: the community contributes resources until the
 *       tier's requirement is full.</li>
 *   <li><strong>Stage two</strong>, authored per tier: a gate boss, a challenge, or a Border
 *       Shard.</li>
 *   <li>Stage two completes, and only then does the border open.</li>
 * </ol>
 *
 * <p>The ordering is the design. Stage two never begins until stage one fills, so the border always
 * opens immediately after something dramatic rather than after a bar quietly filling, and a gate
 * boss always appears at a moment the server is paying attention to rather than while half of it
 * is underground.
 *
 * <p>State is persisted because the gate is a hard dependency: if a restart forgot that a tier was
 * awaiting a shard, the event would stop with no way forward but a staff override. On enable the
 * gate fast-forwards silently - it re-establishes whatever stage two was owed, and corrects the
 * border if it does not match the opened tiers, without replaying announcements.
 */
public final class GateManager {

    private static final String KEY_OPENED = "opened_tiers";
    private static final String KEY_STAGE = "stage_two.state";
    private static final String KEY_STAGE_TIER = "stage_two.tier_index";
    private static final String KEY_SHARD_SINCE = "stage_two.shard_awaited_since";
    private static final String KEY_SHARDS_IN = "stage_two.shards_handed_in";
    private static final String KEY_VALVE = "stage_two.valve_tripped";

    private static final long TICKS_PER_SECOND = 20L;

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;

    private final Set<Integer> openedTiers = new LinkedHashSet<>();

    /** The tier whose stage two is running, or -1. */
    private int stageTwoTier = -1;
    private GateState stageTwoState = GateState.LOCKED;

    /** BOSS: the live gate boss. */
    private BossInstance liveBoss;

    /** SHARD: when the wait began, for the anti-deadlock valve, and how many are in. */
    private long shardAwaitedSince;
    private int shardsHandedIn;
    private boolean valveTripped;

    public GateManager(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    // ------------------------------------------------------------ persistence

    public void load() {
        openedTiers.clear();
        store.raw().getIntegerList(KEY_OPENED).forEach(openedTiers::add);
        stageTwoTier = store.getInt(KEY_STAGE_TIER, -1);
        stageTwoState = parseState(store.getString(KEY_STAGE, GateState.LOCKED.name()));
        shardAwaitedSince = store.getLong(KEY_SHARD_SINCE, 0L);
        shardsHandedIn = store.getInt(KEY_SHARDS_IN, 0);
        valveTripped = store.getBoolean(KEY_VALVE, false);

        plugin.getLogger().info("Gate state: " + openedTiers.size() + " tier(s) opened"
                + (stageTwoTier >= 0 ? ", tier " + stageTwoTier + " in stage two ("
                + stageTwoState + ")" : "") + ".");
    }

    private static GateState parseState(String raw) {
        try {
            return GateState.valueOf(raw);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return GateState.LOCKED;
        }
    }

    private void save() {
        store.set(KEY_OPENED, new ArrayList<>(openedTiers));
        store.set(KEY_STAGE_TIER, stageTwoTier);
        store.set(KEY_STAGE, stageTwoState.name());
        store.set(KEY_SHARD_SINCE, shardAwaitedSince);
        store.set(KEY_SHARDS_IN, shardsHandedIn);
        store.set(KEY_VALVE, valveTripped);
        store.save();
    }

    // ------------------------------------------------------------------ state

    public GateState state(int tierIndex) {
        if (openedTiers.contains(tierIndex)) {
            return GateState.OPEN;
        }
        if (stageTwoTier == tierIndex) {
            return stageTwoState;
        }
        if (plugin.contributions().activeTierIndex() == tierIndex) {
            return GateState.FILLING;
        }
        return GateState.LOCKED;
    }

    /** The lowest tier not yet opened, or -1 when the ladder is finished. */
    public int currentTierIndex() {
        for (int i = 0; i < plugin.ladder().size(); i++) {
            if (!openedTiers.contains(i)) {
                return i;
            }
        }
        return -1;
    }

    public Tier currentTier() {
        return plugin.ladder().at(currentTierIndex());
    }

    public int openedTierCount() {
        return openedTiers.size();
    }

    public boolean isOpen(int tierIndex) {
        return openedTiers.contains(tierIndex);
    }

    public int stageTwoTierIndex() {
        return stageTwoTier;
    }

    public GateState stageTwoState() {
        return stageTwoState;
    }

    /** True while any stage two is running. World events that should not clash hang off this. */
    public boolean stageTwoLive() {
        return stageTwoTier >= 0 && stageTwoState.stageTwoLive();
    }

    public BossInstance liveBoss() {
        return liveBoss == null || liveBoss.dead() ? null : liveBoss;
    }

    public boolean gateFightActive() {
        return liveBoss() != null;
    }

    public int shardsHandedIn() {
        return shardsHandedIn;
    }

    // -------------------------------------------------------------- the chain

    /**
     * Walks the ladder and makes sure the right thing is running.
     *
     * <p>Called on enable, after a tier opens, and whenever the gate might have become unstuck.
     * Safe to call repeatedly: activating a tier that is already filling and re-entering a stage
     * two that is already live are both no-ops.
     *
     * @param silent true during the startup fast-forward - re-establish state without replaying
     *               the "something is coming" theatre for an event already under way
     */
    public void advance(boolean silent) {
        if (!plugin.schedule().live()) {
            return;
        }
        if (stageTwoLive()) {
            // Stage two is already running for some tier. Nothing to do until it finishes - except
            // put back whatever a restart dropped.
            if (stageTwoState == GateState.BOSS_LIVE && liveBoss() == null) {
                respawnGateBoss();
            }
            if (stageTwoState == GateState.CHALLENGE_LIVE) {
                // The challenge's own progress is persisted, but the binding from that challenge
                // back to THIS tier lives in memory. Without re-adopting it, completing the
                // challenge after a restart would pay out and then tell nobody, and the tier would
                // sit in CHALLENGE_LIVE forever with no way forward but a staff override.
                Tier tier = plugin.ladder().at(stageTwoTier);
                if (tier != null) {
                    plugin.challenges().adoptGateChallenge(tier.challenge(), stageTwoTier);
                }
            }
            return;
        }
        int index = currentTierIndex();
        Tier tier = plugin.ladder().at(index);
        if (tier == null) {
            plugin.getLogger().info("Every border tier is open - the ladder is finished.");
            return;
        }
        if (plugin.contributions().full() && plugin.contributions().activeTierIndex() == index) {
            // Stage one filled while nothing was watching (a restart mid-fill, most likely).
            onStageOneComplete();
            return;
        }
        plugin.contributions().activate(tier);
        if (plugin.contributions().activeTierIndex() == index
                && plugin.contributions().lockedRequirement().isEmpty()) {
            // Nothing reachable to ask for, so there is no contribution that could ever fill it.
            // Waiting for one would stop the ladder here for good.
            onStageOneComplete();
        }
    }

    /**
     * Stage one has filled. Pay out, then hand over to stage two.
     *
     * <p>Deliberately does not touch the border: the broadcast here has to read as "something is
     * coming", not as "the ring is about to move".
     */
    public void onStageOneComplete() {
        int index = plugin.contributions().activeTierIndex();
        Tier tier = plugin.ladder().at(index);
        if (tier == null || openedTiers.contains(index) || stageTwoLive()) {
            return;
        }
        plugin.contributions().payout(tier);
        plugin.contributions().deactivate();

        plugin.messages().sendNamed(Bukkit.getServer(), "gate.stage_one_complete",
                "tier", tier.name());
        beginStageTwo(tier, false);
    }

    /** Starts the tier's authored stage two. */
    private void beginStageTwo(Tier tier, boolean silent) {
        stageTwoTier = tier.index();
        shardsHandedIn = 0;
        valveTripped = false;
        shardAwaitedSince = 0;

        if (!tier.stageTwoValid()) {
            plugin.getLogger().severe("Tier " + tier.id() + " has stage_two " + tier.stageTwo()
                    + " with no valid reference - opening it on stage one alone so the event is "
                    + "not stuck. Fix tiers.yml.");
            openTier(tier.index(), silent);
            return;
        }
        switch (tier.stageTwo()) {
            case BOSS -> startBossStage(tier, silent);
            case CHALLENGE -> startChallengeStage(tier, silent);
            case SHARD -> startShardStage(tier, silent);
        }
        save();
    }

    // ------------------------------------------------------- stage two: start

    /** Announces the gate boss, then spawns it after a short delay so the warning lands first. */
    private void startBossStage(Tier tier, boolean silent) {
        stageTwoState = GateState.BOSS_LIVE;
        if (!silent) {
            plugin.messages().sendNamed(Bukkit.getServer(), "gate.boss_incoming",
                    "tier", tier.name(), "boss", tier.boss());
            Sounds.toAll(plugin.configs().border().getString("gate.warning_sound",
                    "entity.ender_dragon.growl"), 1.0f, 0.6f);
        }
        long delay = silent ? TICKS_PER_SECOND : Math.max(TICKS_PER_SECOND,
                plugin.configs().border().getLong("gate.boss_delay_seconds", 20) * TICKS_PER_SECOND);

        final int tierIndex = tier.index();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            // Looked up again because a config reload during the delay can replace the ladder.
            Tier current = plugin.ladder().at(tierIndex);
            if (current == null || openedTiers.contains(tierIndex) || gateFightActive()) {
                return;
            }
            if (stageTwoTier != tierIndex || stageTwoState != GateState.BOSS_LIVE) {
                // Reset or overridden during the delay. This boss would gate nothing.
                return;
            }
            Location where = gateBossSpawn();
            if (where == null) {
                plugin.getLogger().severe("Gate boss " + current.boss() + " for tier " + tierIndex
                        + " has nowhere to spawn - the border cannot open. "
                        + "Use /chunkbound tier force " + tierIndex + " to open it.");
                return;
            }
            BossInstance instance = plugin.bosses().spawnGate(current.boss(), where, tierIndex);
            if (instance == null) {
                plugin.getLogger().severe("Could not spawn gate boss " + current.boss()
                        + " for tier " + tierIndex + " - use /chunkbound tier force " + tierIndex
                        + " to force the tier open.");
                return;
            }
            liveBoss = instance;
            plugin.getLogger().info("Gate boss " + current.boss() + " is out for tier " + tierIndex
                    + " at " + Terrain.describe(instance.currentLocation()) + ".");
        }, delay);
    }

    /** A restart lost the boss entity. Put it back without announcing anything. */
    private void respawnGateBoss() {
        Tier tier = plugin.ladder().at(stageTwoTier);
        if (tier == null || tier.stageTwo() != StageTwo.BOSS) {
            return;
        }
        plugin.getLogger().info("Tier " + stageTwoTier + " was owed a gate boss ("
                + tier.boss() + ") - respawning it silently.");
        startBossStage(tier, true);
    }

    private void startChallengeStage(Tier tier, boolean silent) {
        stageTwoState = GateState.CHALLENGE_LIVE;
        boolean started = plugin.challenges().startGateChallenge(tier.challenge(), tier.index());
        if (!started) {
            plugin.getLogger().severe("Tier " + tier.id() + " names challenge '" + tier.challenge()
                    + "' which is not defined in challenges.yml - opening the tier so the event is "
                    + "not stuck.");
            openTier(tier.index(), silent);
            return;
        }
        if (!silent) {
            plugin.messages().sendNamed(Bukkit.getServer(), "gate.challenge_started",
                    "tier", tier.name(),
                    "challenge", plugin.challenges().displayName(tier.challenge()));
            Sounds.toAll(plugin.configs().border().getString("gate.challenge_sound",
                    "block.beacon.activate"), 1.0f, 1.0f);
        }
    }

    private void startShardStage(Tier tier, boolean silent) {
        stageTwoState = GateState.SHARD_AWAITED;
        shardAwaitedSince = System.currentTimeMillis();
        if (!silent) {
            plugin.messages().sendNamed(Bukkit.getServer(), "gate.shard_awaited",
                    "tier", tier.name(), "shards", tier.shardCount());
            Sounds.toAll(plugin.configs().border().getString("gate.shard_sound",
                    "block.amethyst_block.chime"), 1.0f, 1.0f);
        }
    }

    // ------------------------------------------------------ stage two: finish

    /** A gate boss has died. */
    public void onGateBossDefeated(int tierIndex) {
        liveBoss = null;
        if (stageTwoTier != tierIndex || stageTwoState != GateState.BOSS_LIVE) {
            return;
        }
        openTier(tierIndex, false);
    }

    /** A gate challenge has been completed. */
    public void onGateChallengeComplete(int tierIndex) {
        if (stageTwoTier != tierIndex || stageTwoState != GateState.CHALLENGE_LIVE) {
            return;
        }
        openTier(tierIndex, false);
    }

    /**
     * Someone has handed over a Border Shard.
     *
     * @return true when the shard was accepted. The caller then takes the item from the player.
     */
    public boolean onShardHandedIn(Player player) {
        if (stageTwoState != GateState.SHARD_AWAITED || stageTwoTier < 0) {
            return false;
        }
        Tier tier = plugin.ladder().at(stageTwoTier);
        if (tier == null) {
            return false;
        }
        shardsHandedIn++;
        save();

        int remaining = Math.max(0, tier.shardCount() - shardsHandedIn);
        plugin.messages().sendNamed(Bukkit.getServer(), "gate.shard_handed_in",
                "player", player.getName(), "tier", tier.name(), "remaining", remaining);

        int reward = plugin.configs().tiers().getInt("payout.shard_bearer", 50);
        if (reward > 0) {
            plugin.points().add(player.getUniqueId(), reward);
            plugin.messages().sendNamed(player, "shard.reward",
                    "points", reward, "balance", plugin.points().balance(player.getUniqueId()));
        }
        if (remaining <= 0) {
            openTier(stageTwoTier, false);
        }
        return true;
    }

    // ------------------------------------------------- anti-deadlock valve

    /**
     * A shard tier can stall: the resources are in, and nobody is holding a shard.
     *
     * <p>After a configured wait, shards get cheaper in the shop and drop more often from crates,
     * rather than the event simply stopping. {@code EndgameManager} calls this on its timer.
     */
    public void checkShardValve() {
        if (stageTwoState != GateState.SHARD_AWAITED || valveTripped || shardAwaitedSince <= 0) {
            return;
        }
        long after = Math.max(60, plugin.configs().tiers()
                .getLong("shard_valve.after_seconds", 900)) * 1000L;
        long waited = System.currentTimeMillis() - shardAwaitedSince;
        if (waited < after) {
            return;
        }
        valveTripped = true;
        save();

        Tier tier = plugin.ladder().at(stageTwoTier);
        plugin.getLogger().warning("SHARD VALVE TRIPPED on tier "
                + (tier == null ? stageTwoTier : tier.id()) + " after "
                + Durations.full(Duration.ofMillis(waited))
                + " with no shard handed in. Shard price is now x"
                + plugin.configs().tiers().getDouble("shard_valve.price_multiplier", 0.5)
                + " in the shop and its crate weight is x"
                + plugin.configs().tiers().getDouble("shard_valve.crate_weight_multiplier", 3.0)
                + ". This is a stall, not a design intent - if it keeps happening, the shard "
                + "economy is too tight.");
        plugin.messages().sendNamed(Bukkit.getServer(), "gate.shard_valve_tripped");
    }

    /** Whether the shard valve is currently making shards cheaper and commoner. */
    public boolean shardValveTripped() {
        return valveTripped && stageTwoState == GateState.SHARD_AWAITED;
    }

    /** How long a shard tier has been waiting, for the status report. */
    public Duration shardWait() {
        if (stageTwoState != GateState.SHARD_AWAITED || shardAwaitedSince <= 0) {
            return Duration.ZERO;
        }
        return Duration.ofMillis(System.currentTimeMillis() - shardAwaitedSince);
    }

    // ------------------------------------------------------------- opening

    /** Opens a tier: widens the border, then lines up the next tier. Does nothing if already open. */
    private void openTier(int index, boolean silent) {
        Tier tier = plugin.ladder().at(index);
        if (tier == null || !openedTiers.add(index)) {
            return;
        }
        double previousDiameter = plugin.border().currentDiameter();

        // Only when it is this tier's own stage two. Staff can force a different tier open while
        // one is running, and clearing it then would orphan a live gate boss.
        if (stageTwoTier == index) {
            clearStageTwo();
        }
        // A forced tier leaves its challenge bound, and a bound timed challenge restarts itself
        // every time it fails.
        plugin.challenges().releaseGateChallenge(index);
        save();

        if (!silent) {
            plugin.border().enqueue(tier.diameter(), tier.name());
        }
        plugin.structures().ensureRingForTier(previousDiameter, tier.diameter());
        // New ground means new villages in reach. This is most of what makes an
        // expansion worth having beyond a bigger number.
        int adopted = plugin.villages().discoverInsideBorder();
        if (adopted > 0) {
            plugin.getLogger().info("Tier " + tier.id() + " brought " + adopted
                    + " new village(s) into reach.");
        }
        if (!silent) {
            // Three seconds late, so it lands after the expansion broadcast rather than competing
            // with it. Skipped when silent, because a restart should not announce shop unlocks as
            // if they had just happened.
            //
            // Guarded because this is decoration hanging off the pipeline's most important
            // moment. A shop that failed to load, or a bad entry in shop.yml, must not be able to
            // throw out of a scheduled task and take a border expansion with it - the tier is the
            // event, the announcement is a nicety.
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                try {
                    plugin.shop().announceTierUnlocks(index);
                } catch (RuntimeException ex) {
                    plugin.getLogger().warning("Tier " + index + " opened, but announcing its shop"
                            + " unlocks failed: " + ex);
                }
            }, 3 * TICKS_PER_SECOND);
        }

        // The next tier starts taking contributions once the ring has finished moving, so the
        // expansion is its own moment rather than being stepped on by the next bar appearing.
        Bukkit.getScheduler().runTaskLater(plugin, () -> advance(silent),
                Math.max(TICKS_PER_SECOND,
                        plugin.configs().border().getInt("expansion_seconds", 45) * TICKS_PER_SECOND
                                + 2 * TICKS_PER_SECOND));
    }

    private void clearStageTwo() {
        stageTwoTier = -1;
        stageTwoState = GateState.LOCKED;
        liveBoss = null;
        shardsHandedIn = 0;
        valveTripped = false;
        shardAwaitedSince = 0;
    }

    /**
     * Last-resort staff override. Opens a tier in one step, killing that tier's gate boss if it is
     * out.
     *
     * <p>Broadcasts as if it were earned - players must not be able to tell it was forced.
     */
    public boolean forceOpen(int tierIndex) {
        Tier tier = plugin.ladder().at(tierIndex);
        if (tier == null) {
            return false;
        }
        plugin.getLogger().warning("STAFF OVERRIDE: tier " + tierIndex + " (" + tier.id()
                + ", diameter " + tier.diameter() + ") forced open. "
                + "The broadcast presents this as earned.");
        if (stageTwoTier == tierIndex && liveBoss != null) {
            // The boss dying opens the tier, through onGateBossDefeated.
            liveBoss.forceDefeat();
            return true;
        }
        if (plugin.contributions().activeTierIndex() == tierIndex) {
            plugin.contributions().deactivate();
        }
        openTier(tierIndex, false);
        return true;
    }

    /** Startup fast-forward: re-establish whatever was running, without announcing anything. */
    public void fastForward() {
        if (!plugin.schedule().live()) {
            return;
        }
        // During the collapse the border is meant to be narrower than the ladder entitles. Widening
        // it back would undo the ending on every restart in the last hour.
        plugin.border().restoreForOpenedTiers(openedTiers, plugin.ladder(),
                !plugin.schedule().inCollapse());
        advance(true);
    }

    /**
     * Staff repair: put the border back to what the opened tiers entitle, without touching any
     * other event state. The non-destructive half of {@code /chunkbound reset}.
     */
    public void reapplyBorder() {
        plugin.border().reapply(openedTiers, plugin.ladder());
    }

    /** Staff reset. Wipes gate progress so the ladder starts again from the bottom. */
    public void reset() {
        openedTiers.clear();
        clearStageTwo();
        save();
        plugin.contributions().reset();
        advance(false);
    }

    /**
     * The human name of a tier's stage two, for anything a player reads.
     *
     * <p>{@code Tier.stageTwoReference()} is an internal id for a boss or a challenge -
     * {@code chunk_warden}, {@code all_in_iron}. Shown as it is, a player would read "challenge
     * running (all_in_iron)" and be none the wiser. The id is the key into the config; the name is
     * the thing that was written to be read.
     *
     * <p>Falls back to the id rather than to nothing: a stage two whose reference does not resolve
     * is a config error, and hiding it would make that error invisible in exactly the place
     * somebody would notice it.
     */
    public String stageTwoName(int tierIndex) {
        Tier tier = plugin.ladder().at(tierIndex);
        if (tier == null) {
            return "";
        }
        String reference = tier.stageTwoReference();
        if (reference == null || reference.isBlank()) {
            return "";
        }
        return switch (tier.stageTwo()) {
            case BOSS -> {
                var definition = plugin.bosses().definition(reference);
                yield definition == null ? reference : definition.plainName();
            }
            case CHALLENGE -> plugin.challenges().displayName(reference);
            default -> reference;
        };
    }

    /** One line per tier, for {@code /chunkbound status}. */
    public List<String> describeTiers() {
        List<String> out = new ArrayList<>();
        for (Tier tier : plugin.ladder().tiers()) {
            GateState state = state(tier.index());
            StringBuilder line = new StringBuilder()
                    .append("tier ").append(tier.index())
                    .append(" d=").append(Math.round(tier.diameter()))
                    .append(" ").append(tier.stageTwo())
                    .append("(").append(tier.stageTwoReference()).append(")")
                    .append(" ").append(state);
            if (state == GateState.FILLING) {
                line.append(" ").append(plugin.contributions().banked())
                        .append("/").append(plugin.contributions().required());
            }
            if (state == GateState.SHARD_AWAITED) {
                line.append(" ").append(shardsHandedIn).append("/").append(tier.shardCount())
                        .append(" waited=").append(Durations.full(shardWait()))
                        .append(valveTripped ? " VALVE" : "");
            }
            out.add(line.toString());
        }
        return out;
    }

    private Location gateBossSpawn() {
        World world = plugin.overworld();
        if (world == null) {
            return null;
        }
        double min = plugin.configs().border().getDouble("gate.boss_min_distance_from_hub", 40.0);
        Location spot = Terrain.randomInsideBorder(world, min, 32);
        if (spot != null) {
            return spot;
        }
        // On a small early border there may be no standable point that far out. A boss fight at the
        // hub is not ideal, but a boss that never spawns means a tier that can never open.
        plugin.getLogger().warning("No standable gate-boss spawn at least " + min
                + " blocks out - falling back to the hub.");
        return plugin.hubLocation();
    }
}
