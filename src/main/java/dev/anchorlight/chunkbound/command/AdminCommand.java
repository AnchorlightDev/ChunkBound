package dev.anchorlight.chunkbound.command;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.command.CommandRouter;
import dev.anchorlight.stonelib.command.SubCommand;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /chunkbound} - the staff command.
 *
 * <p>Dispatch, permissions and tab completion are StoneLib's {@link CommandRouter}; this only
 * registers the sub-commands.
 */
public final class AdminCommand implements CommandExecutor, TabCompleter {

    private final ChunkBoundPlugin plugin;
    private final CommandRouter router;

    public AdminCommand(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.router = new CommandRouter(plugin, "chunkbound");
        register();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return router.dispatch(sender, args);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias,
                                      String[] args) {
        return router.tabComplete(sender, args);
    }

    private void register() {
        router.register(new Status());
        router.register(new Schedule());
        router.register(new TierCommand());
        router.register(new Portal());
        router.register(new Shard());
        router.register(new Post());
        router.register(new Boss());
        router.register(new Event());
        router.register(new Points());
        router.register(new Villages());
        router.register(new BorderCommand());
        router.register(new Reload());
        router.register(new Reset());
    }

    private void send(CommandSender sender, String line) {
        sender.sendMessage(dev.anchorlight.stonelib.message.MiniMessages.parse(line));
    }

    // ------------------------------------------------------------------ status

    private final class Status implements SubCommand {

        @Override
        public String getName() {
            return "status";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getDescription() {
            return "Everything at a glance.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            send(sender, "<gold>--- ChunkBound ---");
            send(sender, "<gray>Phase: <white>" + plugin.schedule().phase()
                    + " <gray>p=<white>" + plugin.clock().progressLabel()
                    + (plugin.clock().simulating() ? " <red>(SIMULATED)" : ""));
            send(sender, "<gray>Time left: <white>" + plugin.schedule().remainingShort());
            send(sender, "<gray>Border: <white>" + Math.round(plugin.border().currentDiameter())
                    + (plugin.border().expanding()
                    ? " <gray>-> <white>" + Math.round(plugin.border().animatingTo()) : "")
                    + (plugin.border().collapsing() ? " <red>(collapsing)" : ""));
            send(sender, "<gray>Tiers opened: <white>" + plugin.gates().openedTierCount()
                    + "/" + plugin.ladder().size());
            send(sender, "<gray>Dimensions: <white>" + plugin.dimensions().describe());
            send(sender, "<gray>End route: <white>" + plugin.portal().describe());
            send(sender, "<gray>Population reference: <white>" + plugin.population().peak());
            send(sender, "<gold>--- Tiers ---");
            for (String line : plugin.gates().describeTiers()) {
                send(sender, "<gray>" + line);
            }
        }
    }

    // ---------------------------------------------------------------- schedule

    private final class Schedule implements SubCommand {

        @Override
        public String getName() {
            return "schedule";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound schedule [simulate <0.0-1.0>|clear]";
        }

        @Override
        public String getDescription() {
            return "Show the event window, or force progress for testing.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            if (args.length == 0) {
                show(sender);
                return;
            }
            String action = args[0].toLowerCase(Locale.ROOT);
            if (action.equals("clear")) {
                plugin.schedule().simulate(null);
                plugin.endgame().resetLatches();
                send(sender, "<green>Simulation cleared - back on the real clock.");
                return;
            }
            if (!action.equals("simulate") || args.length < 2) {
                send(sender, "<red>Usage: " + getUsage());
                return;
            }
            double fraction;
            try {
                fraction = Double.parseDouble(args[1]);
            } catch (NumberFormatException ex) {
                send(sender, "<red>'" + args[1] + "' is not a number between 0.0 and 1.0.");
                return;
            }
            plugin.schedule().simulate(fraction);
            // Latches have to be reset or a rewind will not re-fire the boundaries it passes.
            plugin.endgame().resetLatches();
            send(sender, "<yellow>Progress forced to <white>" + plugin.clock().progressLabel()
                    + " <yellow>- phase is now <white>" + plugin.schedule().phase()
                    + "<yellow>. Session only; not persisted.");
            show(sender);
        }

        private void show(CommandSender sender) {
            send(sender, "<gold>--- Schedule ---");
            send(sender, "<gray>Start: <white>" + plugin.clock().formatted(plugin.clock().start()));
            send(sender, "<gray>End:   <white>" + plugin.clock().formatted(plugin.clock().end()));
            send(sender, "<gray>Length: <white>" + plugin.clock().duration().toHours() + "h"
                    + " <gray>day <white>" + plugin.clock().day()
                    + "<gray>/<white>" + plugin.clock().totalDays());
            send(sender, "<gray>Phase: <white>" + plugin.schedule().phase()
                    + " <gray>(" + plugin.schedule().phase().description() + ")");
            send(sender, "<gray>Next: <white>" + plugin.schedule().nextBoundary());
            send(sender, "<gray>Interval scale: <white>x"
                    + String.format(Locale.ROOT, "%.2f", plugin.schedule().intervalScale()));
            if (!plugin.clock().scheduleValid()) {
                send(sender, "<red>THE WINDOW IS INVALID - it was made up because config could "
                        + "not be read. Every boundary derived from it is wrong.");
            }
            if (plugin.clock().simulating()) {
                send(sender, "<red>SIMULATION ACTIVE at p=" + plugin.clock().progressLabel());
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            if (args.length == 1) {
                return List.of("simulate", "clear");
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("simulate")) {
                return List.of("0.0", "0.25", "0.333", "0.5", "0.833", "0.95", "1.0");
            }
            return List.of();
        }
    }

    // -------------------------------------------------------------------- tier

    private final class TierCommand implements SubCommand {

        @Override
        public String getName() {
            return "tier";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound tier <list|force <index>|fill|info>";
        }

        @Override
        public String getDescription() {
            return "Inspect and drive the tier ladder.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            if (args.length == 0 || args[0].equalsIgnoreCase("list")) {
                for (String line : plugin.gates().describeTiers()) {
                    send(sender, "<gray>" + line);
                }
                return;
            }
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "force" -> {
                    if (args.length < 2) {
                        send(sender, "<red>Usage: /chunkbound tier force <index>");
                        return;
                    }
                    int index;
                    try {
                        index = Integer.parseInt(args[1]);
                    } catch (NumberFormatException ex) {
                        send(sender, "<red>'" + args[1] + "' is not a tier index.");
                        return;
                    }
                    send(sender, plugin.gates().forceOpen(index)
                            ? "<yellow>Tier " + index + " forced open. Players see it as earned."
                            : "<red>No such tier.");
                }
                case "fill" -> {
                    if (!plugin.contributions().active()) {
                        send(sender, "<red>No tier is taking contributions right now.");
                        return;
                    }
                    // Fills stage one exactly as players would, so stage two fires normally.
                    for (var need : new ArrayList<>(plugin.contributions().lockedRequirement().needs())) {
                        int outstanding = plugin.contributions().outstanding(need.material());
                        if (outstanding > 0) {
                            plugin.contributions().contribute(null, need.material(), outstanding);
                        }
                    }
                    plugin.gates().onStageOneComplete();
                    send(sender, "<yellow>Stage one filled - stage two should now fire.");
                }
                case "info" -> {
                    Tier tier = plugin.ladder().at(plugin.gates().currentTierIndex());
                    if (tier == null) {
                        send(sender, "<gray>The ladder is finished.");
                        return;
                    }
                    send(sender, "<gold>Tier <white>" + tier.id() + " <gray>d=<white>"
                            + Math.round(tier.diameter()));
                    send(sender, "<gray>Stage two: <white>" + tier.stageTwo()
                            + " (" + tier.stageTwoReference() + ")");
                    send(sender, "<gray>State: <white>"
                            + plugin.gates().state(tier.index()).description());
                    send(sender, "<gray>Banked: <white>" + plugin.contributions().banked()
                            + "/" + plugin.contributions().required());
                    for (String line : plugin.contributionPost().wantedLines()) {
                        send(sender, line);
                    }
                }
                default -> send(sender, "<red>Usage: " + getUsage());
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            if (args.length == 1) {
                return List.of("list", "force", "fill", "info");
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("force")) {
                List<String> out = new ArrayList<>();
                for (int i = 0; i < plugin.ladder().size(); i++) {
                    out.add(String.valueOf(i));
                }
                return out;
            }
            return List.of();
        }
    }

    // ------------------------------------------------------------------ portal

    private final class Portal implements SubCommand {

        @Override
        public String getName() {
            return "portal";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound portal <info|decide|place|reset>";
        }

        @Override
        public String getDescription() {
            return "The End route: stronghold or placed room.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            String action = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
            switch (action) {
                case "info" -> {
                    send(sender, "<gray>End route: <white>" + plugin.portal().describe());
                    plugin.portal().validateAndLog();
                    send(sender, "<gray>Details written to the console.");
                }
                case "decide" -> {
                    send(sender, "<yellow>Deciding the End route - a stronghold search can take "
                            + "several seconds and will hang the server while it runs.");
                    plugin.portal().decideIfNeeded();
                    send(sender, "<green>Route: <white>" + plugin.portal().describe());
                }
                case "place" -> send(sender, plugin.portal().placeNow()
                        ? "<green>Portal room rebuilt at the decided coordinate."
                        : "<red>Nothing to place - the route is a real stronghold, or undecided.");
                case "reset" -> {
                    plugin.portal().reset();
                    send(sender, "<yellow>Portal decision cleared. The next decide will search "
                            + "again - this is how a second room gets placed, so be sure.");
                }
                default -> send(sender, "<red>Usage: " + getUsage());
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            return args.length == 1 ? List.of("info", "decide", "place", "reset") : List.of();
        }
    }

    // ------------------------------------------------------------------- shard

    private final class Shard implements SubCommand {

        @Override
        public String getName() {
            return "shard";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound shard <give [player]|valve>";
        }

        @Override
        public String getDescription() {
            return "Border Shards and the anti-deadlock valve.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            String action = args.length == 0 ? "valve" : args[0].toLowerCase(Locale.ROOT);
            if (action.equals("give")) {
                Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1])
                        : (sender instanceof Player player ? player : null);
                if (target == null) {
                    send(sender, "<red>No such player.");
                    return;
                }
                dev.anchorlight.chunkbound.crate.CrateManager.give(target, plugin.shards().item());
                send(sender, "<green>Gave a Border Shard to " + target.getName() + ".");
                return;
            }
            send(sender, "<gray>Gate state: <white>" + plugin.gates().stageTwoState());
            send(sender, "<gray>Shard price: <white>" + plugin.shards().price());
            send(sender, "<gray>Valve tripped: <white>" + plugin.gates().shardValveTripped());
            send(sender, "<gray>Waiting: <white>"
                    + dev.anchorlight.stonelib.time.Durations.full(plugin.gates().shardWait()));
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            if (args.length == 1) {
                return List.of("give", "valve");
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
                return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
            }
            return List.of();
        }
    }

    // -------------------------------------------------------------------- post

    private final class Post implements SubCommand {

        /** How far away, in blocks, a staff member can be from the block they are looking at. */
        private static final int LOOK_DISTANCE = 6;

        @Override
        public String getName() {
            return "post";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound post <set|info|clear>";
        }

        @Override
        public String getDescription() {
            return "The contribution post.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            String action = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
            switch (action) {
                case "set" -> {
                    if (!(sender instanceof Player player)) {
                        send(sender, "<red>Only a player can set the post - stand on the block.");
                        return;
                    }
                    var block = player.getTargetBlockExact(LOOK_DISTANCE);
                    if (block == null) {
                        send(sender, "<red>Look at the block you want to use as the post.");
                        return;
                    }
                    plugin.contributionPost().setPost(block.getLocation());
                    send(sender, "<green>Contribution post set to " + block.getType()
                            + " at " + block.getX() + ", " + block.getY() + ", " + block.getZ() + ".");
                }
                case "clear" -> {
                    plugin.contributionPost().setPost(null);
                    send(sender, "<yellow>Contribution post cleared. /contribute still works.");
                }
                default -> {
                    var post = plugin.contributionPost().post();
                    send(sender, post == null ? "<gray>No contribution post set."
                            : "<gray>Post at <white>" + post.getWorld().getName() + " "
                            + post.getBlockX() + ", " + post.getBlockY() + ", " + post.getBlockZ());
                }
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            return args.length == 1 ? List.of("set", "info", "clear") : List.of();
        }
    }

    // -------------------------------------------------------------------- boss

    private final class Boss implements SubCommand {

        @Override
        public String getName() {
            return "boss";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound boss <list|spawn <id>|kill>";
        }

        @Override
        public String getDescription() {
            return "Spawn or clear bosses.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            String action = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
            switch (action) {
                case "spawn" -> {
                    if (args.length < 2 || !(sender instanceof Player player)) {
                        send(sender, "<red>Usage: /chunkbound boss spawn <id> (as a player)");
                        return;
                    }
                    send(sender, plugin.bosses().spawn(args[1], player.getLocation()) != null
                            ? "<green>Spawned " + args[1] + "."
                            : "<red>Could not spawn " + args[1] + " - see console.");
                }
                case "kill" -> send(sender, plugin.bosses().killActive()
                        ? "<yellow>Killed the active boss."
                        : "<gray>No boss is out.");
                default -> send(sender, "<gray>Bosses: <white>"
                        + String.join(", ", plugin.bosses().bossIds()));
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            if (args.length == 1) {
                return List.of("list", "spawn", "kill");
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("spawn")) {
                return plugin.bosses().bossIds();
            }
            return List.of();
        }
    }

    // ------------------------------------------------------------------- event

    private final class Event implements SubCommand {

        @Override
        public String getName() {
            return "event";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound event <list|trigger <id>>";
        }

        @Override
        public String getDescription() {
            return "Fire a world event.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            if (args.length >= 2 && args[0].equalsIgnoreCase("trigger")) {
                send(sender, plugin.worldEvents().trigger(args[1], sender.getName())
                        ? "<green>Fired " + args[1] + "."
                        : "<red>Could not fire " + args[1] + " - see console.");
                return;
            }
            send(sender, "<gray>Events: <white>"
                    + String.join(", ", plugin.worldEvents().eventIds()));
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            if (args.length == 1) {
                return List.of("list", "trigger");
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("trigger")) {
                return plugin.worldEvents().eventIds();
            }
            return List.of();
        }
    }

    // ------------------------------------------------------------------ points

    private final class Points implements SubCommand {

        @Override
        public String getName() {
            return "points";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound points <give|set> <player> <amount>";
        }

        @Override
        public String getDescription() {
            return "Adjust a balance.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            if (args.length < 3) {
                send(sender, "<red>Usage: " + getUsage());
                return;
            }
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                send(sender, "<red>No such player online.");
                return;
            }
            int amount;
            try {
                amount = Integer.parseInt(args[2]);
            } catch (NumberFormatException ex) {
                send(sender, "<red>'" + args[2] + "' is not a number.");
                return;
            }
            if (args[0].equalsIgnoreCase("set")) {
                plugin.points().set(target.getUniqueId(), amount);
            } else {
                plugin.points().add(target.getUniqueId(), amount);
            }
            send(sender, "<green>" + target.getName() + " now has "
                    + plugin.points().balance(target.getUniqueId()) + " points.");
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            if (args.length == 1) {
                return List.of("give", "set");
            }
            if (args.length == 2) {
                return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
            }
            return List.of();
        }
    }

    // ---------------------------------------------------------------- villages

    private final class Villages implements SubCommand {

        @Override
        public String getName() {
            return "villages";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound villages [discover|adopt]";
        }

        @Override
        public String getDescription() {
            return "Adopted villages and their quests.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            String action = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
            switch (action) {
                case "discover" -> {
                    send(sender, "<yellow>Searching inside the border - a structure lookup can "
                            + "take a moment and may generate chunks.");
                    int found = plugin.villages().discoverInsideBorder();
                    send(sender, found > 0
                            ? "<green>Adopted " + found + " new village(s)."
                            : "<gray>Nothing new inside the border.");
                }
                case "adopt" -> {
                    if (!(sender instanceof Player player)) {
                        send(sender, "<red>Stand where you want the village adopted.");
                        return;
                    }
                    var village = plugin.villages().adopt(player.getLocation());
                    send(sender, village == null
                            ? "<red>Not adopted - one is already registered nearby."
                            : "<green>Adopted <white>" + village.name() + "</white>.");
                }
                default -> {
                    var all = plugin.villages().villages();
                    if (all.isEmpty()) {
                        send(sender, "<gray>No villages adopted yet. They are found when a tier "
                                + "opens, or with <white>/chunkbound villages discover</white>.");
                        return;
                    }
                    send(sender, "<gold>--- Villages (" + all.size() + ") ---");
                    for (var village : all) {
                        var open = plugin.villages().openQuest(village);
                        send(sender, "<gray>" + village.name() + " <dark_gray>at "
                                + village.centre().getBlockX() + ", " + village.centre().getBlockZ()
                                + (village.hasQuestgiver() ? " giver=" + village.questgiverName()
                                        : " <red>no giver yet</red>")
                                + " <dark_gray>" + (open == null ? "all quests done"
                                        : open.type() + " open"));
                    }
                }
            }
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            return args.length == 1 ? List.of("list", "discover", "adopt") : List.of();
        }
    }

    // ------------------------------------------------------------------ border

    /**
     * The border, on its own.
     *
     * <p>This lets staff repair a border that is the wrong size mid-event. The only other way is
     * {@code /chunkbound reset confirm}, which also wipes points, contributions, the shop and the
     * ladder.
     */
    private final class BorderCommand implements SubCommand {

        /** The widest border vanilla allows. */
        private static final double MAX_DIAMETER = 59_999_968;

        @Override
        public String getName() {
            return "border";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getUsage() {
            return "/chunkbound border <info|reapply|set <diameter> [seconds]>";
        }

        @Override
        public String getDescription() {
            return "Inspect, repair or override the world border.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            String action = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
            switch (action) {
                case "info" -> info(sender);
                case "reapply" -> {
                    plugin.gates().reapplyBorder();
                    send(sender, "<green>Border re-applied from the opened tiers.");
                    info(sender);
                }
                case "set" -> set(sender, args);
                default -> send(sender, "<red>Usage: " + getUsage());
            }
        }

        private void info(CommandSender sender) {
            String world = plugin.configs().main().getString("worlds.overworld", "world");
            boolean loaded = Bukkit.getWorld(world) != null;
            send(sender, "<gray>World: <white>" + world
                    + (loaded ? "" : " <red>(NOT LOADED - the border cannot be set)"));
            send(sender, "<gray>Diameter: <white>" + Math.round(plugin.border().currentDiameter())
                    + (plugin.border().expanding()
                    ? " <gray>-> <white>" + Math.round(plugin.border().animatingTo()) : "")
                    + (plugin.border().collapsing() ? " <red>(collapsing)" : ""));
            send(sender, "<gray>Tiers opened: <white>" + plugin.gates().openedTierCount()
                    + "/" + plugin.ladder().size());
        }

        private void set(CommandSender sender, String[] args) {
            if (args.length < 2) {
                send(sender, "<red>Usage: /chunkbound border set <diameter> [seconds]");
                return;
            }
            double diameter;
            int seconds = 0;
            try {
                diameter = Double.parseDouble(args[1]);
                if (args.length > 2) {
                    seconds = Integer.parseInt(args[2]);
                }
            } catch (NumberFormatException ex) {
                send(sender, "<red>Not a number.");
                return;
            }
            // parseDouble accepts "NaN" and "Infinity", which the border does not.
            if (!Double.isFinite(diameter) || diameter < 1 || diameter > MAX_DIAMETER) {
                send(sender, "<red>The diameter must be between 1 and " + (long) MAX_DIAMETER + ".");
                return;
            }
            plugin.border().manualSet(diameter, seconds);
            plugin.getLogger().warning("STAFF OVERRIDE: border set to " + diameter + " over "
                    + seconds + "s by " + sender.getName()
                    + ". The ladder will still move it on the next tier.");
            send(sender, "<yellow>Border set to <white>" + Math.round(diameter)
                    + "<yellow>. The ladder still owns it from the next tier on.");
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            return args.length == 1 ? List.of("info", "reapply", "set") : List.of();
        }
    }

    // ------------------------------------------------------------------ reload

    private final class Reload implements SubCommand {

        @Override
        public String getName() {
            return "reload";
        }

        @Override
        public String getPermission() {
            return "chunkbound.admin";
        }

        @Override
        public String getDescription() {
            return "Reload config. Does not touch persisted state.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            plugin.reloadEverything();
            send(sender, "<green>Reloaded. Note this also clears any schedule simulation.");
        }
    }

    // ------------------------------------------------------------------- reset

    private final class Reset implements SubCommand {

        @Override
        public String getName() {
            return "reset";
        }

        @Override
        public String getPermission() {
            return "chunkbound.reset";
        }

        @Override
        public String getUsage() {
            return "/chunkbound reset confirm";
        }

        @Override
        public String getDescription() {
            return "Wipe all event state. Destructive.";
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            if (args.length == 0 || !args[0].equalsIgnoreCase("confirm")) {
                send(sender, "<red>This wipes points, contributions, gate state, shop stock and "
                        + "the portal decision, and restarts the ladder from tier 0.");
                send(sender, "<red>Run <white>/chunkbound reset confirm<red> if you mean it.");
                return;
            }
            // Whatever is running goes first, so nothing from the old event reports into the new one.
            plugin.worldEvents().stopActive();
            plugin.bosses().shutdown();
            plugin.points().reset();
            plugin.challenges().reset();
            plugin.contributions().reset();
            plugin.shop().reset();
            plugin.dimensions().reset();
            plugin.portal().reset();
            plugin.netherPortals().reset();
            plugin.hubBuilding().reset();
            plugin.villages().reset();
            plugin.startingKit().reset();
            plugin.gates().reset();
            plugin.clearStartedMarker();
            plugin.border().applyStartingBorder();
            plugin.endgame().resetLatches();

            plugin.getLogger().warning("STAFF RESET by " + sender.getName()
                    + " - all event state wiped.");
            send(sender, "<yellow>Everything reset. Restart the server to rebuild the hub.");
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String[] args) {
            return args.length == 1 ? List.of("confirm") : List.of();
        }
    }
}
