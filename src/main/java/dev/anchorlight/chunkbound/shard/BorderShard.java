package dev.anchorlight.chunkbound.shard;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.ItemBuilder;
import dev.anchorlight.stonelib.message.MiniMessages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The Border Shard: a named amethyst shard that opens a {@code SHARD} tier.
 *
 * <p>This is the one piece of the ChunkBound prototype's design worth keeping, and the reason it
 * works is that it is <em>a key, not a currency</em>. One or two open a tier; there is no exchange
 * rate, no stacking discount and no way to grind them. The difficulty curve lives in the resource
 * requirement, so a shard stays a thing you either have or do not.
 *
 * <p>Identified by a persistent-data tag, never by its display name. A name-matched key is one
 * anvil away from being forged, and the item that opens a border tier is the last thing that should
 * be forgeable.
 */
public final class BorderShard {

    /** Tag marking an item as a Border Shard. */
    private static final String TAG = "border_shard";

    private final ChunkBoundPlugin plugin;
    private final NamespacedKey key;

    public BorderShard(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, TAG);
    }

    public NamespacedKey key() {
        return key;
    }

    /** Builds a shard. */
    public ItemStack item() {
        return item(1);
    }

    public ItemStack item(int amount) {
        var messages = plugin.messages();
        List<Component> lore = new ArrayList<>();
        for (String line : messages.raw("shard.lore").split("\\|")) {
            lore.add(MiniMessages.parse(line).decoration(TextDecoration.ITALIC, false));
        }
        return ItemBuilder.of(material(), amount)
                .name(MiniMessages.parse(messages.raw("shard.name"))
                        .decoration(TextDecoration.ITALIC, false))
                .lore(lore)
                .tag(key, TAG)
                .glow()
                .hideDetails()
                .build();
    }

    private Material material() {
        String configured = plugin.configs().tiers().getString("shard.material", "AMETHYST_SHARD");
        Material material = Material.matchMaterial(configured);
        if (material == null) {
            plugin.getLogger().warning("Unknown shard.material '" + configured
                    + "' - falling back to AMETHYST_SHARD.");
            return Material.AMETHYST_SHARD;
        }
        return material;
    }

    /** Whether a stack is a Border Shard. Null-safe, and never matches on the display name. */
    public boolean is(ItemStack stack) {
        return ItemBuilder.hasTag(stack, key, TAG);
    }

    /** How many shards a player is carrying. */
    public int countHeld(Player player) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (is(stack)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    /**
     * Removes exactly one shard from a player's inventory.
     *
     * <p>Walks the inventory rather than using {@code removeItem}: a tagged shard is not equal to
     * a plain amethyst shard, so {@code removeItem} with a freshly built stack can fail to match
     * and would silently take nothing while the caller believed the shard was consumed.
     *
     * @return true when a shard was found and consumed
     */
    public boolean consumeOne(Player player) {
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack stack = contents[i];
            if (!is(stack)) {
                continue;
            }
            if (stack.getAmount() <= 1) {
                contents[i] = null;
            } else {
                stack.setAmount(stack.getAmount() - 1);
            }
            player.getInventory().setStorageContents(contents);
            return true;
        }
        return false;
    }

    /**
     * The shop price of a shard right now.
     *
     * <p>Falls when the anti-deadlock valve trips, so a stalled shard tier gets cheaper rather
     * than staying stuck. See {@code GateManager#checkShardValve}.
     */
    public int price() {
        int base = plugin.configs().shop().getInt("shard_price", 600);
        if (!plugin.gates().shardValveTripped()) {
            return base;
        }
        double multiplier = plugin.configs().tiers()
                .getDouble("shard_valve.price_multiplier", 0.5);
        return Math.max(1, (int) Math.round(base * multiplier));
    }

    /** The crate weight of a shard right now, raised while the valve is tripped. */
    public double crateWeight(double baseWeight) {
        if (!plugin.gates().shardValveTripped()) {
            return baseWeight;
        }
        return baseWeight * plugin.configs().tiers()
                .getDouble("shard_valve.crate_weight_multiplier", 3.0);
    }
}
