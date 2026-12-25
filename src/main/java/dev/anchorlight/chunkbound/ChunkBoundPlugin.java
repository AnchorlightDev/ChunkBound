package dev.anchorlight.chunkbound;

import dev.anchorlight.chunkbound.boss.BossListener;
import dev.anchorlight.chunkbound.boss.BossManager;
import dev.anchorlight.chunkbound.challenge.ChallengeListener;
import dev.anchorlight.chunkbound.challenge.ChallengeManager;
import dev.anchorlight.chunkbound.clock.EventSchedule;
import dev.anchorlight.chunkbound.command.AdminCommand;
import dev.anchorlight.chunkbound.command.PlayerCommands;
import dev.anchorlight.chunkbound.config.ConfigManager;
import dev.anchorlight.chunkbound.contribute.ContributionListener;
import dev.anchorlight.chunkbound.contribute.ContributionManager;
import dev.anchorlight.chunkbound.contribute.ContributionPost;
import dev.anchorlight.chunkbound.crate.CrateManager;
import dev.anchorlight.chunkbound.display.DisplayManager;
import dev.anchorlight.chunkbound.endgame.EndgameManager;
import dev.anchorlight.chunkbound.points.PointsListener;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.shard.BorderShard;
import dev.anchorlight.chunkbound.shop.Gadgets;
import dev.anchorlight.chunkbound.shop.ShopListener;
import dev.anchorlight.chunkbound.shop.ShopService;
import dev.anchorlight.chunkbound.border.BorderManager;
import dev.anchorlight.chunkbound.tier.DimensionState;
import dev.anchorlight.chunkbound.tier.GateManager;
import dev.anchorlight.chunkbound.tier.TierLadder;
import dev.anchorlight.chunkbound.util.StraySweeper;
import dev.anchorlight.chunkbound.village.VillageListener;
import dev.anchorlight.chunkbound.village.VillageManager;
import dev.anchorlight.chunkbound.world.HubBuilding;
import dev.anchorlight.chunkbound.world.PortalDecision;
import dev.anchorlight.chunkbound.world.NetherPortals;
import dev.anchorlight.chunkbound.world.StartingKit;
import dev.anchorlight.chunkbound.world.StructureGuarantee;
import dev.anchorlight.chunkbound.worldevent.WorldEventListener;
import dev.anchorlight.chunkbound.worldevent.WorldEventManager;
import dev.anchorlight.stonelib.clock.EventClock;
import dev.anchorlight.stonelib.display.ProgressBars;
import dev.anchorlight.stonelib.menu.MenuListener;
import dev.anchorlight.stonelib.message.IconOptions;
import dev.anchorlight.stonelib.message.MessageService;
import dev.anchorlight.stonelib.message.Sprites;
import dev.anchorlight.stonelib.scaling.PopulationWindow;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;

/**
 * ChunkBound: a border-expansion event.
 *
 * <p>The server begins confined to a single chunk. The world border is the spine of all
 * progression, and every tier of it is opened the same way: the community contributes resources
 * until the tier's requirement is full, and then one authored stage two - a boss, a challenge, or
 * a Border Shard - actually opens the ring.
 *
 * <p>Nothing persists beyond the event. State lives in flat files in the plugin's data folder and is
 * meant to be thrown away with the world: there is deliberately no database, and nothing earned
 * here is sent to any other server.
 */
public final class ChunkBoundPlugin extends JavaPlugin {

    /** Bumped when the shape of a state file changes, so a stale one is detected not misread. */
    private static final int STATE_VERSION = 1;

    private ConfigManager configs;
    private MessageService messages;
    private EventSchedule schedule;
    private PopulationWindow population;
    private ProgressBars bars;

    private YamlStore stateStore;
    private YamlStore pointsStore;
    private YamlStore progressStore;

    private PointsManager points;
    private TierLadder ladder;
    private DimensionState dimensions;
    private ContributionManager contributions;
    private ContributionPost contributionPost;
    private BorderManager border;
    private GateManager gates;
    private ChallengeManager challenges;
    private BossManager bosses;
    private CrateManager crates;
    private BorderShard shards;
    private Gadgets gadgets;
    private ShopService shop;
    private WorldEventManager worldEvents;
    private DisplayManager display;
    private EndgameManager endgame;
    private HubBuilding hubBuilding;
    private StructureGuarantee structures;
    private PortalDecision portal;
    private VillageManager villages;
    private StartingKit startingKit;
    private NetherPortals netherPortals;
    private ChallengeListener challengeListener;
    private StraySweeper strays;

    private BukkitTask upkeepTask;

    @Override
    public void onEnable() {
        configs = new ConfigManager(this);
        configs.loadAll();
        // The <icon:'MATERIAL'> tag, so messages.yml can put a real inventory sprite inline.
        // Passed to this plugin's own MessageService rather than registered globally - the tag
        // belongs to ChunkBound, not to every plugin sharing the JVM.
        messages = new MessageService(this, "messages.yml",
                Sprites.iconResolver(IconOptions.defaults()));

        schedule = new EventSchedule(configs, getLogger());
        population = new PopulationWindow(() -> Bukkit.getOnlinePlayers().size(),
                Duration.ofMinutes(configs.challenges().getLong("population_window_minutes", 30)));
        bars = new ProgressBars();

        // Three state files rather than one: points churn constantly, challenge progress churns
        // occasionally, and state.yml holds what must never be lost (opened tiers, the hub, the
        // portal decision). Keeping them apart means one corrupt file does not cost all three.
        stateStore = new YamlStore(this, "state.yml", STATE_VERSION);
        pointsStore = new YamlStore(this, "points.yml", STATE_VERSION);
        progressStore = new YamlStore(this, "progress.yml", STATE_VERSION);
        stateStore.load();
        pointsStore.load();
        progressStore.load();

        points = new PointsManager(this, pointsStore);
        points.load();

        ladder = new TierLadder(configs, getLogger());
        ladder.reload();

        dimensions = new DimensionState(stateStore, getLogger());
        dimensions.load();

        shards = new BorderShard(this);
        gadgets = new Gadgets(this);

        contributions = new ContributionManager(this, stateStore);
        contributionPost = new ContributionPost(this, stateStore);
        border = new BorderManager(this);
        structures = new StructureGuarantee(this);
        hubBuilding = new HubBuilding(this, stateStore);

        challenges = new ChallengeManager(this, progressStore);
        challenges.reload();

        bosses = new BossManager(this);
        bosses.reload();

        crates = new CrateManager(this);
        crates.reload();

        shop = new ShopService(this, stateStore);
        shop.reload();

        // The gate needs the border, the bosses and the challenges; the bosses and challenges call
        // back into the gate when stage two resolves.
        gates = new GateManager(this, stateStore);
        worldEvents = new WorldEventManager(this);
        worldEvents.reload();
        portal = new PortalDecision(this, stateStore);
        villages = new VillageManager(this, stateStore);
        startingKit = new StartingKit(this, stateStore);
        netherPortals = new NetherPortals(this, stateStore);
        display = new DisplayManager(this);
        endgame = new EndgameManager(this);

        // Loads that depend on the managers existing.
        contributions.load();
        contributionPost.load();
        hubBuilding.load();
        challenges.loadProgress();
        gates.load();
        shop.load();
        portal.load();
        villages.load();
        startingKit.load();
        netherPortals.load();

        registerListeners();
        registerCommands();

        if (isFreshStart()) {
            getLogger().info("Fresh event start detected - applying the starting border.");
            // Only claim the event has started if the world was actually prepared. Marking it
            // regardless means one bad boot burns the single opportunity to do this, and every
            // later boot takes the "leave it as it is" branch over a world that was never set up.
            //
            // The hub has to come first and has to succeed: the border is centred on it, and
            // hubLocation() falls back to world spawn, so applying a border before knowing the hub
            // is real would centre a one-chunk ring on whatever is at world spawn, even open ocean.
            boolean hubReady = hubBuilding.placeIfMissing() || hubBuilding.placed();
            if (hubReady && border.applyStartingBorder()) {
                markStarted();
            } else if (!hubReady) {
                getLogger().severe("Starting border NOT applied - there is no hub to centre it on."
                        + " The event is not being marked as started; see the hub message above.");
            } else {
                getLogger().severe("Starting border NOT applied - the overworld was missing. The"
                        + " event is not being marked as started; fix worlds.overworld in"
                        + " config.yml and restart.");
            }
        } else {
            getLogger().info("Existing event state found - the border in level.dat is left as it is.");
        }

        clearSpawnProtection();

        points.startAutosave(configs.main().getInt("autosave_seconds", 300));
        challenges.startStateGoalPolling();
        display.start();
        worldEvents.start();
        endgame.start();
        startUpkeep();

        applyPhaseOnStartup();
        logStartupReport();
    }

    @Override
    public void onDisable() {
        if (upkeepTask != null) {
            upkeepTask.cancel();
            upkeepTask = null;
        }
        // Order matters: stop the things that mutate the world before saving state.
        if (endgame != null) {
            endgame.stop();
        }
        if (worldEvents != null) {
            worldEvents.shutdown();
        }
        if (bosses != null) {
            bosses.shutdown();
        }
        if (border != null) {
            border.shutdown();
        }
        if (display != null) {
            display.stop();
        }
        if (bars != null) {
            // A bossbar left showing survives the plugin unloading and only a relog clears it.
            bars.removeAll();
        }
        if (challenges != null) {
            challenges.shutdown();
        }
        if (contributions != null) {
            contributions.save();
        }
        if (shop != null) {
            shop.save();
        }
        if (villages != null) {
            villages.save();
        }
        if (points != null) {
            points.stopAutosave();
            points.saveNowBlocking();
        }
        Bukkit.getScheduler().cancelTasks(this);
        getLogger().info("ChunkBound disabled cleanly.");
    }

    private void registerListeners() {
        challengeListener = new ChallengeListener(this);
        strays = new StraySweeper(this);
        var manager = getServer().getPluginManager();
        manager.registerEvents(new PointsListener(this), this);
        manager.registerEvents(challengeListener, this);
        manager.registerEvents(new ContributionListener(this), this);
        manager.registerEvents(new ShopListener(this), this);
        manager.registerEvents(new BossListener(this), this);
        manager.registerEvents(new WorldEventListener(this), this);
        manager.registerEvents(new VillageListener(this), this);
        manager.registerEvents(strays, this);
        // One listener covers every StoneLib menu the plugin opens, including the shop.
        manager.registerEvents(new MenuListener(), this);
    }

    private void registerCommands() {
        AdminCommand admin = new AdminCommand(this);
        registerCommand("chunkbound", admin, admin);

        PlayerCommands player = new PlayerCommands(this);
        for (String name : new String[]{"points", "contribute", "shop", "crate", "challenges"}) {
            registerCommand(name, player, player);
        }
    }

    private void registerCommand(String name, CommandExecutor executor, TabCompleter completer) {
        var command = getCommand(name);
        if (command == null) {
            getLogger().severe("Command /" + name + " is missing from plugin.yml.");
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(completer);
    }

    /**
     * Brings the world into line with the clock on load, without replaying anything.
     *
     * <p>Because the schedule is absolute timestamps, a restart must not shift the event. If the
     * event is already under way the gate silently fast-forwards: the border is restored to what
     * the opened tiers entitle players to, and an owed stage two is put back. No announcements are
     * re-sent.
     */
    private void applyPhaseOnStartup() {
        // A crash during the Reflection world event can leave its mannequins standing. Sweep them
        // before anything else runs.
        worldEvents.sweepStrays();
        // Then everything else a crash can leave: event mobs and bosses are spawned non-despawning
        // on purpose, so a restart mid-event is the one thing their own cleanup cannot cover.
        // Loaded chunks now; the listener gets the others as they come in.
        strays.sweepLoaded();

        if (schedule.preEvent()) {
            getLogger().info("PRE-EVENT: opens " + clock().formatted(clock().start())
                    + ". Holding the border at tier 0.");
            border.applyPreEventBorder();
            return;
        }
        if (schedule.finished()) {
            getLogger().info("CLOSED: the event window ended "
                    + clock().formatted(clock().end()) + ". Event systems will not run.");
            return;
        }
        getLogger().info("LIVE: fast-forwarding to p=" + clock().progressLabel()
                + " (" + schedule.phase() + ") without replaying announcements.");
        gates.fastForward();
        // The portal decision is made once and then remembered, so on most boots this only checks
        // the portal is still usable - see PortalDecision.
        portal.decideIfNeeded();
    }

    /**
     * The upkeep tick: the cheap periodic checks that do not deserve a task each.
     */
    private void startUpkeep() {
        long ticks = Math.max(40L, configs.main().getLong("upkeep_ticks", 100L));
        upkeepTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!schedule.live()) {
                return;
            }
            challengeListener.pollStateTriggers();
            portal.syncFrameGoal();
            // The hub is load-bearing: the post is how every tier is filled and the platform is
            // what it stands on. Protection covers players, so this covers everything else -
            // staff, explosions, and the plugin's own world events.
            contributionPost.ensureIntact();
            int repaired = hubBuilding.repairPlatform();
            if (repaired > 0) {
                getLogger().info("Hub platform repaired: " + repaired + " block(s).");
            }
            contributions.saveIfDirty();
            challenges.saveIfDirty();
            villages.saveIfDirty();
        }, ticks, ticks);
    }

    /**
     * Turns off vanilla spawn protection, because the hub is world spawn.
     *
     * <p>{@link HubBuilding} sets the hub as the world spawn point so players arrive there. Vanilla
     * then applies spawn protection around that point - a radius of 16 by default, which is a
     * 33x33 square. The starting border is sixteen blocks <em>across</em>. So the protected area
     * does not merely overlap the playable area, it swallows it whole and spills out past the ring
     * on every side.
     *
     * <p>For anyone without operator status that means: no mining, no placing, and no opening the
     * contribution barrel. Which is to say no tier 1, no border expansion, no event - while staff
     * testing it see nothing wrong at all, because ops are exempt. It presents as "the plugin is
     * broken for everyone but you".
     *
     * <p>The plugin caused this by moving world spawn, so the plugin clears it. Note that this
     * writes {@code settings.spawn-radius} to {@code bukkit.yml} and does not put it back when the
     * plugin is removed, which is why it is said loudly and can be turned off.
     */
    private void clearSpawnProtection() {
        int radius = getServer().getSpawnRadius();
        if (radius <= 0) {
            return;
        }
        if (!configs.main().getBoolean("disable_spawn_protection", true)) {
            getLogger().severe("Vanilla spawn protection is " + radius + " blocks and"
                    + " disable_spawn_protection is off. The hub is world spawn, so NO PLAYER"
                    + " without operator status can mine, build or use the contribution barrel"
                    + " anywhere near it. The event cannot be played. This is your choice; nothing"
                    + " has been changed.");
            return;
        }
        getServer().setSpawnRadius(0);
        getLogger().warning("Vanilla spawn protection was " + radius + " blocks around world"
                + " spawn, which is the hub - that blocks every non-op from mining, building or"
                + " using the contribution barrel inside the starting border. Set to 0. This"
                + " writes settings.spawn-radius in bukkit.yml and is NOT restored when ChunkBound"
                + " is removed; set it back by hand if you uninstall. Turn this off with"
                + " disable_spawn_protection: false.");
    }

    // ------------------------------------------------------------ fresh start

    /**
     * Whether this is the first boot of a new event.
     *
     * <p>A marker in {@code state.yml} rather than a setting in {@code config.yml}: staff edit and
     * replace config files, and re-running the fresh-start path mid-event would shrink the border
     * back to one chunk.
     */
    private boolean isFreshStart() {
        return !stateStore.getBoolean("event.started", false);
    }

    private void markStarted() {
        stateStore.set("event.started", true);
        stateStore.set("event.started_at", System.currentTimeMillis());
        stateStore.save();
    }

    /** Staff reset: clears the marker so the next enable places the hub and starting border again. */
    public void clearStartedMarker() {
        stateStore.set("event.started", false);
        stateStore.save();
    }

    private void logStartupReport() {
        getLogger().info("---------------- ChunkBound ----------------");
        getLogger().info(configs.summary());
        getLogger().info("Schedule: " + clock().formatted(clock().start())
                + " -> " + clock().formatted(clock().end())
                + (clock().scheduleValid() ? "" : "  [INVALID - MADE UP]"));
        getLogger().info("Phase: " + schedule.phase() + " (p=" + clock().progressLabel()
                + "), next: " + schedule.nextBoundary());
        getLogger().info("Border: " + Math.round(border.currentDiameter())
                + ", tiers opened " + gates.openedTierCount() + "/" + ladder.size());
        getLogger().info("Dimensions reached: " + dimensions.describe());
        getLogger().info("End route: " + portal.describe());
        getLogger().info("Villages: " + villages.villages().size() + " adopted, "
                + villages.questCount() + " quest(s).");
        getLogger().info("-------------------------------------------");
    }

    // ------------------------------------------------------------- accessors

    public ConfigManager configs() {
        return configs;
    }

    public MessageService messages() {
        return messages;
    }

    public EventSchedule schedule() {
        return schedule;
    }

    public EventClock clock() {
        return schedule.clock();
    }

    public PopulationWindow population() {
        return population;
    }

    public ProgressBars bars() {
        return bars;
    }

    public PointsManager points() {
        return points;
    }

    public TierLadder ladder() {
        return ladder;
    }

    public DimensionState dimensions() {
        return dimensions;
    }

    public ContributionManager contributions() {
        return contributions;
    }

    public ContributionPost contributionPost() {
        return contributionPost;
    }

    public BorderManager border() {
        return border;
    }

    public GateManager gates() {
        return gates;
    }

    public ChallengeManager challenges() {
        return challenges;
    }

    public BossManager bosses() {
        return bosses;
    }

    public CrateManager crates() {
        return crates;
    }

    public BorderShard shards() {
        return shards;
    }

    public Gadgets gadgets() {
        return gadgets;
    }

    public ShopService shop() {
        return shop;
    }

    public WorldEventManager worldEvents() {
        return worldEvents;
    }

    public DisplayManager display() {
        return display;
    }

    public EndgameManager endgame() {
        return endgame;
    }

    public StructureGuarantee structures() {
        return structures;
    }

    public HubBuilding hubBuilding() {
        return hubBuilding;
    }

    public PortalDecision portal() {
        return portal;
    }

    public VillageManager villages() {
        return villages;
    }

    public StartingKit startingKit() {
        return startingKit;
    }

    /** The configured Overworld, or null (with a severe log line) when it is not loaded. */
    public World overworld() {
        String name = configs.main().getString("worlds.overworld", "world");
        World world = Bukkit.getWorld(name);
        if (world == null) {
            getLogger().severe("Configured overworld '" + name + "' does not exist.");
        }
        return world;
    }

    public NetherPortals netherPortals() {
        return netherPortals;
    }

    /** The hub, or world spawn before one is placed. Null only when the Overworld is missing. */
    public Location hubLocation() {
        return hubBuilding == null ? null : hubBuilding.location();
    }

    /** Reloads config and everything derived from it. Does not touch persisted state. */
    public void reloadEverything() {
        configs.loadAll();
        messages.reload();
        schedule.reload();
        ladder.reload();
        challenges.reload();
        bosses.reload();
        crates.reload();
        shop.reload();
        // Clears a stuck event, which is what the admin guide tells staff to reload for.
        worldEvents.stopActive();
        worldEvents.reload();
        worldEvents.start();
        display.start();
        endgame.resetLatches();
        getLogger().info("ChunkBound reloaded. " + configs.summary());
    }
}
