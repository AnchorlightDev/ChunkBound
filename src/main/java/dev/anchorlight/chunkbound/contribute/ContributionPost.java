package dev.anchorlight.chunkbound.contribute;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.tier.Requirement;
import dev.anchorlight.stonelib.display.Bars;
import dev.anchorlight.stonelib.message.Sprites;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.yaml.YamlStore;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Hand-ins, and the feedback that makes one feel like it landed.
 *
 * <p>Split out from {@link ContributionManager} on purpose: the manager owns the ledger and the
 * arithmetic, this owns the player-facing half - what gets said, what gets played, and where the
 * post is. The manager never touches an inventory or sends a message, so it stays testable and can
 * equally be driven by a command or a staff override.
 */
public final class ContributionPost {

    private static final String KEY_POST = "contribution_post";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;

    private Location post;

    public ContributionPost(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    // ------------------------------------------------------------- the post

    public void load() {
        String raw = store.getString(KEY_POST, null);
        post = parse(raw);
        if (post != null) {
            plugin.getLogger().info("Contribution post at " + describe(post) + ".");
        } else {
            plugin.getLogger().info("No contribution post set. Players can still use /contribute; "
                    + "stand on a block and run /chunkbound post set to place one.");
        }
    }

    /** Sets the post to a block, persisting it. */
    public void setPost(Location location) {
        post = location == null ? null : location.getBlock().getLocation();
        store.set(KEY_POST, post == null ? null : serialise(post));
        store.save();
    }

    public Location post() {
        return post == null ? null : post.clone();
    }

    /**
     * Puts the post block back if it is gone.
     *
     * <p>The location survives in {@code state.yml} whether or not the block does, so a broken
     * barrel does not clear the post - it orphans it. Players then have a turn-in point that the
     * plugin still believes in and they cannot click, on the one mechanic the entire tier pipeline
     * runs through. Staff are allowed to break it, and that is fine as long as it comes back.
     *
     * @return true when something was replaced
     */
    public boolean ensureIntact() {
        if (post == null || post.getWorld() == null) {
            return false;
        }
        Material wanted = Material.matchMaterial(plugin.configs().main()
                .getString("hub.post_material", "BARREL"));
        if (wanted == null) {
            return false;
        }
        Block block = post.getBlock();
        if (block.getType() == wanted) {
            return false;
        }
        // Only replace air or something that has clearly taken its place. Refusing to overwrite a
        // chest somebody put there deliberately is worth the one case it misses.
        if (!block.getType().isAir() && block.getType() != Material.BARREL) {
            plugin.getLogger().warning("The contribution post at " + describe(post) + " is a "
                    + block.getType() + ", not a " + wanted + ". Left alone - move the post with"
                    + " /chunkbound post set if that is wrong.");
            return false;
        }
        block.setType(wanted, false);
        plugin.getLogger().info("Contribution post at " + describe(post) + " was missing - put"
                + " back.");
        return true;
    }

    public boolean isPost(Location location) {
        return post != null && location != null
                && post.getWorld() != null && post.getWorld().equals(location.getWorld())
                && post.getBlockX() == location.getBlockX()
                && post.getBlockY() == location.getBlockY()
                && post.getBlockZ() == location.getBlockZ();
    }

    private static String serialise(Location location) {
        return location.getWorld().getName() + "," + location.getBlockX() + ","
                + location.getBlockY() + "," + location.getBlockZ();
    }

    private Location parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split(",");
        if (parts.length != 4) {
            plugin.getLogger().warning("Malformed contribution post '" + raw + "' - ignored.");
            return null;
        }
        World world = Bukkit.getWorld(parts[0]);
        if (world == null) {
            plugin.getLogger().warning("Contribution post is in unknown world '" + parts[0] + "'.");
            return null;
        }
        try {
            return new Location(world, Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (NumberFormatException ex) {
            plugin.getLogger().warning("Malformed contribution post '" + raw + "' - ignored.");
            return null;
        }
    }

    private static String describe(Location location) {
        return location.getWorld().getName() + " " + location.getBlockX() + ", "
                + location.getBlockY() + ", " + location.getBlockZ();
    }

    // ------------------------------------------------------------- hand-ins

    /**
     * Hands in up to {@code amount} of one material.
     *
     * <p>Takes only what is still wanted and leaves the rest. Refusing a stack of 64 because only
     * 12 are needed is how a contribution system teaches people not to use it.
     */
    public void handIn(Player player, Material material, int amount) {
        if (!plugin.contributions().active()) {
            plugin.messages().sendNamed(player, "contribute.no_active_tier");
            return;
        }
        if (plugin.contributions().outstanding(material) <= 0) {
            plugin.messages().sendNamed(player, "contribute.not_wanted",
                    "item", Sprites.labelled(material), "wanted", wantedIcons());
            Sounds.toPlayer(player, plugin.configs().tiers()
                    .getString("contribute.rejected_sound", "block.note_block.bass"), 0.6f, 0.8f);
            return;
        }
        int held = ContributionManager.countHeld(player, material);
        int offered = Math.min(amount, held);
        if (offered <= 0) {
            // None held, or only renamed ones, which are never taken.
            plugin.messages().sendNamed(player, "contribute.nothing_useful",
                    "wanted", wantedIcons());
            return;
        }
        var result = plugin.contributions().contribute(player.getUniqueId(), material, offered);
        if (!result.acceptedAnything()) {
            return;
        }
        player.getInventory().removeItem(new org.bukkit.inventory.ItemStack(material, result.accepted()));
        payPoints(player, result.accepted());
        confirm(player, Map.of(material, result.accepted()));
        finishIfFull(result.filledTier());
    }

    /** Hands in everything useful the player is carrying. */
    public void handInEverything(Player player) {
        if (!plugin.contributions().active()) {
            plugin.messages().sendNamed(player, "contribute.no_active_tier");
            return;
        }
        Map<Material, Integer> taken = plugin.contributions().contributeFromInventory(player);
        if (taken.isEmpty()) {
            plugin.messages().sendNamed(player, "contribute.nothing_useful",
                    "wanted", wantedIcons());
            Sounds.toPlayer(player, plugin.configs().tiers()
                    .getString("contribute.rejected_sound", "block.note_block.bass"), 0.6f, 0.8f);
            return;
        }
        int total = taken.values().stream().mapToInt(Integer::intValue).sum();
        payPoints(player, total);
        confirm(player, taken);
        finishIfFull(plugin.contributions().full());
    }

    /**
     * Contributing pays a small amount per unit.
     *
     * <p>Decided yes, deliberately: the community bar is the headline, and a grind tier would
     * otherwise leave individual progression completely dead for as long as it takes to fill. Kept
     * small so that the bulk of the value still arrives with the tier payout, which is what keeps
     * it a shared effort rather than a private one.
     */
    private void payPoints(Player player, int units) {
        double perUnit = plugin.configs().tiers().getDouble("contribute.points_per_unit", 0.1);
        if (perUnit <= 0) {
            return;
        }
        int points = (int) Math.floor(units * perUnit);
        if (points > 0) {
            plugin.points().add(player.getUniqueId(), points);
        }
    }

    /**
     * Instant feedback: what was taken, and where the tier is now.
     *
     * <p>The border only moves on tier completion, so this is the only thing making a
     * contribution feel like it landed. It is worth being specific rather than saying "thanks".
     */
    private void confirm(Player player, Map<Material, Integer> taken) {
        Component items = Component.empty();
        boolean first = true;
        for (Map.Entry<Material, Integer> entry : taken.entrySet()) {
            if (!first) {
                items = items.append(Component.text(", "));
            }
            items = items.append(Component.text(entry.getValue() + "x "))
                    .append(Sprites.labelled(entry.getKey()));
            first = false;
        }

        int banked = plugin.contributions().banked();
        int required = plugin.contributions().required();

        plugin.messages().sendNamed(player, "contribute.accepted",
                "items", items,
                "progress", banked,
                "target", required,
                "percent", Bars.percent(banked, required),
                "bar", Bars.progress(banked, required, 20));

        Sounds.toPlayer(player, plugin.configs().tiers()
                .getString("contribute.accepted_sound", "entity.experience_orb.pickup"), 0.7f, 1.4f);
    }

    private void finishIfFull(boolean full) {
        if (full) {
            // Next tick, so the hand-in's own feedback lands before the tier-complete broadcast.
            Bukkit.getScheduler().runTask(plugin, () -> plugin.gates().onStageOneComplete());
        }
    }

    /**
     * Hands over a Border Shard.
     *
     * <p>Consumed only if the gate actually accepts it. A shard spent on a tier that was not
     * waiting for one would be the single worst bug in the item's life cycle, so the order is
     * check, accept, then consume - never consume first.
     */
    public void handInShard(Player player) {
        if (!plugin.shards().is(player.getInventory().getItemInMainHand())) {
            return;
        }
        if (plugin.gates().stageTwoState()
                != dev.anchorlight.chunkbound.tier.GateState.SHARD_AWAITED) {
            plugin.messages().sendNamed(player, "shard.not_wanted");
            Sounds.toPlayer(player, plugin.configs().tiers()
                    .getString("contribute.rejected_sound", "block.note_block.bass"), 0.6f, 0.8f);
            return;
        }
        if (!plugin.gates().onShardHandedIn(player)) {
            plugin.messages().sendNamed(player, "shard.not_wanted");
            return;
        }
        if (!plugin.shards().consumeOne(player)) {
            plugin.getLogger().warning("Accepted a Border Shard from " + player.getName()
                    + " but could not remove it from their inventory - they kept it. "
                    + "The tier still advanced.");
        }
        Sounds.toAll(plugin.configs().tiers()
                .getString("shard.used_sound", "block.beacon.power_select"), 1.0f, 1.0f);
    }

    /** A short list of what is still wanted, for the "that is not needed" message. */
    /**
     * The same summary as {@link #wantedSummary()}, with real inventory sprites in it.
     *
     * <p>"673x Cobblestone, 388x Oak Log, 169x Coal, 48x Iron Ingot" is four near-identical grey
     * words and four numbers; a player reads it one word at a time. With the icons in it the same
     * line is read at a glance, because the icon is the thing they are actually looking for in
     * their own inventory.
     *
     * <p>The plain-text version is kept rather than replaced: it is what the console and the
     * status command want, and a sprite in a log file is a mojibake.
     */
    public Component wantedIcons() {
        List<Requirement.Need> outstanding = plugin.contributions().outstandingNeeds();
        if (outstanding.isEmpty()) {
            return Component.text("nothing");
        }
        Component out = Component.empty();
        int shown = 0;
        for (Requirement.Need need : outstanding) {
            if (shown >= 4) {
                out = out.append(Component.text(", and " + (outstanding.size() - 4) + " more"));
                break;
            }
            if (shown > 0) {
                out = out.append(Component.text(", "));
            }
            out = out.append(Component.text(
                            plugin.contributions().outstanding(need.material()) + "x "))
                    .append(Sprites.labelled(need.material()));
            shown++;
        }
        return out;
    }

    /** The plain-text summary, for the console, the status command and anywhere a sprite cannot go. */
    public String wantedSummary() {
        List<Requirement.Need> outstanding = plugin.contributions().outstandingNeeds();
        if (outstanding.isEmpty()) {
            return "nothing";
        }
        StringJoiner joiner = new StringJoiner(", ");
        int shown = 0;
        for (Requirement.Need need : outstanding) {
            if (shown++ >= 4) {
                joiner.add("and " + (outstanding.size() - 4) + " more");
                break;
            }
            joiner.add(plugin.contributions().outstanding(need.material())
                    + "x " + friendly(need.material()));
        }
        return joiner.toString();
    }

    /** Every outstanding line, for {@code /contribute} with no arguments. */
    public List<String> wantedLines() {
        List<String> out = new ArrayList<>();
        for (Requirement.Need need : plugin.contributions().lockedRequirement().needs()) {
            int banked = plugin.contributions().banked(need.material());
            int wanted = need.amount();
            out.add(plugin.messages().raw("contribute.want_line")
                    .replace("<item>", friendly(need.material()))
                    .replace("<banked>", String.valueOf(banked))
                    .replace("<wanted>", String.valueOf(wanted))
                    .replace("<bar>", Bars.progress(banked, wanted, 10))
                    .replace("<dimension>", need.dimension().lower()));
        }
        return out;
    }

    /** {@code OAK_LOG} as {@code Oak Log}. */
    /**
     * The material as a sprite plus its name, for a list a player has to scan.
     *
     * <p>"673x Cobblestone, 388x Oak Log, 169x Coal, 48x Iron Ingot" is four near-identical grey
     * words and four numbers, and a player reads it word by word. The same line with the actual
     * inventory icons in it is read at a glance, because the icon is the thing they are looking
     * for in their hotbar.
     *
     * <p>Falls back to the plain name on its own when a sprite does not resolve - which the server
     * cannot detect, so the fallback is the client's, not ours.
     */
    public static Component icon(Material material) {
        return Sprites.labelled(material);
    }

    public static String friendly(Material material) {
        String[] words = material.name().toLowerCase(java.util.Locale.ROOT).split("_");
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }
}
