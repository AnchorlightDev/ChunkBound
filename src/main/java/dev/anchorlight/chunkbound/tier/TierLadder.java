package dev.anchorlight.chunkbound.tier;

import dev.anchorlight.chunkbound.config.ConfigManager;
import dev.anchorlight.stonelib.scaling.ScaledTarget;
import dev.anchorlight.stonelib.scaling.Scaling;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * The tier ladder, read from {@code tiers.yml}.
 *
 * <p>Ordered strictly by ascending diameter. Tiers are walked in order regardless of what config
 * says, so a ladder authored out of sequence still makes sense rather than letting a later tier
 * open before an earlier one.
 */
public final class TierLadder {

    /**
     * The share of a tier's requirement that should come from the Overworld before the author is
     * warned. Below this, players who have not been through a portal cannot meaningfully
     * contribute, which is the thing the mix is there to prevent.
     */
    private static final double MIN_OVERWORLD_SHARE = 0.5;

    private final ConfigManager configs;
    private final Logger logger;
    private final List<Tier> tiers = new ArrayList<>();

    public TierLadder(ConfigManager configs, Logger logger) {
        this.configs = configs;
        this.logger = logger;
    }

    public void reload() {
        tiers.clear();
        List<Map<?, ?>> raw = configs.tiers().getMapList("tiers");
        if (raw.isEmpty()) {
            logger.severe("tiers.yml has no tiers - the border can never move. "
                    + "Check the file merged correctly.");
            return;
        }
        List<Tier> parsed = new ArrayList<>();
        for (Map<?, ?> row : raw) {
            Tier tier = parse(row, parsed.size());
            if (tier != null) {
                parsed.add(tier);
            }
        }
        parsed.sort((a, b) -> Double.compare(a.diameter(), b.diameter()));

        // Re-index after sorting so index always matches ladder position, which is what every
        // state file and staff command refers to.
        for (int i = 0; i < parsed.size(); i++) {
            Tier tier = parsed.get(i);
            tiers.add(new Tier(i, tier.id(), tier.name(), tier.diameter(), tier.requirement(),
                    tier.scaling(), tier.stageTwo(), tier.boss(), tier.challenge(),
                    tier.shardCount(), tier.unlockHintProgress()));
        }
        validate();
        logger.info("Tier ladder loaded: " + tiers.size() + " tiers, "
                + tiers.stream().filter(t -> t.stageTwo() == StageTwo.BOSS).count() + " boss, "
                + tiers.stream().filter(t -> t.stageTwo() == StageTwo.CHALLENGE).count() + " challenge, "
                + tiers.stream().filter(t -> t.stageTwo() == StageTwo.SHARD).count() + " shard.");
    }

    private Tier parse(Map<?, ?> row, int fallbackIndex) {
        Object diameter = row.get("diameter");
        if (!(diameter instanceof Number number)) {
            logger.warning("Skipping tier with no numeric diameter: " + row);
            return null;
        }
        String id = string(row.get("id"), "tier_" + fallbackIndex).toLowerCase(Locale.ROOT);
        StageTwo stageTwo = StageTwo.parse(string(row.get("stage_two"), null), StageTwo.BOSS);

        Requirement requirement = parseRequirement(row.get("requirement"), id);
        ScaledTarget.Spec scaling = parseScaling(row.get("scaling"));

        Tier tier = new Tier(
                fallbackIndex,
                id,
                string(row.get("name"), id),
                number.doubleValue(),
                requirement,
                scaling,
                stageTwo,
                string(row.get("boss"), null),
                string(row.get("challenge"), null),
                row.get("shards") instanceof Number shards ? shards.intValue() : 1,
                row.get("unlock_hint_progress") instanceof Number hint ? hint.doubleValue() : -1.0);

        if (!tier.stageTwoValid()) {
            logger.severe("Tier " + id + " has stage_two " + stageTwo
                    + " but no valid reference for it - this tier could never open. "
                    + "Set 'boss', 'challenge' or 'shards' as appropriate.");
        }
        if (requirement.isEmpty()) {
            logger.severe("Tier " + id + " has no requirement - stage one would complete instantly.");
        }
        return tier;
    }

    /**
     * Reads the per-dimension requirement block.
     *
     * <pre>{@code
     * requirement:
     *   overworld:
     *     COBBLESTONE: 512
     *     OAK_LOG: 256
     *   nether:
     *     NETHERRACK: 128
     * }</pre>
     */
    private Requirement parseRequirement(Object raw, String tierId) {
        if (!(raw instanceof Map<?, ?> byDimension)) {
            return Requirement.empty();
        }
        List<Requirement.Need> needs = new ArrayList<>();
        for (Map.Entry<?, ?> entry : byDimension.entrySet()) {
            Dimension dimension = Dimension.parse(String.valueOf(entry.getKey()), null);
            if (dimension == null) {
                logger.warning("Tier " + tierId + " has an unknown requirement dimension '"
                        + entry.getKey() + "' - skipped. Expected overworld, nether or end.");
                continue;
            }
            if (!(entry.getValue() instanceof Map<?, ?> materials)) {
                continue;
            }
            for (Map.Entry<?, ?> materialEntry : materials.entrySet()) {
                Material material = Material.matchMaterial(String.valueOf(materialEntry.getKey()));
                if (material == null) {
                    logger.warning("Tier " + tierId + " asks for unknown material '"
                            + materialEntry.getKey() + "' - skipped.");
                    continue;
                }
                if (!(materialEntry.getValue() instanceof Number amount)) {
                    logger.warning("Tier " + tierId + " has a non-numeric amount for "
                            + material + " - skipped.");
                    continue;
                }
                needs.add(new Requirement.Need(material, amount.intValue(), dimension));
            }
        }
        return new Requirement(needs);
    }

    /**
     * Reads a tier's population scaling.
     *
     * <p>Unlike a counting goal, the thing scaled here is a multiplier on every material amount
     * rather than a single target, so {@code base} is fixed at 100 and the result is read as a
     * percentage. {@code per_player: 10} with twelve players means 120%, clamped by
     * {@code min_percent} and {@code max_percent}.
     */
    private ScaledTarget.Spec parseScaling(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return ScaledTarget.Spec.fixed(100);
        }
        Scaling mode = ScaledTarget.parse(String.valueOf(map.get("mode")), Scaling.NONE);
        return new ScaledTarget.Spec(
                mode,
                100,
                map.get("per_player") instanceof Number perPlayer ? perPlayer.intValue() : 0,
                map.get("fraction") instanceof Number fraction ? fraction.doubleValue() : 0.0,
                map.get("min_percent") instanceof Number min ? min.intValue() : 50,
                map.get("max_percent") instanceof Number max ? max.intValue() : 300);
    }

    private static String string(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    /** Startup sanity checks that are cheaper to read in a log than to discover mid-event. */
    private void validate() {
        for (Tier tier : tiers) {
            if (tier.requirement().isEmpty()) {
                continue;
            }
            double overworld = tier.requirement().share(Dimension.OVERWORLD);
            if (overworld < MIN_OVERWORLD_SHARE) {
                logger.warning("Tier " + tier.id() + " is only "
                        + Math.round(overworld * 100) + "% Overworld by units. Most players are in"
                        + " the Overworld, so a tier weighted away from it stalls for everyone who"
                        + " has not been through a portal. Aim for 60-70%.");
            }
        }
        for (int i = 1; i < tiers.size(); i++) {
            if (tiers.get(i).diameter() <= tiers.get(i - 1).diameter()) {
                logger.warning("Tier " + tiers.get(i).id() + " does not grow the border beyond "
                        + tiers.get(i - 1).id() + " - completing it would do nothing visible.");
            }
        }
    }

    // ----------------------------------------------------------------- reads

    public List<Tier> tiers() {
        return List.copyOf(tiers);
    }

    public int size() {
        return tiers.size();
    }

    public boolean isEmpty() {
        return tiers.isEmpty();
    }

    /** The tier at a ladder position, or null when out of range. */
    public Tier at(int index) {
        return index < 0 || index >= tiers.size() ? null : tiers.get(index);
    }

    public Tier byId(String id) {
        if (id == null) {
            return null;
        }
        String key = id.toLowerCase(Locale.ROOT);
        for (Tier tier : tiers) {
            if (tier.id().equals(key)) {
                return tier;
            }
        }
        return null;
    }

    /** The largest diameter on the ladder, for validating that the End portal is reachable. */
    public double largestDiameter() {
        return tiers.isEmpty() ? 0 : tiers.get(tiers.size() - 1).diameter();
    }
}
