package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.crate.CrateManager;
import dev.anchorlight.stonelib.loot.LootTable;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The kit every player gets once, on their first join.
 *
 * <h2>Why this is not optional</h2>
 *
 * <p>ChunkBound starts the whole server inside a single 16x16 chunk. A chunk that size can easily
 * contain <em>no trees at all</em> - and on a normal world that is a hard softlock, not an
 * inconvenience:
 *
 * <pre>
 *   no tree -> no wood -> no crafting table -> no wooden pickaxe -> no cobblestone
 * </pre>
 *
 * <p>Every route out of the first tier runs through a pickaxe, so a treeless starting chunk means
 * the border can never move and the only way forward is a staff override. The odds of that are not
 * small: plenty of biomes generate with no trees in a given chunk, and deserts and badlands
 * guarantee it.
 *
 * <p>So the kit exists to make the opening <em>possible</em>, not comfortable. Keep it to the
 * minimum that guarantees a pickaxe and a sapling for more wood later. It is deliberately not a
 * head start.
 *
 * <p>Given exactly once per player, tracked by UUID, so relogging does not farm it.
 */
public final class StartingKit {

    private static final String KEY_GIVEN = "starting_kit.given";

    /** What is handed out when config says nothing. Enough for a pickaxe and a way to get more wood. */
    private static final List<ItemStack> FALLBACK = List.of(
            new ItemStack(Material.OAK_LOG, 8),
            new ItemStack(Material.CRAFTING_TABLE, 1),
            new ItemStack(Material.OAK_SAPLING, 2),
            new ItemStack(Material.BREAD, 8));

    /** Copies of {@link #FALLBACK}, because {@code addItem} may write to the stacks it is given. */
    private static List<ItemStack> fallback() {
        return new ArrayList<>(FALLBACK.stream().map(ItemStack::clone).toList());
    }

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;
    private final Set<UUID> given = new LinkedHashSet<>();

    public StartingKit(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    public void load() {
        given.clear();
        for (String raw : store.getStringList(KEY_GIVEN)) {
            try {
                given.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
                // Skipped on purpose: at worst one player gets a second kit, which is better than
                // losing the whole list.
            }
        }
        if (!given.isEmpty()) {
            plugin.getLogger().info("Starting kit already issued to " + given.size() + " player(s).");
        }
    }

    private boolean enabled() {
        return plugin.configs().main().getBoolean("starting_kit.enabled", true);
    }

    public boolean hasReceived(UUID player) {
        return given.contains(player);
    }

    /**
     * Gives the kit if this player has never had it.
     *
     * @return true when a kit was actually handed over
     */
    public boolean giveIfOwed(Player player) {
        if (player == null || !enabled() || !given.add(player.getUniqueId())) {
            return false;
        }
        List<ItemStack> items = items();
        items.forEach(item -> CrateManager.give(player, item));
        persist();

        plugin.messages().sendNamed(player, "event.starting_kit");
        plugin.getLogger().info("Starting kit issued to " + player.getName()
                + " (" + items.size() + " stack(s)).");
        return true;
    }

    /**
     * The configured kit.
     *
     * <p>Falls back to a working minimum rather than an empty list: an empty kit on a treeless
     * starting chunk is the softlock this class exists to prevent, so a config mistake must not be
     * able to produce one.
     */
    private List<ItemStack> items() {
        List<Map<?, ?>> rows = plugin.configs().main().getMapList("starting_kit.items");
        if (rows.isEmpty()) {
            plugin.getLogger().warning("starting_kit.items is empty - using the built-in minimum. "
                    + "A player who spawns in a chunk with no trees cannot make a pickaxe, and "
                    + "without one the first tier can never be filled.");
            return fallback();
        }
        List<ItemStack> items = new ArrayList<>();
        for (Map<?, ?> row : rows) {
            Material material = LootTable.material(String.valueOf(row.get("material")));
            if (material == null) {
                plugin.getLogger().warning("Starting kit lists unknown material '"
                        + row.get("material") + "' - skipped.");
                continue;
            }
            int amount = row.get("amount") instanceof Number number ? number.intValue() : 1;
            items.add(new ItemStack(material, Math.max(1, amount)));
        }
        if (items.isEmpty()) {
            plugin.getLogger().warning("Starting kit resolved to nothing - using the built-in "
                    + "minimum instead.");
            return fallback();
        }
        return items;
    }

    private void persist() {
        List<String> out = new ArrayList<>();
        given.forEach(uuid -> out.add(uuid.toString()));
        store.set(KEY_GIVEN, out);
        store.save();
    }

    /** Staff reset, so a fresh event issues kits again. */
    public void reset() {
        given.clear();
        store.set(KEY_GIVEN, null);
        store.save();
    }
}
