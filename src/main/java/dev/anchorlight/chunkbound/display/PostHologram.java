package dev.anchorlight.chunkbound.display;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs;
import dev.anchorlight.chunkbound.tier.GateState;
import dev.anchorlight.chunkbound.tier.Requirement;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.stonelib.hologram.HologramService;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.message.Sprites;
import dev.anchorlight.stonelib.time.Durations;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A floating sign over the contribution post: the tier, what is wanted, and the item to bring.
 *
 * <p>Exists to answer "what am I supposed to be doing" for anyone who was not online when it was
 * announced. The sidebar only has room for a short state and a name, and the broadcast goes to chat
 * once and scrolls away, so a player logging in an hour later needs somewhere that spells the task
 * out.
 *
 * <p>The post is the right place for it because it is where everyone already goes. It is the one
 * block the whole tier pipeline runs through, so a player standing at it wanting to know what to
 * hand over is the exact moment this needs to answer.
 *
 * <h2>What is StoneLib's and what is not</h2>
 *
 * <p>The text is {@link HologramService}: it owns the TextDisplay, the namespaced tag and the line
 * joining, so none of that is reimplemented here. The <em>item</em> floating above it is not -
 * StoneLib has no ItemDisplay support - so that one entity is managed locally.
 *
 * <p>The hologram id is <strong>stable</strong> rather than random, derived from a fixed string.
 * That is what stops a crash leaving ghost signs stacked over the barrel: display entities persist
 * into the world like any other entity, so a random id each boot would orphan the previous one
 * with nothing able to find it again. With a fixed id, create() removes last run's hologram before
 * spawning this one, whether or not this process was what made it.
 */
public final class PostHologram {

    private static final String TAG = "post_hologram";

    /** Fixed, so a restart reclaims the previous hologram instead of orphaning it. */
    private static final UUID ID = UUID.nameUUIDFromBytes("chunkbound:post-hologram".getBytes());

    /** Size of the floating item, where 1.0 is a full-size item. */
    private static final float ITEM_SCALE = 0.6f;

    /** How far from the post, in blocks, to look for a leftover floating item. */
    private static final double ITEM_SEARCH_RADIUS = 6;

    private final ChunkBoundPlugin plugin;
    private final HologramService holograms;

    private ItemDisplay item;
    private Location anchor;

    public PostHologram(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.holograms = new HologramService(plugin);
    }

    private static NamespacedKey key(ChunkBoundPlugin plugin) {
        return new NamespacedKey(plugin, TAG);
    }

    private boolean enabled() {
        return plugin.configs().main().getBoolean("display.hologram_enabled", true);
    }

    // ------------------------------------------------------------- lifecycle

    /** Rebuilds or updates the hologram. Safe to call every display tick. */
    public void refresh() {
        if (!enabled()) {
            clear();
            return;
        }
        Location post = plugin.contributionPost().post();
        if (post == null || post.getWorld() == null || !plugin.schedule().live()) {
            // Pre-event, finished, or no post set. An empty sign is worse than none.
            clear();
            return;
        }
        Location where = post.clone().add(0.5,
                plugin.configs().main().getDouble("display.hologram_height", 1.4), 0.5);
        if (anchor == null || !anchor.getWorld().equals(where.getWorld())
                || anchor.distanceSquared(where) > 0.01) {
            // The post moved, or this is the first run.
            clear();
            anchor = where;
        }
        if (!where.getChunk().isLoaded()) {
            // Nobody is there to read it. Do not force-load a chunk for a sign.
            return;
        }
        List<Component> lines = lines();
        if (lines.isEmpty()) {
            clear();
            return;
        }
        if (holograms.has(ID)) {
            holograms.update(ID, lines);
        } else {
            holograms.create(ID, where, lines);
        }
        ensureItem(where);
        if (item != null) {
            item.setItemStack(new ItemStack(icon()));
        }
    }

    /**
     * The item half, which StoneLib does not cover.
     *
     * <p>Tagged the way HologramService tags its text, so a sweep can find one without the other -
     * which is what happens if the chunk unloads midway through an update.
     */
    private void ensureItem(Location where) {
        if (item != null && item.isValid()) {
            return;
        }
        World world = where.getWorld();
        if (world == null) {
            return;
        }
        // One left by a crash loads with its chunk's entities, after the startup sweep has run.
        removeItemDisplays();
        double lift = plugin.configs().main().getDouble("display.hologram_item_height", 0.75);
        item = world.spawn(where.clone().add(0, lift, 0), ItemDisplay.class, display -> {
            display.setBillboard(Display.Billboard.VERTICAL);
            display.setViewRange(0.6f);
            display.setTransformation(new Transformation(
                    new Vector3f(0, 0, 0),
                    new AxisAngle4f(0, 0, 0, 1),
                    new Vector3f(ITEM_SCALE, ITEM_SCALE, ITEM_SCALE),
                    new AxisAngle4f(0, 0, 0, 1)));
            display.getPersistentDataContainer().set(key(plugin), PersistentDataType.STRING, TAG);
        });
    }

    /**
     * Removes the hologram, including anything left over from a previous process.
     *
     * <p>The sweep is the point. Holding references to the two entities this process spawned is
     * not enough after a crash, and an orphaned display entity cannot be removed by a player -
     * there is nothing to hit.
     */
    public void clear() {
        item = null;
        anchor = null;
        holograms.remove(ID);
        removeItemDisplays();
    }

    /** Removes any floating item near the current post, including one this process did not spawn. */
    private void removeItemDisplays() {
        Location post = plugin.contributionPost().post();
        if (post == null || post.getWorld() == null) {
            return;
        }
        NamespacedKey key = key(plugin);
        for (Entity entity : post.getWorld().getNearbyEntities(post,
                ITEM_SEARCH_RADIUS, ITEM_SEARCH_RADIUS, ITEM_SEARCH_RADIUS)) {
            if (entity instanceof ItemDisplay
                    && entity.getPersistentDataContainer().has(key, PersistentDataType.STRING)) {
                entity.remove();
            }
        }
    }

    // ---------------------------------------------------------------- content

    private String raw(String key) {
        return plugin.messages().raw(key);
    }

    private List<Component> lines() {
        List<Component> lines = new ArrayList<>();
        int tierIndex = plugin.gates().currentTierIndex();
        Tier tier = plugin.ladder().at(tierIndex);
        if (tier == null) {
            lines.add(MiniMessages.parse(raw("hologram.ladder_finished")));
            return lines;
        }
        lines.add(MiniMessages.parse(raw("hologram.tier"),
                "tier", tier.name(),
                "number", tierIndex + 1,
                "total", plugin.ladder().size()));

        GateState state = plugin.gates().state(tierIndex);
        switch (state) {
            case FILLING -> fillingLines(lines);
            case CHALLENGE_LIVE -> challengeLines(lines, tier);
            case BOSS_LIVE -> lines.add(MiniMessages.parse(raw("hologram.boss"),
                    "name", bossName(tier)));
            case SHARD_AWAITED -> lines.add(MiniMessages.parse(raw("hologram.shard")));
            default -> lines.add(MiniMessages.parse(raw("hologram.waiting")));
        }
        return lines;
    }

    /** Stage one: the materials not yet finished, in the order {@code tiers.yml} lists them. */
    private void fillingLines(List<Component> lines) {
        lines.add(MiniMessages.parse(raw("hologram.bring")));
        List<Requirement.Need> needs = plugin.contributions().outstandingNeeds();
        if (needs.isEmpty()) {
            lines.add(MiniMessages.parse(raw("hologram.bring_done")));
            return;
        }
        int shown = Math.max(1, plugin.configs().main().getInt("display.hologram_max_needs", 4));
        for (int i = 0; i < Math.min(shown, needs.size()); i++) {
            Requirement.Need need = needs.get(i);
            lines.add(MiniMessages.parse(raw("hologram.need"),
                    "item", Sprites.labelled(need.material()),
                    "amount", need.amount()));
        }
        if (needs.size() > shown) {
            lines.add(MiniMessages.parse(raw("hologram.need_more"),
                    "count", needs.size() - shown));
        }
        lines.add(MiniMessages.parse(raw("hologram.progress"),
                "progress", plugin.contributions().banked(),
                "target", plugin.contributions().required()));
    }

    /**
     * Stage two, challenge variant - the case where players most need telling what to do.
     *
     * <p>Name and description both, because the name alone is a riddle. "Everyone in Iron" is only
     * a hint; "every player online at once, in a full set of iron" is an instruction.
     */
    private void challengeLines(List<Component> lines, Tier tier) {
        String id = tier.stageTwoReference();
        lines.add(MiniMessages.parse(raw("hologram.challenge"),
                "name", plugin.challenges().displayName(id)));

        String description = describeChallenge(id);
        if (!description.isBlank()) {
            lines.add(MiniMessages.parse(raw("hologram.challenge_description"),
                    "description", description));
        }
        ChallengeDefs.ServerGoal goal = plugin.challenges().goal(id);
        if (goal != null) {
            lines.add(MiniMessages.parse(raw("hologram.progress"),
                    "progress", plugin.challenges().progress(id),
                    "target", plugin.challenges().effectiveTarget(goal)));
            return;
        }
        for (var active : plugin.challenges().active()) {
            if (active.definition().id().equalsIgnoreCase(id)) {
                lines.add(MiniMessages.parse(raw("hologram.challenge_time"),
                        "seconds", Durations.full(active.secondsRemaining())));
                return;
            }
        }
    }

    private String describeChallenge(String id) {
        ChallengeDefs.ServerGoal goal = plugin.challenges().goal(id);
        if (goal != null) {
            return goal.description() == null ? "" : goal.description();
        }
        for (ChallengeDefs.Timed definition : plugin.challenges().timedChallenges()) {
            if (definition.id().equalsIgnoreCase(id)) {
                return definition.description() == null ? "" : definition.description();
            }
        }
        return "";
    }

    private String bossName(Tier tier) {
        var boss = plugin.bosses().activeGateBoss();
        if (boss != null) {
            return boss.definition().plainName();
        }
        return tier.stageTwoReference();
    }

    // ------------------------------------------------------------------- icon

    /** The item floating above the text: whatever the players are supposed to be holding. */
    private Material icon() {
        int tierIndex = plugin.gates().currentTierIndex();
        Tier tier = plugin.ladder().at(tierIndex);
        if (tier == null) {
            return fallbackIcon("display.hologram_icon_done", Material.NETHER_STAR);
        }
        return switch (plugin.gates().state(tierIndex)) {
            case FILLING -> {
                List<Requirement.Need> needs = plugin.contributions().outstandingNeeds();
                yield needs.isEmpty()
                        ? fallbackIcon("display.hologram_icon_done", Material.NETHER_STAR)
                        : needs.get(0).material();
            }
            case CHALLENGE_LIVE -> challengeIcon(tier.stageTwoReference());
            case BOSS_LIVE -> fallbackIcon("display.hologram_icon_boss", Material.NETHERITE_SWORD);
            case SHARD_AWAITED -> shardIcon();
            default -> fallbackIcon("display.hologram_icon_waiting", Material.BARREL);
        };
    }

    /**
     * A per-challenge icon, so the picture says as much as the text.
     *
     * <p>Read from {@code challenges.yml} under the challenge's own {@code icon}, because only the
     * person writing the challenge knows what represents it. A full set of iron is an iron
     * chestplate; there is no way to infer that from the goal type.
     */
    private Material challengeIcon(String id) {
        if (id == null) {
            return fallbackIcon("display.hologram_icon_challenge", Material.PAPER);
        }
        // server_wide and timed are the two sections a gate challenge can live in - see
        // ChallengeManager.reload. A challenge is in one or the other, never both.
        String lower = id.toLowerCase(Locale.ROOT);
        String configured = plugin.configs().challenges()
                .getString("server_wide." + lower + ".icon",
                        plugin.configs().challenges().getString("timed." + lower + ".icon"));
        Material material = configured == null ? null : Material.matchMaterial(configured);
        if (material != null) {
            return material;
        }
        return fallbackIcon("display.hologram_icon_challenge", Material.PAPER);
    }

    private Material shardIcon() {
        String configured = plugin.configs().tiers().getString("shard.material", "AMETHYST_SHARD");
        Material material = Material.matchMaterial(configured);
        return material == null ? Material.AMETHYST_SHARD : material;
    }

    /** The icon configured at a {@code config.yml} path, or {@code fallback} if that is not valid. */
    private Material fallbackIcon(String configPath, Material fallback) {
        String configured = plugin.configs().main().getString(configPath);
        Material material = configured == null ? null : Material.matchMaterial(configured);
        return material == null ? fallback : material;
    }

    /**
     * Swept on startup, for anything a crash left behind before this process existed.
     *
     * <p>The text half needs no sweep - its id is fixed, so create() reclaims it. This is only for
     * the item half, which is managed here and has no such guarantee.
     */
    public void sweepStrays() {
        Location post = plugin.contributionPost().post();
        if (post == null || post.getWorld() == null || !post.getChunk().isLoaded()) {
            return;
        }
        removeItemDisplays();
    }
}
