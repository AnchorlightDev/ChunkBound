package dev.anchorlight.chunkbound.challenge;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.CustomTrigger;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.GoalType;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.ServerGoal;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.Solo;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.Timed;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.TimedType;
import dev.anchorlight.stonelib.scaling.ScaledTarget;
import dev.anchorlight.stonelib.scaling.Scaling;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.time.Durations;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Solo, server-wide and timed challenges.
 *
 * <p>Definitions come from {@code challenges.yml}. Progress is saved to a file in the plugin's own
 * folder, so deleting the world does not clear it; {@link #reset()} does.
 *
 * <p>A challenge can also be a tier's <strong>stage two</strong>, called a gate challenge here. When
 * one completes, the gate is told directly rather than through a generic "goal completed" hook: the
 * border waits on it, so there must be no doubt about which tier it belongs to.
 */
public final class ChallengeManager {

    private static final String KEY_SOLO = "solo_completions";
    private static final String KEY_GOALS = "goals";

    /** How close to the border, in blocks, counts as having reached its edge. */
    private static final double BORDER_EDGE_MARGIN = 4;
    /** A full hunger bar, in Minecraft's food points. */
    private static final int FULL_FOOD_LEVEL = 20;

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;

    private final Map<String, Solo> solo = new LinkedHashMap<>();
    private final Map<String, ServerGoal> goals = new LinkedHashMap<>();
    private final Map<String, Timed> timed = new LinkedHashMap<>();

    private final Map<UUID, Set<String>> soloCompletions = new ConcurrentHashMap<>();
    private final Map<String, Integer> goalProgress = new ConcurrentHashMap<>();
    private final Map<String, Map<UUID, Integer>> contributions = new ConcurrentHashMap<>();
    private final Set<String> completedGoals = ConcurrentHashMap.newKeySet();

    private final Map<String, ActiveTimed> activeTimed = new ConcurrentHashMap<>();

    /**
     * Challenge id -> the tier whose stage two it is.
     *
     * <p>Not persisted here: the gate owns which tier is in stage two and re-establishes this on
     * boot, so there is exactly one source of truth for it.
     */
    private final Map<String, Integer> gateChallenges = new ConcurrentHashMap<>();

    private BukkitTask stateGoalTask;

    public ChallengeManager(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    // ---------------------------------------------------------------- loading

    public void reload() {
        solo.clear();
        goals.clear();
        timed.clear();
        var config = plugin.configs().challenges();

        ConfigurationSection soloSection = config.getConfigurationSection("solo");
        if (soloSection != null) {
            for (String id : soloSection.getKeys(false)) {
                ConfigurationSection entry = soloSection.getConfigurationSection(id);
                if (entry == null) {
                    continue;
                }
                String key = id.toLowerCase(Locale.ROOT);
                solo.put(key, new Solo(
                        key,
                        entry.getString("name", id),
                        entry.getString("description", ""),
                        entry.getInt("points", 1),
                        normaliseAdvancement(entry.getString("advancement")),
                        enumOf(CustomTrigger.class, entry.getString("trigger"), CustomTrigger.NONE),
                        entry.getInt("trigger_amount", 1)));
            }
        }

        ConfigurationSection goalSection = config.getConfigurationSection("server_wide");
        if (goalSection != null) {
            for (String id : goalSection.getKeys(false)) {
                ConfigurationSection entry = goalSection.getConfigurationSection(id);
                if (entry == null) {
                    continue;
                }
                String key = id.toLowerCase(Locale.ROOT);
                goals.put(key, new ServerGoal(
                        key,
                        entry.getString("name", id),
                        entry.getString("description", ""),
                        enumOf(GoalType.class, entry.getString("type"), GoalType.MANUAL),
                        spec(entry),
                        entry.getInt("contributor_pool", 100),
                        entry.getInt("flat_bonus", 2),
                        entry.getBoolean("repeatable", false)));
            }
        }

        ConfigurationSection timedSection = config.getConfigurationSection("timed");
        if (timedSection != null) {
            for (String id : timedSection.getKeys(false)) {
                ConfigurationSection entry = timedSection.getConfigurationSection(id);
                if (entry == null) {
                    continue;
                }
                List<Integer> countdown = entry.getIntegerList("countdown_seconds");
                if (countdown.isEmpty()) {
                    countdown = List.of(60, 30, 10, 5);
                }
                String key = id.toLowerCase(Locale.ROOT);
                timed.put(key, new Timed(
                        key,
                        entry.getString("name", id),
                        entry.getString("description", ""),
                        enumOf(TimedType.class, entry.getString("type"), TimedType.NO_DEATHS),
                        Math.max(10, entry.getInt("duration_seconds", 600)),
                        spec(entry),
                        entry.getInt("points", 5),
                        countdown));
            }
        }
        plugin.getLogger().info("Challenges loaded: " + solo.size() + " solo, "
                + goals.size() + " server-wide, " + timed.size() + " timed.");
    }

    /** Reads the shared scaling block that both goals and timed challenges carry. */
    private static ScaledTarget.Spec spec(ConfigurationSection entry) {
        int target = Math.max(1, entry.getInt("target", 1));
        return new ScaledTarget.Spec(
                ScaledTarget.parse(entry.getString("scaling"), Scaling.NONE),
                target,
                entry.getInt("target_per_player", 0),
                entry.getDouble("fraction", 0.0),
                Math.max(1, entry.getInt("target_min", 1)),
                entry.getInt("target_max", target));
    }

    private static String normaliseAdvancement(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return value.contains(":") ? value : "minecraft:" + value;
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String raw, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    // ------------------------------------------------------------ persistence

    public void loadProgress() {
        soloCompletions.clear();
        goalProgress.clear();
        contributions.clear();
        completedGoals.clear();

        store.getUuidStringLists(KEY_SOLO).forEach((uuid, ids) -> {
            Set<String> set = ConcurrentHashMap.newKeySet();
            set.addAll(ids);
            soloCompletions.put(uuid, set);
        });
        for (String goalId : store.keys(KEY_GOALS)) {
            goalProgress.put(goalId, store.getInt(KEY_GOALS + "." + goalId + ".progress", 0));
            if (store.getBoolean(KEY_GOALS + "." + goalId + ".completed", false)) {
                completedGoals.add(goalId);
            }
            Map<UUID, Integer> perPlayer = store.getUuidInts(KEY_GOALS + "." + goalId + ".contributions");
            if (!perPlayer.isEmpty()) {
                contributions.put(goalId, new ConcurrentHashMap<>(perPlayer));
            }
        }
    }

    public void saveProgress() {
        Map<UUID, List<String>> soloOut = new LinkedHashMap<>();
        soloCompletions.forEach((uuid, ids) -> soloOut.put(uuid, new ArrayList<>(ids)));
        store.setUuidStringLists(KEY_SOLO, soloOut);

        store.set(KEY_GOALS, null);
        Set<String> allGoals = new java.util.LinkedHashSet<>(goalProgress.keySet());
        allGoals.addAll(completedGoals);
        for (String goalId : allGoals) {
            store.set(KEY_GOALS + "." + goalId + ".progress", goalProgress.getOrDefault(goalId, 0));
            store.set(KEY_GOALS + "." + goalId + ".completed", completedGoals.contains(goalId));
            Map<UUID, Integer> perPlayer = contributions.get(goalId);
            if (perPlayer != null) {
                perPlayer.forEach((uuid, amount) ->
                        store.set(KEY_GOALS + "." + goalId + ".contributions." + uuid, amount));
            }
        }
        store.save();
    }

    public void saveIfDirty() {
        if (store.dirty()) {
            saveProgress();
        }
    }

    // ------------------------------------------------------------------- solo

    public Collection<Solo> soloChallenges() {
        return solo.values();
    }

    public boolean hasCompletedSolo(UUID uuid, String id) {
        Set<String> completed = soloCompletions.get(uuid);
        return completed != null && completed.contains(id);
    }

    /** Awards a solo challenge once per player. Returns false if it was already claimed. */
    public boolean completeSolo(Player player, String id) {
        Solo challenge = solo.get(id.toLowerCase(Locale.ROOT));
        if (challenge == null || player == null) {
            return false;
        }
        Set<String> completed = soloCompletions.computeIfAbsent(player.getUniqueId(),
                key -> ConcurrentHashMap.newKeySet());
        if (!completed.add(challenge.id())) {
            return false;
        }
        store.markDirty();
        plugin.points().add(player.getUniqueId(), challenge.points());
        plugin.messages().sendNamed(player, "challenge.solo_complete",
                "name", challenge.name(),
                "points", challenge.points(),
                "balance", plugin.points().balance(player.getUniqueId()));
        Sounds.toPlayer(player, plugin.configs().challenges()
                .getString("solo_complete_sound", "entity.player.levelup"), 0.7f, 1.4f);
        return true;
    }

    /** Matches a completed vanilla advancement against solo definitions. */
    public void onAdvancement(Player player, String advancementKey) {
        if (advancementKey == null) {
            return;
        }
        for (Solo challenge : solo.values()) {
            if (advancementKey.equalsIgnoreCase(challenge.advancement())) {
                completeSolo(player, challenge.id());
            }
        }
    }

    /** Fires solo challenges backed by a custom trigger rather than an advancement. */
    public void onCustomTrigger(Player player, CustomTrigger trigger, int amount) {
        for (Solo challenge : solo.values()) {
            if (challenge.trigger() == trigger && amount >= challenge.triggerAmount()) {
                completeSolo(player, challenge.id());
            }
        }
    }

    // ------------------------------------------------------------ server-wide

    public Collection<ServerGoal> serverGoals() {
        return goals.values();
    }

    public ServerGoal goal(String id) {
        return id == null ? null : goals.get(id.toLowerCase(Locale.ROOT));
    }

    public int progress(String goalId) {
        return goalProgress.getOrDefault(goalId, 0);
    }

    public boolean isGoalComplete(String goalId) {
        return completedGoals.contains(goalId);
    }

    public String displayName(String id) {
        if (id == null) {
            return "";
        }
        ServerGoal goal = goal(id);
        if (goal != null) {
            return goal.name();
        }
        Timed definition = timed.get(id.toLowerCase(Locale.ROOT));
        return definition == null ? id : definition.name();
    }

    /**
     * The target a goal must actually reach right now.
     *
     * <p>Two invariants matter more than the arithmetic: the result never drops below progress
     * already made, so work done is never invalidated and a goal can never be made
     * un-completable; and it is never below 1.
     */
    public int effectiveTarget(ServerGoal goal) {
        if (goal == null) {
            return 1;
        }
        // "Everyone in iron" is population-relative by construction: the target is however many
        // people are actually online, so that partial progress can never reach it. This has to
        // bypass both the configured target and the progress floor - with a configured target of
        // 1, storing the number of players in iron as progress meant a SINGLE player satisfied a
        // goal that gates a border tier.
        if (goal.type() == GoalType.ALL_WEARING_IRON) {
            int floor = plugin.configs().challenges().getInt("min_players_for_state_goals", 2);
            return Math.max(floor, Bukkit.getOnlinePlayers().size());
        }
        int scaled = ScaledTarget.compute(goal.scaling(), plugin.population().peak());
        return ScaledTarget.atLeastProgress(scaled, progress(goal.id()));
    }

    public int effectiveTarget(Timed definition) {
        return definition == null ? 1
                : ScaledTarget.compute(definition.scaling(), plugin.population().peak());
    }

    /**
     * Whether server-wide goals may make progress at all.
     *
     * <p>Below the floor, progress is paused rather than allowed: one person grinding a scaled-down
     * target solo overnight would open a gate for nobody, and the stage two that follows is meant
     * to be faced by a group.
     */
    public boolean serverGoalsActive() {
        int floor = plugin.configs().challenges().getInt("min_players_for_server_goals", 2);
        return Bukkit.getOnlinePlayers().size() >= floor;
    }

    /** Adds counting progress to a goal and credits the contributor. */
    public void contribute(String goalId, UUID contributor, int amount) {
        if (goalId == null || amount <= 0) {
            return;
        }
        String id = goalId.toLowerCase(Locale.ROOT);
        ServerGoal goal = goals.get(id);
        if (goal == null || completedGoals.contains(id) || !serverGoalsActive()) {
            return;
        }
        int updated = goalProgress.merge(id, amount, Integer::sum);
        if (contributor != null) {
            contributions.computeIfAbsent(id, key -> new ConcurrentHashMap<>())
                    .merge(contributor, amount, Integer::sum);
        }
        store.markDirty();
        if (updated >= effectiveTarget(goal)) {
            completeGoal(goal);
        }
    }

    /** Sets absolute progress for state-shaped goals. */
    public void setStateProgress(String goalId, int value, Collection<UUID> participants) {
        String id = goalId.toLowerCase(Locale.ROOT);
        ServerGoal goal = goals.get(id);
        if (goal == null || completedGoals.contains(id) || !serverGoalsActive()) {
            return;
        }
        goalProgress.put(id, value);
        store.markDirty();
        if (value >= effectiveTarget(goal)) {
            Map<UUID, Integer> perPlayer =
                    contributions.computeIfAbsent(id, key -> new ConcurrentHashMap<>());
            participants.forEach(uuid -> perPlayer.merge(uuid, 1, Integer::sum));
            completeGoal(goal);
        }
    }

    public void forceComplete(String goalId) {
        ServerGoal goal = goal(goalId);
        if (goal == null) {
            Timed definition = timed.get(goalId == null ? "" : goalId.toLowerCase(Locale.ROOT));
            if (definition != null) {
                finishTimed(definition, true);
            }
            return;
        }
        goalProgress.put(goal.id(), effectiveTarget(goal));
        completeGoal(goal);
    }

    private void completeGoal(ServerGoal goal) {
        if (!completedGoals.add(goal.id())) {
            return;
        }
        store.markDirty();
        payoutGoal(goal);
        plugin.messages().sendNamed(Bukkit.getServer(), "challenge.goal_complete",
                "name", goal.name(), "target", effectiveTarget(goal));
        Sounds.toAll(plugin.configs().challenges()
                .getString("goal_complete_sound", "ui.toast.challenge_complete"), 1.0f, 1.0f);

        // The Nether being reached gates the resource mix, so it is latched centrally rather than
        // left as a goal nobody else can see.
        if (goal.type() == GoalType.NETHER_PORTAL_LIT) {
            plugin.dimensions().reachNether();
        }
        notifyGateIfGateChallenge(goal.id());

        if (goal.repeatable()) {
            completedGoals.remove(goal.id());
            goalProgress.put(goal.id(), 0);
            contributions.remove(goal.id());
        }
        saveProgress();
    }

    /**
     * Contributors split the pool in proportion to their share; everyone online at completion also
     * takes a smaller flat bonus.
     */
    private void payoutGoal(ServerGoal goal) {
        Map<UUID, Integer> perPlayer = contributions.getOrDefault(goal.id(), Map.of());
        int total = perPlayer.values().stream().mapToInt(Integer::intValue).sum();
        if (total > 0 && goal.contributorPool() > 0) {
            for (Map.Entry<UUID, Integer> entry : perPlayer.entrySet()) {
                int share = (int) Math.round(goal.contributorPool()
                        * (entry.getValue() / (double) total));
                if (share <= 0) {
                    continue;
                }
                plugin.points().add(entry.getKey(), share);
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player != null) {
                    plugin.messages().sendNamed(player, "challenge.goal_contributor_payout",
                            "name", goal.name(), "points", share,
                            "balance", plugin.points().balance(entry.getKey()));
                }
            }
        }
        if (goal.flatBonus() > 0) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                plugin.points().add(player.getUniqueId(), goal.flatBonus());
                plugin.messages().sendNamedActionBar(player, "challenge.goal_flat_bonus",
                        "points", goal.flatBonus(),
                        "balance", plugin.points().balance(player.getUniqueId()));
            }
        }
    }

    // ------------------------------------------------------------ stage two

    /**
     * Starts a challenge as a tier's stage two.
     *
     * <p>A gate challenge is reset before it starts. A goal that was already complete earlier in
     * the event would otherwise open the tier the instant it was named, which is the single most
     * confusing way for a border to move.
     *
     * @return false when the id names nothing, so the gate can fall back rather than stall
     */
    public boolean startGateChallenge(String challengeId, int tierIndex) {
        if (challengeId == null) {
            return false;
        }
        String id = challengeId.toLowerCase(Locale.ROOT);
        ServerGoal goal = goals.get(id);
        if (goal != null) {
            completedGoals.remove(id);
            goalProgress.put(id, 0);
            contributions.remove(id);
            gateChallenges.put(id, tierIndex);
            saveProgress();
            return true;
        }
        Timed definition = timed.get(id);
        if (definition != null) {
            gateChallenges.put(id, tierIndex);
            startTimed(id);
            return true;
        }
        return false;
    }

    /** Forgets which challenge was gating a tier, once that tier is open by any route. */
    public void releaseGateChallenge(int tierIndex) {
        gateChallenges.values().removeIf(bound -> bound == tierIndex);
    }

    private void notifyGateIfGateChallenge(String challengeId) {
        Integer tierIndex = gateChallenges.remove(challengeId);
        if (tierIndex != null) {
            plugin.gates().onGateChallengeComplete(tierIndex);
        }
    }

    /**
     * Re-registers a gate challenge after a restart, without resetting its progress.
     *
     * <p>A server goal only needs the binding back - its progress is persisted and it will
     * complete on its own. A <em>timed</em> challenge needs more: its window lived in a scheduler
     * task that died with the old process, so it is restarted here. Otherwise the tier would sit
     * in CHALLENGE_LIVE with nothing counting down and no way to finish it.
     */
    public void adoptGateChallenge(String challengeId, int tierIndex) {
        if (challengeId == null) {
            return;
        }
        String id = challengeId.toLowerCase(Locale.ROOT);
        gateChallenges.put(id, tierIndex);

        if (timed.containsKey(id) && !activeTimed.containsKey(id)) {
            plugin.getLogger().info("Gate challenge " + id + " for tier " + tierIndex
                    + " lost its window in a restart - starting it again.");
            startTimed(id);
        }
    }

    // ------------------------------------------------------------------ timed

    /** State of one running timed challenge. */
    public static final class ActiveTimed {
        final Timed definition;
        final long endMillis;
        /** Who gets paid on success. Left empty, everyone online is paid instead. */
        final Set<UUID> qualified = ConcurrentHashMap.newKeySet();
        int counter;
        boolean failed;
        BukkitTask task;

        ActiveTimed(Timed definition, long endMillis) {
            this.definition = definition;
            this.endMillis = endMillis;
        }

        public Timed definition() {
            return definition;
        }

        public long secondsRemaining() {
            return Math.max(0, (endMillis - System.currentTimeMillis()) / 1000L);
        }
    }

    public Collection<Timed> timedChallenges() {
        return timed.values();
    }

    public Collection<ActiveTimed> active() {
        return activeTimed.values();
    }

    /** Starts a timed challenge. Returns false when it is unknown or already running. */
    public boolean startTimed(String id) {
        if (id == null) {
            return false;
        }
        String key = id.toLowerCase(Locale.ROOT);
        Timed definition = timed.get(key);
        if (definition == null || activeTimed.containsKey(key)) {
            return false;
        }
        ActiveTimed running = new ActiveTimed(definition,
                System.currentTimeMillis() + definition.durationSeconds() * 1000L);
        activeTimed.put(key, running);

        plugin.messages().sendNamed(Bukkit.getServer(), "challenge.timed_started",
                "name", definition.name(),
                "description", definition.description(),
                "seconds", Durations.full(definition.durationSeconds()),
                "target", effectiveTarget(definition));
        Sounds.toAll(plugin.configs().challenges()
                .getString("timed_start_sound", "block.note_block.pling"), 1.0f, 1.2f);

        running.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickTimed(running),
                20L, 20L);
        return true;
    }

    private void tickTimed(ActiveTimed running) {
        long remaining = running.secondsRemaining();
        if (running.definition.countdownSeconds().contains((int) remaining)) {
            plugin.messages().sendNamed(Bukkit.getServer(), "challenge.timed_countdown",
                    "name", running.definition.name(), "seconds", Durations.full(remaining));
        }
        switch (running.definition.type()) {
            case ALL_FULL_HEALTH_AND_HUNGER -> {
                var online = Bukkit.getOnlinePlayers();
                if (!online.isEmpty() && online.stream().allMatch(player ->
                        player.getHealth() >= player.getAttribute(
                                org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()
                                && player.getFoodLevel() >= FULL_FOOD_LEVEL)) {
                    online.forEach(player -> running.qualified.add(player.getUniqueId()));
                    finishTimed(running.definition, true);
                    return;
                }
            }
            case PLAYER_COUNT -> {
                if (Bukkit.getOnlinePlayers().size() >= effectiveTarget(running.definition)) {
                    Bukkit.getOnlinePlayers().forEach(p -> running.qualified.add(p.getUniqueId()));
                    finishTimed(running.definition, true);
                    return;
                }
            }
            case FIRST_TO_BORDER_EDGE -> {
                double edge = plugin.border().currentDiameter() / 2.0;
                var centre = plugin.overworld() == null ? null
                        : plugin.overworld().getWorldBorder().getCenter();
                if (centre != null) {
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        if (!player.getWorld().equals(centre.getWorld())) {
                            continue;
                        }
                        // Flat and per axis: the border is a square, and its centre sits at
                        // y=0, so a straight-line distance is won by standing on a hill.
                        double distance = Math.max(
                                Math.abs(player.getLocation().getX() - centre.getX()),
                                Math.abs(player.getLocation().getZ() - centre.getZ()));
                        if (distance >= edge - BORDER_EDGE_MARGIN) {
                            running.qualified.add(player.getUniqueId());
                            finishTimed(running.definition, true);
                            return;
                        }
                    }
                }
            }
            default -> {
                // Counter- and failure-driven types resolve on their listeners or at expiry.
            }
        }
        if (remaining <= 0) {
            boolean success = switch (running.definition.type()) {
                case NO_DEATHS -> !running.failed;
                case MOB_KILLS, BLOCKS_PLACED, KILL_WITH_WOODEN_SWORD ->
                        // Normally won the moment the target is met. Checked again here because
                        // a scaled target can drop after the last kill or block.
                        running.counter >= effectiveTarget(running.definition);
                default -> false;
            };
            finishTimed(running.definition, success);
        }
    }

    /** Feeds a counting timed challenge. */
    public void progressTimed(TimedType type, Player player, int amount) {
        for (ActiveTimed running : activeTimed.values()) {
            if (running.definition.type() != type) {
                continue;
            }
            running.counter += amount;
            if (player != null) {
                running.qualified.add(player.getUniqueId());
            }
            if (running.counter >= effectiveTarget(running.definition)) {
                finishTimed(running.definition, true);
            }
        }
    }

    /** Marks a failure-shaped timed challenge as failed. */
    public void failTimed(TimedType type) {
        for (ActiveTimed running : activeTimed.values()) {
            if (running.definition.type() == type) {
                running.failed = true;
            }
        }
    }

    private void finishTimed(Timed definition, boolean success) {
        ActiveTimed running = activeTimed.remove(definition.id());
        if (running == null) {
            return;
        }
        if (running.task != null) {
            running.task.cancel();
        }
        if (success) {
            Collection<UUID> paid = running.qualified.isEmpty()
                    ? Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList()
                    : running.qualified;
            for (UUID uuid : paid) {
                plugin.points().add(uuid, definition.points());
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) {
                    plugin.messages().sendNamed(player, "challenge.timed_reward",
                            "name", definition.name(), "points", definition.points(),
                            "balance", plugin.points().balance(uuid));
                }
            }
            plugin.messages().sendNamed(Bukkit.getServer(), "challenge.timed_success",
                    "name", definition.name());
            notifyGateIfGateChallenge(definition.id());
        } else {
            plugin.messages().sendNamed(Bukkit.getServer(), "challenge.timed_failed",
                    "name", definition.name());
            // A failed gate challenge must not strand the tier: it is restarted rather than
            // dropped, so the only way past a stage two is still to complete it.
            Integer tierIndex = gateChallenges.get(definition.id());
            if (tierIndex != null) {
                plugin.getLogger().info("Gate challenge " + definition.id()
                        + " failed for tier " + tierIndex + " - restarting it.");
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            // The tier may have been forced open, or the event closed, meanwhile.
                            if (plugin.schedule().live()
                                    && tierIndex.equals(gateChallenges.get(definition.id()))) {
                                startTimed(definition.id());
                            }
                        },
                        Math.max(20L, plugin.configs().challenges()
                                .getLong("gate_challenge_retry_seconds", 30) * 20L));
            }
        }
    }

    // ------------------------------------------------------------ state poll

    /** Polls state-shaped goals and samples the population window. */
    public void startStateGoalPolling() {
        stopStateGoalPolling();
        long period = Math.max(20L, plugin.configs().challenges()
                .getLong("state_poll_ticks", 100L));
        stateGoalTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            plugin.population().sample();
            pollStateGoals();
        }, period, period);
    }

    private void pollStateGoals() {
        if (!plugin.schedule().live()) {
            return;
        }
        for (ServerGoal goal : goals.values()) {
            if (completedGoals.contains(goal.id())) {
                continue;
            }
            switch (goal.type()) {
                case ALL_WEARING_IRON -> {
                    List<UUID> wearing = new ArrayList<>();
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        if (fullIron(player)) {
                            wearing.add(player.getUniqueId());
                        }
                    }
                    setStateProgress(goal.id(), wearing.size(), wearing);
                }
                case PLAYERS_SLEEPING -> {
                    List<UUID> sleeping = new ArrayList<>();
                    for (Player player : Bukkit.getOnlinePlayers()) {
                        if (player.isSleeping()) {
                            sleeping.add(player.getUniqueId());
                        }
                    }
                    setStateProgress(goal.id(), sleeping.size(), sleeping);
                }
                default -> {
                    // Counting goals are fed by listeners.
                }
            }
        }
    }

    /** Whether a player is in a full set of iron armour. */
    public static boolean fullIron(Player player) {
        var armour = player.getInventory().getArmorContents();
        int pieces = 0;
        for (var piece : armour) {
            if (piece != null && piece.getType().name().startsWith("IRON_")) {
                pieces++;
            }
        }
        return pieces >= 4;
    }

    public void stopStateGoalPolling() {
        if (stateGoalTask != null) {
            stateGoalTask.cancel();
            stateGoalTask = null;
        }
    }

    public void shutdown() {
        stopStateGoalPolling();
        cancelActiveTimed();
        saveProgress();
    }

    private void cancelActiveTimed() {
        for (ActiveTimed running : activeTimed.values()) {
            if (running.task != null) {
                running.task.cancel();
            }
        }
        activeTimed.clear();
    }

    /** Staff reset. */
    public void reset() {
        cancelActiveTimed();
        soloCompletions.clear();
        goalProgress.clear();
        contributions.clear();
        completedGoals.clear();
        gateChallenges.clear();
        saveProgress();
    }
}
