package dev.anchorlight.chunkbound.crate;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.sound.Sounds;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Tiered loot crates.
 *
 * <p>Points are the only way to obtain one: the cheap tier is the steady drip that keeps people
 * playing, the top tier is the reason to bank points instead of spending on sight.
 *
 * <p>Border Shards are rolled <em>separately</em> from the tier's loot table rather than sitting
 * in it as an entry. Two reasons: a shard is a tagged item, not a plain material, so it cannot be
 * expressed as a loot row; and its drop rate has to rise when the anti-deadlock valve trips, which
 * a static weighted table cannot do.
 */
public final class CrateManager {

    /** One crate tier as configured. */
    public record Tier(String id, String displayName, int cost, int rolls, String sound,
                       double shardChance, LootTable loot) {
    }

    private final ChunkBoundPlugin plugin;
    private final Map<String, Tier> tiers = new LinkedHashMap<>();

    public CrateManager(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        tiers.clear();
        ConfigurationSection section = plugin.configs().crates().getConfigurationSection("tiers");
        if (section == null) {
            plugin.getLogger().warning("crates.yml has no tiers section - crates are disabled.");
            return;
        }
        for (String rawId : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(rawId);
            if (entry == null) {
                continue;
            }
            String id = rawId.toLowerCase(Locale.ROOT);
            LootTable loot = LootTable.fromSection(entry, "loot", plugin.getLogger());
            if (loot.isEmpty()) {
                plugin.getLogger().warning("Crate tier " + id
                        + " has an empty loot table - it will award nothing.");
            }
            tiers.put(id, new Tier(
                    id,
                    entry.getString("display_name", rawId),
                    Math.max(0, entry.getInt("cost", 10)),
                    Math.max(1, entry.getInt("rolls", 3)),
                    entry.getString("sound", "entity.player.levelup"),
                    Math.clamp(entry.getDouble("shard_chance", 0.0), 0.0, 1.0),
                    loot));
        }
        plugin.getLogger().info("Loaded " + tiers.size() + " crate tiers.");
    }

    public List<Tier> tiers() {
        return new ArrayList<>(tiers.values());
    }

    public Tier tier(String id) {
        return id == null ? null : tiers.get(id.toLowerCase(Locale.ROOT));
    }

    /** Buys and immediately opens a crate. Returns false when the tier is unknown or unaffordable. */
    public boolean purchaseAndOpen(Player player, String tierId) {
        Tier tier = knownTier(player, tierId);
        if (tier == null) {
            return false;
        }
        if (!plugin.points().trySpend(player.getUniqueId(), tier.cost())) {
            plugin.messages().sendNamed(player, "crate.cannot_afford",
                    "tier", tier.displayName(), "cost", tier.cost(),
                    "balance", plugin.points().balance(player.getUniqueId()));
            return false;
        }
        open(player, tier);
        return true;
    }

    /**
     * Opens a crate the shop has already charged for.
     *
     * <p>The shop takes the price before it delivers, so going through {@link #purchaseAndOpen}
     * from there charged the buyer twice.
     */
    public boolean openPaid(Player player, String tierId) {
        Tier tier = knownTier(player, tierId);
        if (tier == null) {
            return false;
        }
        open(player, tier);
        return true;
    }

    /** The tier, or null after telling the player which ones exist. */
    private Tier knownTier(Player player, String tierId) {
        Tier tier = tier(tierId);
        if (tier == null) {
            plugin.messages().sendNamed(player, "crate.unknown_tier",
                    "tier", String.valueOf(tierId), "tiers", String.join(", ", tiers.keySet()));
        }
        return tier;
    }

    private void open(Player player, Tier tier) {
        List<ItemStack> loot = tier.loot().roll(tier.rolls());
        plugin.messages().sendNamed(player, "crate.opened",
                "tier", tier.displayName(),
                "cost", tier.cost(),
                "balance", plugin.points().balance(player.getUniqueId()));

        for (ItemStack item : loot) {
            plugin.messages().sendNamed(player, "crate.loot_line",
                    "amount", item.getAmount(), "item", prettyName(item));
            give(player, item);
        }
        if (loot.isEmpty()) {
            plugin.messages().sendNamed(player, "crate.empty", "tier", tier.displayName());
        }
        rollShard(player, tier);
        Sounds.toPlayer(player, tier.sound(), 1.0f, 1.0f);
    }

    /**
     * The separate shard roll.
     *
     * <p>The configured chance is multiplied while the shard valve is tripped, so a stalled shard
     * tier loosens rather than staying stuck. Clamped to 1.0 - a multiplier large enough to
     * overflow the probability would otherwise make every crate a shard, which would cheapen the
     * item the valve is trying to keep meaningful.
     */
    private void rollShard(Player player, Tier tier) {
        if (tier.shardChance() <= 0) {
            return;
        }
        double chance = Math.clamp(plugin.shards().crateWeight(tier.shardChance()), 0.0, 1.0);
        if (ThreadLocalRandom.current().nextDouble() >= chance) {
            return;
        }
        give(player, plugin.shards().item());
        plugin.messages().sendNamed(player, "shard.found_in_crate", "tier", tier.displayName());
        plugin.messages().sendNamed(Bukkit.getServer(), "shard.found_broadcast",
                "player", player.getName());
        Sounds.toAll(plugin.configs().tiers()
                .getString("shard.found_sound", "block.amethyst_block.resonate"), 0.8f, 1.2f);
    }

    /** Drops overflow at the feet rather than silently eating it. */
    public static void give(Player player, ItemStack item) {
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
        if (leftover.isEmpty() || player.getWorld() == null) {
            return;
        }
        leftover.values().forEach(stack ->
                player.getWorld().dropItemNaturally(player.getLocation(), stack));
    }

    private static String prettyName(ItemStack item) {
        String raw = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return raw.substring(0, 1).toUpperCase(Locale.ROOT) + raw.substring(1);
    }
}
