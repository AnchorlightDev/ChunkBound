package dev.anchorlight.chunkbound.command;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.time.Durations;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.ServerGoal;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.Solo;
import dev.anchorlight.chunkbound.tier.GateState;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.display.Bars;
import dev.anchorlight.stonelib.message.MiniMessages;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The player-facing commands: {@code /points}, {@code /contribute}, {@code /shop}, {@code /crate}
 * and {@code /challenges}.
 *
 * <p>All five share one executor because they are all small and all need the sender to be a player.
 * Whether the event has to be live is up to each command: {@code /points} and {@code /challenges}
 * always answer.
 */
public final class PlayerCommands implements CommandExecutor, TabCompleter {

    private final ChunkBoundPlugin plugin;

    public PlayerCommands(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command is for players.");
            return true;
        }
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "points" -> points(player);
            case "contribute" -> contribute(player, args);
            case "shop" -> plugin.shop().open(player);
            case "crate" -> crate(player, args);
            case "challenges" -> challenges(player);
            default -> {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ points

    private void points(Player player) {
        plugin.messages().sendNamed(player, "points.balance",
                "points", plugin.points().balance(player.getUniqueId()),
                "deaths", plugin.points().deaths(player.getUniqueId()),
                "units", plugin.contributions().lifetimeOf(player.getUniqueId()));

        int rank = 1;
        for (var entry : plugin.points().sortedBalances()) {
            if (entry.getKey().equals(player.getUniqueId())) {
                break;
            }
            rank++;
        }
        plugin.messages().sendNamed(player, "points.rank", "rank", rank);
    }

    // -------------------------------------------------------------- contribute

    /**
     * {@code /contribute}, by argument:
     * <ul>
     *   <li>nothing: lists what the tier still wants</li>
     *   <li>{@code all}: hands in everything useful in the inventory</li>
     *   <li>{@code hand}: hands in the held stack</li>
     *   <li>{@code shard}: hands in a held Border Shard</li>
     *   <li>{@code <material> [amount]}: hands in that material, or all of it with no amount</li>
     * </ul>
     */
    private void contribute(Player player, String[] args) {
        if (!plugin.schedule().live()) {
            plugin.messages().sendNamed(player, "contribute.not_live");
            return;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("shard")) {
            plugin.contributionPost().handInShard(player);
            return;
        }
        if (!plugin.contributions().active()) {
            plugin.messages().sendNamed(player, "contribute.no_active_tier");
            showGateState(player);
            return;
        }
        if (args.length == 0) {
            showWanted(player);
            return;
        }
        if (args[0].equalsIgnoreCase("all")) {
            plugin.contributionPost().handInEverything(player);
            return;
        }
        if (args[0].equalsIgnoreCase("hand")) {
            var held = player.getInventory().getItemInMainHand();
            if (held.getType() == Material.AIR) {
                plugin.messages().sendNamed(player, "contribute.empty_hand");
                return;
            }
            plugin.contributionPost().handIn(player, held.getType(), held.getAmount());
            return;
        }
        Material material = Material.matchMaterial(args[0]);
        if (material == null) {
            plugin.messages().sendNamed(player, "contribute.unknown_item", "item", args[0]);
            return;
        }
        int amount = Integer.MAX_VALUE;
        if (args.length > 1) {
            try {
                amount = Integer.parseInt(args[1]);
            } catch (NumberFormatException ex) {
                plugin.messages().sendNamed(player, "contribute.bad_amount", "amount", args[1]);
                return;
            }
        }
        plugin.contributionPost().handIn(player, material, amount);
    }

    private void showWanted(Player player) {
        Tier tier = plugin.ladder().at(plugin.contributions().activeTierIndex());
        int banked = plugin.contributions().banked();
        int required = plugin.contributions().required();

        plugin.messages().sendNamed(player, "contribute.header",
                "tier", tier == null ? "?" : tier.name(),
                "progress", banked, "target", required,
                "percent", Bars.percent(banked, required),
                "bar", Bars.progress(banked, required, 20));
        for (String line : plugin.contributionPost().wantedLines()) {
            player.sendMessage(MiniMessages.parse(line));
        }
        var post = plugin.contributionPost().post();
        if (post != null) {
            plugin.messages().sendNamed(player, "contribute.post_hint",
                    "x", post.getBlockX(), "y", post.getBlockY(), "z", post.getBlockZ());
        }
        plugin.messages().sendNamed(player, "contribute.usage_hint");
    }

    /** When no tier is filling, say what the server is actually waiting for. */
    private void showGateState(Player player) {
        int index = plugin.gates().currentTierIndex();
        Tier tier = plugin.ladder().at(index);
        if (tier == null) {
            plugin.messages().sendNamed(player, "contribute.ladder_finished");
            return;
        }
        GateState state = plugin.gates().state(index);
        plugin.messages().sendNamed(player, "contribute.stage_two_running",
                "tier", tier.name(),
                "state", state.description(),
                "reference", plugin.gates().stageTwoName(index));
    }

    // ------------------------------------------------------------------- crate

    private void crate(Player player, String[] args) {
        if (args.length == 0) {
            plugin.messages().sendNamed(player, "crate.header",
                    "balance", plugin.points().balance(player.getUniqueId()));
            for (var tier : plugin.crates().tiers()) {
                plugin.messages().sendNamed(player, "crate.list_line",
                        "tier", tier.id(), "name", tier.displayName(), "cost", tier.cost());
            }
            return;
        }
        if (!plugin.schedule().live()) {
            plugin.messages().sendNamed(player, "shop.not_live");
            return;
        }
        plugin.crates().purchaseAndOpen(player, args[0]);
    }

    // -------------------------------------------------------------- challenges

    private void challenges(Player player) {
        plugin.messages().sendNamed(player, "challenge.header");

        for (ServerGoal goal : plugin.challenges().serverGoals()) {
            int progress = plugin.challenges().progress(goal.id());
            int target = plugin.challenges().effectiveTarget(goal);
            plugin.messages().sendNamed(player,
                    plugin.challenges().isGoalComplete(goal.id())
                            ? "challenge.goal_line_done" : "challenge.goal_line",
                    "name", goal.name(), "description", goal.description(),
                    "progress", progress, "target", target,
                    "bar", Bars.progress(progress, target, 10));
        }
        for (Solo solo : plugin.challenges().soloChallenges()) {
            plugin.messages().sendNamed(player,
                    plugin.challenges().hasCompletedSolo(player.getUniqueId(), solo.id())
                            ? "challenge.solo_line_done" : "challenge.solo_line",
                    "name", solo.name(), "description", solo.description(),
                    "points", solo.points());
        }
        for (var running : plugin.challenges().active()) {
            plugin.messages().sendNamed(player, "challenge.timed_line",
                    "name", running.definition().name(),
                    "seconds", Durations.full(running.secondsRemaining()));
        }
    }

    // ------------------------------------------------------------ tab complete

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias,
                                      String[] args) {
        if (!command.getName().equalsIgnoreCase("contribute")
                && !command.getName().equalsIgnoreCase("crate")) {
            return List.of();
        }
        if (command.getName().equalsIgnoreCase("crate")) {
            return args.length == 1
                    ? plugin.crates().tiers().stream().map(t -> t.id()).toList() : List.of();
        }
        if (args.length == 1) {
            List<String> out = new ArrayList<>(List.of("all", "hand", "shard"));
            // Only the materials this tier actually wants - the full material list would be
            // useless here, and the wanted list is short by construction.
            for (Material material : plugin.contributions().lockedRequirement().materials()) {
                out.add(material.name());
            }
            return out;
        }
        return List.of();
    }
}
