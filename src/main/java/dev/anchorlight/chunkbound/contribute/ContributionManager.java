package dev.anchorlight.chunkbound.contribute;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.tier.Requirement;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.scaling.ScaledTarget;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stage one of every tier: the community hands in materials until the requirement is full.
 *
 * <p>This is the slow collective grind the whole event hangs off, and it is the one substantial
 * system with no precedent in RuinRun - a grep there for sell, deposit, trade or turn-in finds the
 * word only in {@code messages.yml}, never in code. The nearest existing shape is the village fetch
 * quest, which is a fixed all-or-nothing hand-in; this is partial, cumulative and shared.
 *
 * <p>Three properties carry the feel of it:
 *
 * <ul>
 *   <li><strong>Partial acceptance.</strong> A hand-in takes what is still wanted and leaves the
 *       rest in the player's inventory. Refusing a stack of 64 because only 12 are needed is how a
 *       contribution system teaches people not to use it.</li>
 *   <li><strong>Instant feedback.</strong> Every hand-in says what was taken and where the tier is
 *       now. The border only moves on tier completion, so this is the only thing making a
 *       contribution feel like it landed.</li>
 *   <li><strong>The requirement is locked.</strong> It is resolved once, when the tier becomes
 *       active, and then never changes. See {@link Requirement#lock}.</li>
 * </ul>
 */
public final class ContributionManager {

    private static final String KEY_TIER = "active.tier_index";
    private static final String KEY_LOCKED = "active.locked_requirement";
    private static final String KEY_PROGRESS = "active.progress";
    private static final String KEY_CONTRIB = "active.contributions";
    private static final String KEY_LIFETIME = "lifetime";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;

    /**
     * Whether the maps below have changed since they were last written.
     *
     * <p>Kept here rather than on the store. {@code state.yml} is shared, so another manager's save
     * clears the store's own flag - and saving the store alone would not copy these maps into it.
     */
    private boolean dirty;

    /** The tier currently taking contributions, or -1 when none is active. */
    private int activeTier = -1;

    /**
     * The highest fill milestone already announced for the active tier.
     *
     * <p>Deliberately not persisted. On a restart mid-tier it starts at zero and the next
     * contribution re-announces whichever milestone the bar is already past - one extra chime
     * after a restart. The alternative, persisting it, buys nothing and adds a field that has to
     * stay in step with the progress map it describes.
     */
    private int milestoneAnnounced;

    /** The resolved requirement for {@link #activeTier}. Never recomputed while it is active. */
    private Requirement locked = Requirement.empty();

    /** material -> units banked toward the active tier. */
    private final Map<Material, Integer> progress = new ConcurrentHashMap<>();

    /** player -> units contributed to the active tier, for the share-based payout. */
    private final Map<UUID, Integer> contributions = new ConcurrentHashMap<>();

    /** player -> units contributed across the whole event, for stats and the leaderboard. */
    private final Map<UUID, Integer> lifetime = new ConcurrentHashMap<>();

    public ContributionManager(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    // ------------------------------------------------------------ persistence

    public void load() {
        progress.clear();
        contributions.clear();
        lifetime.clear();

        activeTier = store.getInt(KEY_TIER, -1);
        locked = Requirement.fromSection(store.raw().getConfigurationSection(KEY_LOCKED),
                plugin.getLogger()::warning);

        for (String key : store.keys(KEY_PROGRESS)) {
            Material material = Material.matchMaterial(key);
            if (material == null) {
                plugin.getLogger().warning("Dropping progress for unknown material '" + key + "'.");
                continue;
            }
            progress.put(material, store.getInt(KEY_PROGRESS + "." + key, 0));
        }
        contributions.putAll(store.getUuidInts(KEY_CONTRIB));
        lifetime.putAll(store.getUuidInts(KEY_LIFETIME));

        if (activeTier >= 0) {
            plugin.getLogger().info("Contributions restored: tier " + activeTier + " at "
                    + banked() + "/" + required() + " units from "
                    + contributions.size() + " contributor(s).");
        }
    }

    public void save() {
        store.set(KEY_TIER, activeTier);
        store.set(KEY_LOCKED, null);
        locked.toMap().forEach((material, row) -> store.set(KEY_LOCKED + "." + material, row));
        store.set(KEY_PROGRESS, null);
        progress.forEach((material, units) -> store.set(KEY_PROGRESS + "." + material.name(), units));
        store.setUuidInts(KEY_CONTRIB, contributions);
        store.setUuidInts(KEY_LIFETIME, lifetime);
        // Stays dirty if the write failed, so the next upkeep tick tries again.
        dirty = !store.save();
    }

    public void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    // ----------------------------------------------------------- tier control

    /**
     * Makes a tier the one taking contributions, resolving and locking its requirement.
     *
     * <p>Idempotent: re-activating the tier that is already active is a no-op, so a restart or a
     * reconcile cannot wipe banked progress. That matters more than it looks - re-locking would
     * re-resolve the dimension gate and re-apply population scaling, quietly changing the
     * requirement under everyone who had already contributed to it.
     */
    public void activate(Tier tier) {
        if (tier == null) {
            return;
        }
        if (activeTier == tier.index() && !locked.isEmpty()) {
            return;
        }
        activeTier = tier.index();
        progress.clear();
        contributions.clear();
        milestoneAnnounced = 0;

        double populationScale =
                ScaledTarget.compute(tier.scaling(), plugin.population().peak()) / 100.0;
        /*
         * The global tuning lever. Sell-price balance on a normal world is the biggest single
         * unknown in this build - the terrain is the resource supply now, so RuinRun's scarcity
         * assumptions do not carry over and the authored numbers are a first guess. One
         * multiplier over every requirement is what makes that guess cheap to correct, and it is
         * also how a test event runs several expansions inside an hour without rewriting the
         * ladder.
         */
        double tuning = Math.max(0.01,
                plugin.configs().tiers().getDouble("requirement_multiplier", 1.0));
        double scale = populationScale * tuning;
        locked = tier.requirement().lock(plugin.dimensions().reachable(), scale);

        save();
        plugin.getLogger().info("Tier " + tier.id() + " is now taking contributions: "
                + locked.totalUnits() + " units across " + locked.needs().size()
                + " material(s). Scale " + Math.round(scale * 100) + "% (population "
                + Math.round(populationScale * 100) + "% for " + plugin.population().peak()
                + " players x tuning " + tuning + "), dimensions "
                + plugin.dimensions().describe() + ".");

        if (locked.isEmpty()) {
            plugin.getLogger().severe("Tier " + tier.id() + " locked to an EMPTY requirement - "
                    + "every material it asks for is in a dimension nobody has reached. "
                    + "Stage one is skipped for this tier. Check tiers.yml.");
        }
    }

    /** Clears the active tier once stage one is done and stage two has taken over. */
    public void deactivate() {
        activeTier = -1;
        locked = Requirement.empty();
        progress.clear();
        contributions.clear();
        milestoneAnnounced = 0;
        save();
    }

    public int activeTierIndex() {
        return activeTier;
    }

    public Requirement lockedRequirement() {
        return locked;
    }

    public boolean active() {
        return activeTier >= 0 && !locked.isEmpty();
    }

    // -------------------------------------------------------------- progress

    /** Units banked toward the active tier. */
    public int banked() {
        return progress.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Units the active tier needs in total. */
    public int required() {
        return locked.totalUnits();
    }

    /** Fill fraction of the active tier, in [0, 1]. */
    public double fraction() {
        int total = required();
        return total <= 0 ? 0.0 : Math.clamp(banked() / (double) total, 0.0, 1.0);
    }

    public boolean full() {
        return active() && banked() >= required();
    }

    /** How much of one material is still wanted. Zero once that material is satisfied. */
    public int outstanding(Material material) {
        return Math.max(0, locked.amountOf(material) - progress.getOrDefault(material, 0));
    }

    public int banked(Material material) {
        return progress.getOrDefault(material, 0);
    }

    /** Everything still wanted, in authored order, skipping what is already satisfied. */
    public List<Requirement.Need> outstandingNeeds() {
        List<Requirement.Need> out = new ArrayList<>();
        for (Requirement.Need need : locked.needs()) {
            if (outstanding(need.material()) > 0) {
                out.add(need);
            }
        }
        return out;
    }

    public int contributionOf(UUID player) {
        return contributions.getOrDefault(player, 0);
    }

    public int lifetimeOf(UUID player) {
        return lifetime.getOrDefault(player, 0);
    }

    /** Contributors to the active tier, highest first. */
    public List<Map.Entry<UUID, Integer>> leaderboard() {
        List<Map.Entry<UUID, Integer>> rows = new ArrayList<>(lifetime.entrySet());
        rows.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return rows;
    }

    // ----------------------------------------------------------- contributing

    /** The result of one hand-in, so the caller can phrase the feedback. */
    public record Result(int accepted, int leftover, boolean filledTier, Material material) {

        public boolean acceptedAnything() {
            return accepted > 0;
        }
    }

    /**
     * Hands in up to {@code amount} of a material.
     *
     * <p>Takes only what is still wanted. The caller is responsible for removing exactly
     * {@link Result#accepted()} from the player's inventory - this method does not touch
     * inventories, so it can also be driven by a command, a hopper or a staff override.
     */
    public Result contribute(UUID contributor, Material material, int amount) {
        if (!active() || material == null || amount <= 0) {
            return new Result(0, amount, false, material);
        }
        int wanted = outstanding(material);
        if (wanted <= 0) {
            return new Result(0, amount, false, material);
        }
        int accepted = Math.min(wanted, amount);
        progress.merge(material, accepted, Integer::sum);
        if (contributor != null) {
            contributions.merge(contributor, accepted, Integer::sum);
            lifetime.merge(contributor, accepted, Integer::sum);
        }
        dirty = true;

        boolean filled = banked() >= required();
        if (!filled) {
            announceMilestone();
        }
        return new Result(accepted, amount - accepted, filled, material);
    }

    /**
     * Hands in everything useful from a player's inventory.
     *
     * <p>Removes exactly what was accepted, material by material, and returns the per-material
     * tally so the feedback can name what was taken.
     */
    public Map<Material, Integer> contributeFromInventory(Player player) {
        Map<Material, Integer> taken = new LinkedHashMap<>();
        if (!active() || player == null) {
            return taken;
        }
        for (Requirement.Need need : locked.needs()) {
            Material material = need.material();
            if (outstanding(material) <= 0) {
                continue;
            }
            int held = countHeld(player, material);
            if (held <= 0) {
                continue;
            }
            Result result = contribute(player.getUniqueId(), material, held);
            if (result.accepted() <= 0) {
                continue;
            }
            player.getInventory().removeItem(new ItemStack(material, result.accepted()));
            taken.put(material, result.accepted());
        }
        return taken;
    }

    /**
     * How many of a material a player is carrying that can actually be handed in.
     *
     * <p>Plain items only, because that is what {@code removeItem} will take. Counting a renamed
     * stack here credited it without removing it, so one renamed stack filled a whole tier. It also
     * keeps tagged items, a Border Shard above all, from being swept up as raw material.
     */
    public static int countHeld(Player player, Material material) {
        ItemStack plain = new ItemStack(material);
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.isSimilar(plain)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    // ---------------------------------------------------------------- payout

    /**
     * Pays out when the tier finally opens, and clears the per-tier ledger.
     *
     * <p>Contributors split a pool in proportion to their share; everyone online at completion also
     * takes a smaller flat bonus. Paying only contributors would reward the grind but make a shared
     * goal feel private to whoever happened to be grinding; paying only whoever is online would
     * reward idling. The bulk follows actual contribution and the rest acknowledges that it was a
     * server-wide effort.
     */
    public void payout(Tier tier) {
        int pool = plugin.configs().tiers().getInt("payout.contributor_pool", 150);
        int flat = plugin.configs().tiers().getInt("payout.flat_bonus", 10);

        int total = contributions.values().stream().mapToInt(Integer::intValue).sum();
        if (total > 0 && pool > 0) {
            for (Map.Entry<UUID, Integer> entry : contributions.entrySet()) {
                int share = (int) Math.round(pool * (entry.getValue() / (double) total));
                if (share <= 0) {
                    continue;
                }
                plugin.points().add(entry.getKey(), share);
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player != null) {
                    plugin.messages().sendNamed(player, "contribute.payout_share",
                            "tier", tier.name(), "points", share,
                            "units", entry.getValue(),
                            "balance", plugin.points().balance(entry.getKey()));
                }
            }
        }
        if (flat > 0) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                plugin.points().add(player.getUniqueId(), flat);
                plugin.messages().sendNamedActionBar(player, "contribute.payout_flat",
                        "points", flat, "balance", plugin.points().balance(player.getUniqueId()));
            }
        }
        Sounds.toAll(plugin.configs().tiers().getString("stage_one_complete_sound",
                "ui.toast.challenge_complete"), 1.0f, 1.0f);
    }

    /**
     * A rising chime as the shared bar fills past a quarter, a half and three quarters.
     *
     * <p>Stage one is the long part of a tier and the only feedback it had was the bar itself,
     * which a player carrying cobblestone back and forth is not looking at. A server-wide sound at
     * the quarters is what makes someone else's hand-in audible - the point of a shared goal is
     * knowing other people are pushing it.
     *
     * <p>Completion is not a milestone here: {@code payout} already sounds
     * {@code stage_one_complete_sound}, and firing both would double up on the one beat that
     * already lands.
     */
    private void announceMilestone() {
        if (!plugin.configs().tiers().getBoolean("milestones.enabled", true)) {
            return;
        }
        int percent = (int) Math.floor(fraction() * 100);
        int reached = percent >= 75 ? 75 : percent >= 50 ? 50 : percent >= 25 ? 25 : 0;
        if (reached <= milestoneAnnounced) {
            return;
        }
        milestoneAnnounced = reached;
        // Pitch climbs with the bar, so the three are distinguishable without reading anything.
        float pitch = switch (reached) {
            case 25 -> 1.0f;
            case 50 -> 1.2f;
            default -> 1.5f;
        };
        Sounds.toAll(plugin.configs().tiers()
                .getString("milestones.sound", "block.note_block.chime"), 0.8f, pitch);
        plugin.messages().sendNamed(Bukkit.getServer(), "contribute.milestone",
                "percent", reached, "progress", banked(), "target", required());
    }

    /** Staff reset. Wipes contributions so the ladder can start again from the bottom. */
    public void reset() {
        activeTier = -1;
        locked = Requirement.empty();
        progress.clear();
        contributions.clear();
        lifetime.clear();
        milestoneAnnounced = 0;
        save();
    }
}
