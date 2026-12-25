package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.crate.CrateManager;
import dev.anchorlight.stonelib.ItemBuilder;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.shop.ShopCatalog;
import dev.anchorlight.stonelib.shop.ShopCategory;
import dev.anchorlight.stonelib.shop.ShopContext;
import dev.anchorlight.stonelib.shop.ShopEntry;
import dev.anchorlight.stonelib.shop.ShopStock;
import dev.anchorlight.stonelib.shop.ShopView;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.yaml.YamlStore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/**
 * ChunkBound's shop: the deterministic alternative to gambling on crates.
 *
 * <p>The menus, the pagination, the click routing, the limited stock and the order a purchase runs
 * in are all StoneLib's {@link ShopView}. What is left here - and it is the only part that was
 * ever ChunkBound-specific - is the vocabulary of actions, the currency, and which categories are
 * open right now.
 *
 * <p>The split is worth stating because it is the point of the exercise: RuinRun's shop is about
 * five hundred lines, and roughly four hundred of them are plumbing that has nothing to do with
 * RuinRun. Those four hundred moved. These two hundred stayed.
 */
public final class ShopService implements ShopContext {

    /** Condition tag on a category or entry that hides it until the late game. */
    private static final String VISIBLE_LATE = "late_game";

    /** Condition tag that hides an entry unless a shard tier is actually waiting. */
    private static final String VISIBLE_SHARD_WANTED = "shard_wanted";

    private static final String KEY_STOCK = "shop_stock";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;
    private final ShopCatalog catalog;
    private final ShopStock stock = new ShopStock();
    private final ShopView view;

    public ShopService(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
        this.catalog = new ShopCatalog(plugin.getLogger());
        this.view = new ShopView(plugin, catalog, this, stock);
    }

    public void reload() {
        catalog.load(plugin.configs().shop().getConfigurationSection("categories"));
    }

    public void load() {
        Map<String, Integer> sold = new LinkedHashMap<>();
        for (String id : store.keys(KEY_STOCK)) {
            sold.put(id, store.getInt(KEY_STOCK + "." + id, 0));
        }
        stock.restore(sold);
        if (!sold.isEmpty()) {
            plugin.getLogger().info("Shop stock restored for " + sold.size() + " limited entries.");
        }
    }

    public void save() {
        store.set(KEY_STOCK, null);
        stock.snapshot().forEach((id, count) -> store.set(KEY_STOCK + "." + id, count));
        store.save();
    }

    public void open(Player player) {
        if (catalog.isEmpty()) {
            plugin.messages().sendNamed(player, "shop.empty");
            return;
        }
        Sounds.toPlayer(player, plugin.configs().shop()
                .getString("menu_open_sound", "block.barrel.open"), 0.7f, 1.4f);
        view.openMenu(player);
    }

    public ShopCatalog catalog() {
        return catalog;
    }

    public ShopStock stock() {
        return stock;
    }

    /** Staff reset, so limited stock is available again for a fresh event. */
    public void reset() {
        stock.reset();
        save();
    }

    // ------------------------------------------------------------- currency

    @Override
    public int balance(Player player) {
        return plugin.points().balance(player.getUniqueId());
    }

    @Override
    public boolean trySpend(Player player, int price) {
        return plugin.points().trySpend(player.getUniqueId(), price);
    }

    @Override
    public void refund(Player player, int price) {
        plugin.points().add(player.getUniqueId(), price);
    }

    // ------------------------------------------------------------ visibility

    /**
     * Resolves a {@code visible_when} tag.
     *
     * <p>{@code late_game} is the conditionally hidden late category kept from RuinRun: the
     * late-game list is not visible to be planned around for the whole event. What sits behind it
     * here is expensive limited-stock frontier gear rather than RuinRun's targeted chaos
     * purchases - see {@code EventSchedule#lateShopOpen} for why.
     */
    /** Prefix of a tier-gated visibility tag: {@code tier:4}. */
    private static final String TIER_PREFIX = "tier:";

    @Override
    public boolean visible(Player viewer, String visibleWhen) {
        String tag = visibleWhen.toLowerCase(Locale.ROOT);
        Integer tier = tierOf(tag);
        if (tier != null) {
            return plugin.gates().isOpen(tier);
        }
        return switch (tag) {
            case VISIBLE_LATE -> plugin.schedule().lateShopOpen();
            case VISIBLE_SHARD_WANTED -> plugin.gates().stageTwoState()
                    == dev.anchorlight.chunkbound.tier.GateState.SHARD_AWAITED;
            default -> {
                plugin.getLogger().warning("Shop uses unknown visible_when '" + visibleWhen
                        + "' - treating the entry as hidden so it cannot be bought by accident.");
                yield false;
            }
        };
    }

    /**
     * The tier number in a {@code tier:N} visibility tag, or null when the tag is not one.
     *
     * <p>Tags are numbered by the tier's <em>position</em>, one-based, because that is the number
     * players see everywhere else - the sidebar says "(4/9)", not "index 3". Writing
     * {@code tier:4} in shop.yml and having it key off the fourth tier is the only reading that
     * does not need a footnote.
     */
    private static Integer tierOf(String tag) {
        if (!tag.startsWith(TIER_PREFIX)) {
            return null;
        }
        try {
            return Integer.parseInt(tag.substring(TIER_PREFIX.length()).trim()) - 1;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * Entries that become visible when {@code tierIndex} opens, so the moment can be announced.
     *
     * <p>A shop entry that silently appears in a menu nobody has open is not a reward, it is a
     * thing players discover by accident three hours later. The announcement is most of the value
     * of gating the shop at all.
     */
    public List<ShopEntry> unlockedAtTier(int tierIndex) {
        List<ShopEntry> out = new ArrayList<>();
        for (ShopCategory category : catalog.categories()) {
            for (ShopEntry entry : category.entries()) {
                if (entry.visibleWhen() == null) {
                    continue;
                }
                Integer tier = tierOf(entry.visibleWhen().toLowerCase(Locale.ROOT));
                if (tier != null && tier == tierIndex) {
                    out.add(entry);
                }
            }
        }
        return out;
    }

    /**
     * Announces what a tier just put on the shelves.
     *
     * <p>Named in the message along with the command, because "new items in the shop" is a
     * sentence a player has to act on to learn anything from, and most will not.
     */
    public void announceTierUnlocks(int tierIndex) {
        List<ShopEntry> unlocked = unlockedAtTier(tierIndex);
        if (unlocked.isEmpty()) {
            return;
        }
        StringJoiner names = new StringJoiner(", ");
        for (ShopEntry entry : unlocked) {
            names.add(dev.anchorlight.stonelib.message.MiniMessages.plain(entry.name()));
        }
        plugin.messages().sendNamed(org.bukkit.Bukkit.getServer(), "shop.tier_unlocked",
                "count", unlocked.size(), "items", names.toString());
        Sounds.toAll(plugin.configs().shop().getString("unlock_sound",
                "block.beacon.activate"), 1.0f, 1.2f);
        plugin.getLogger().info("Tier " + (tierIndex + 1) + " unlocked " + unlocked.size()
                + " shop entry(s).");
    }

    @Override
    public String refuse(Player buyer, ShopEntry entry) {
        if (!plugin.schedule().live()) {
            return "shop.not_live";
        }
        return null;
    }

    // --------------------------------------------------------------- actions

    /**
     * ChunkBound's action vocabulary.
     *
     * <p>Note what is absent: RuinRun's {@code BORDER_EXPANSION}. Here the tier pipeline is the
     * whole game, so an entry that buys past it is a bypass rather than a shortcut - if one large
     * balance can skip a tier, nobody else has a reason to push the shared bar.
     */
    @Override
    public boolean deliver(Player buyer, ShopEntry entry) {
        return switch (entry.action()) {
            case "ITEM" -> giveItem(buyer, entry);
            case "SHARD" -> giveShard(buyer, entry);
            case "CRATE" -> plugin.crates().openPaid(buyer, entry.arg("tier", null));
            case "SUPPLY_DROP" -> plugin.worldEvents() != null
                    && plugin.worldEvents().triggerSupplyDropAt(buyer.getLocation(), buyer.getName());
            case "SUMMON_BOSS" -> plugin.bosses() != null
                    && plugin.bosses().spawn(entry.arg("boss", null), buyer.getLocation()) != null;
            case "GADGET" -> giveGadget(buyer, entry);
            default -> {
                plugin.getLogger().warning("Shop entry " + entry.id() + " has unknown action '"
                        + entry.action() + "' - nothing was delivered.");
                yield false;
            }
        };
    }

    private boolean giveItem(Player buyer, ShopEntry entry) {
        Material material = LootTable.material(entry.arg("material", null));
        if (material == null) {
            plugin.getLogger().warning("Shop entry " + entry.id()
                    + " has action ITEM but no valid material.");
            return false;
        }
        ItemStack item = new ItemStack(material, Math.max(1, entry.amount()));
        applyEnchantments(item, entry);
        CrateManager.give(buyer, item);
        return true;
    }

    /** Enchantments arrive from config as {@code enchantment.<key>} args. */
    private void applyEnchantments(ItemStack item, ShopEntry entry) {
        entry.args().forEach((key, value) -> {
            if (!key.startsWith("enchantment.")) {
                return;
            }
            var enchantment = LootTable.enchantment(key.substring("enchantment.".length()));
            if (enchantment == null) {
                return;
            }
            int level;
            try {
                level = Integer.parseInt(value.trim());
            } catch (NumberFormatException ex) {
                return;
            }
            ItemMeta meta = item.getItemMeta();
            if (meta instanceof EnchantmentStorageMeta storage) {
                storage.addStoredEnchant(enchantment, level, true);
                item.setItemMeta(storage);
            } else if (meta != null) {
                meta.addEnchant(enchantment, level, true);
                item.setItemMeta(meta);
            }
        });
    }

    private boolean giveShard(Player buyer, ShopEntry entry) {
        CrateManager.give(buyer, plugin.shards().item());
        plugin.messages().sendNamed(org.bukkit.Bukkit.getServer(), "shard.bought",
                "player", buyer.getName());
        return true;
    }

    private boolean giveGadget(Player buyer, ShopEntry entry) {
        var gadget = plugin.gadgets().parse(entry.arg("gadget", null));
        if (gadget == null) {
            plugin.getLogger().warning("Shop entry " + entry.id() + " has action GADGET but '"
                    + entry.arg("gadget", null) + "' is not a known gadget.");
            return false;
        }
        CrateManager.give(buyer, plugin.gadgets().item(gadget));
        return true;
    }

    // -------------------------------------------------------------- outcomes

    @Override
    public void onOutcome(Player buyer, ShopEntry entry, Outcome outcome, String detail) {
        switch (outcome) {
            case PURCHASED -> {
                if (entry.limited()) {
                    // Now rather than on shutdown: a crash would put sold stock back on the shelf.
                    save();
                }
                plugin.messages().sendNamed(buyer, "shop.purchased",
                        "name", plainName(entry), "price", price(entry),
                        "balance", balance(buyer));
                Sounds.toPlayer(buyer, plugin.configs().shop()
                        .getString("purchase_sound", "entity.experience_orb.pickup"), 0.8f, 1.2f);
            }
            case UNPRICED -> {
                plugin.messages().sendNamed(buyer, "shop.unpriced", "name", plainName(entry));
                refusalSound(buyer);
            }
            case SOLD_OUT -> {
                plugin.messages().sendNamed(buyer, "shop.sold_out", "name", plainName(entry));
                refusalSound(buyer);
            }
            case CANNOT_AFFORD -> {
                plugin.messages().sendNamed(buyer, "shop.cannot_afford",
                        "name", plainName(entry), "price", price(entry), "balance", balance(buyer));
                refusalSound(buyer);
            }
            case DELIVERY_FAILED -> {
                plugin.messages().sendNamed(buyer, "shop.delivery_failed",
                        "name", plainName(entry));
                refusalSound(buyer);
            }
            case REFUSED -> {
                refusalSound(buyer);
                // A refusal reason that names a message key is sent as one; anything else is a
                // condition tag, which means the entry simply is not open yet.
                if (detail != null && detail.startsWith("shop.")) {
                    plugin.messages().sendNamed(buyer, detail);
                } else {
                    plugin.messages().sendNamed(buyer, "shop.not_available",
                            "name", plainName(entry));
                }
            }
        }
    }

    /**
     * The "no" note, for every way a purchase can fail.
     *
     * <p>One sound rather than one per outcome on purpose. The buyer does not need to hear the
     * difference between sold out and too expensive - the message says which - they need to know
     * the click did not go through, and a success that chimes against a failure that makes no
     * sound at all is easy to misread as lag.
     */
    private void refusalSound(Player buyer) {
        Sounds.toPlayer(buyer, plugin.configs().shop()
                .getString("refused_sound", "block.note_block.bass"), 0.6f, 0.8f);
    }

    private static String plainName(ShopEntry entry) {
        return MiniMessages.plain(MiniMessages.parse(entry.name()));
    }

    /**
     * The price actually charged.
     *
     * <p>A shard entry is priced dynamically so the anti-deadlock valve can discount it, which a
     * static config price cannot express.
     *
     * <p>StoneLib calls this for the quote <em>and</em> the charge, so the two cannot drift. They
     * did once: this was a private helper driving only the lore and the messages while the engine
     * billed {@code entry.price()}. A valve discount was then worth nothing but a misleading price
     * tag - a player holding 309, with the shard discounted from 400 to 200, was told "Border
     * Shard costs 200. You have 309." and refused.
     */
    @Override
    public int price(ShopEntry entry) {
        return "SHARD".equals(entry.action()) ? plugin.shards().price() : entry.price();
    }

    // --------------------------------------------------------------- display

    @Override
    public Component menuTitle() {
        return MiniMessages.parse(plugin.messages().raw("shop.menu_title"));
    }

    @Override
    public Component categoryTitle(ShopCategory category) {
        return MiniMessages.parse(plugin.messages().raw("shop.category_title"),
                "category", MiniMessages.plain(MiniMessages.parse(category.name())));
    }

    @Override
    public List<Component> categoryLore(ShopCategory category, Player viewer) {
        return List.of(noItalic(MiniMessages.parse(plugin.messages().raw("shop.category_lore"))));
    }

    @Override
    public List<Component> entryLore(ShopEntry entry, Player viewer, int remaining) {
        List<Component> lore = new ArrayList<>();
        int price = price(entry);

        // A gadget's description lives in the `gadgets` block next to the numbers that define it,
        // not in its shop entry. Pulled in here so the shelf says what the thing does without a
        // second copy of the wording in shop.yml.
        if ("GADGET".equals(entry.action())) {
            Gadgets.Gadget gadget = plugin.gadgets().parse(entry.arg("gadget", null));
            if (gadget != null) {
                lore.addAll(plugin.gadgets().lore(gadget));
            }
        }
        if (price < 0) {
            lore.add(noItalic(MiniMessages.parse(plugin.messages().raw("shop.lore_unpriced"))));
            return lore;
        }
        boolean discounted = "SHARD".equals(entry.action()) && price < entry.price();
        lore.add(noItalic(MiniMessages.parse(plugin.messages().raw(
                        discounted ? "shop.lore_price_discounted" : "shop.lore_price"),
                "price", price, "was", entry.price())));

        if (remaining != Integer.MAX_VALUE) {
            lore.add(noItalic(MiniMessages.parse(plugin.messages().raw(
                    remaining <= 0 ? "shop.lore_sold_out" : "shop.lore_stock"),
                    "remaining", remaining)));
        }
        if (price > balance(viewer)) {
            lore.add(noItalic(MiniMessages.parse(plugin.messages().raw("shop.lore_cannot_afford"),
                    "short", price - balance(viewer))));
        }
        return lore;
    }

    @Override
    public ItemStack balanceIcon(Player viewer) {
        return ItemBuilder.of(Material.SUNFLOWER)
                .name(noItalic(MiniMessages.parse(plugin.messages().raw("shop.balance_icon"),
                        "balance", balance(viewer))))
                .hideDetails()
                .build();
    }

    @Override
    public ItemStack backIcon() {
        return ItemBuilder.of(Material.ARROW)
                .name(noItalic(MiniMessages.parse(plugin.messages().raw("shop.back"))))
                .hideDetails()
                .build();
    }

    private static Component noItalic(Component component) {
        return component.decoration(TextDecoration.ITALIC, false);
    }
}
