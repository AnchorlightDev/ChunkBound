package dev.anchorlight.chunkbound.tier;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * What a tier asks the community to hand in, as a weighted mix of materials across dimensions.
 *
 * <p>Two shapes of the same data matter here, and confusing them is the bug this class exists to
 * prevent:
 *
 * <ul>
 *   <li>The <em>authored</em> requirement, read from {@code tiers.yml}. It lists everything the
 *       tier could ask for, including Nether and End materials the server may not be able to reach
 *       yet.</li>
 *   <li>The <em>locked</em> requirement, produced by {@link #lock} at the moment the tier becomes
 *       active. Unreachable dimensions have been dropped and population scaling has been applied
 *       once. This is what players actually contribute against.</li>
 * </ul>
 *
 * <p>A requirement that mutates while people are contributing reads as a bug, so the locked form is
 * computed exactly once and then persisted. A restart reloads the locked form rather than
 * re-deriving it, which is what stops a tier quietly changing shape because somebody lit a portal
 * while the server was down.
 */
public record Requirement(List<Need> needs) {

    /** One material and how much of it the tier wants. */
    public record Need(Material material, int amount, Dimension dimension) {

        public Need {
            amount = Math.max(1, amount);
        }
    }

    public Requirement {
        needs = needs == null ? List.of() : List.copyOf(needs);
    }

    public static Requirement empty() {
        return new Requirement(List.of());
    }

    public boolean isEmpty() {
        return needs.isEmpty();
    }

    /** Total units across every material. This is the denominator of the tier's progress bar. */
    public int totalUnits() {
        return needs.stream().mapToInt(Need::amount).sum();
    }

    /** How much of a given material is wanted, or 0 when it is not part of this requirement. */
    public int amountOf(Material material) {
        for (Need need : needs) {
            if (need.material() == material) {
                return need.amount();
            }
        }
        return 0;
    }

    public boolean accepts(Material material) {
        return amountOf(material) > 0;
    }

    /** The materials this requirement will take, in authored order. */
    public List<Material> materials() {
        List<Material> out = new ArrayList<>();
        needs.forEach(need -> out.add(need.material()));
        return out;
    }

    /** Units wanted per dimension. */
    public Map<Dimension, Integer> unitsByDimension() {
        Map<Dimension, Integer> out = new EnumMap<>(Dimension.class);
        for (Need need : needs) {
            out.merge(need.dimension(), need.amount(), Integer::sum);
        }
        return out;
    }

    /**
     * The fraction of the requirement that comes from a dimension, in [0, 1].
     *
     * <p>Used by the startup check that warns when a tier has drifted away from the intended
     * Overworld-dominant mix - the balance is authored by hand and is easy to get wrong.
     */
    public double share(Dimension dimension) {
        int total = totalUnits();
        if (total <= 0) {
            return 0.0;
        }
        return unitsByDimension().getOrDefault(dimension, 0) / (double) total;
    }

    /**
     * Resolves the authored requirement into the one players will actually contribute against.
     *
     * @param reachable       the dimensions the server has actually reached. Needs from anywhere
     *                        else are dropped, so nobody is asked for netherrack before a portal
     *                        has been lit.
     * @param populationScale multiplier applied to every amount: the tier's population scaling
     *                        times the global {@code requirement_multiplier}. Applied once, here,
     *                        so the bar cannot move under players.
     * @return the locked requirement; never null, but may be empty if every need was gated out
     */
    public Requirement lock(Set<Dimension> reachable, double populationScale) {
        double scale = populationScale <= 0 ? 1.0 : populationScale;
        List<Need> locked = new ArrayList<>();
        for (Need need : needs) {
            if (!reachable.contains(need.dimension())) {
                continue;
            }
            locked.add(new Need(need.material(),
                    (int) Math.max(1, Math.round(need.amount() * scale)),
                    need.dimension()));
        }
        return new Requirement(locked);
    }

    /** {@code MATERIAL -> {amount, dimension}} for persistence. Read back by {@link #fromSection}. */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Need need : needs) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("amount", need.amount());
            row.put("dimension", need.dimension().name());
            out.put(need.material().name(), row);
        }
        return out;
    }

    /**
     * Rebuilds a locked requirement read back from a state file. Unknown materials are dropped.
     *
     * <p>Takes the {@link ConfigurationSection} rather than a {@code Map}. Bukkit hands nested
     * YAML back as further {@code ConfigurationSection}s, not as {@code Map}s, so reading this
     * through {@code getValues(false)} and testing each value with {@code instanceof Map} silently
     * matches nothing - every need would come back with the fallback amount of 1, and a tier's
     * requirement would quietly collapse to almost nothing on the first restart.
     */
    public static Requirement fromSection(ConfigurationSection section,
                                          Consumer<String> onWarning) {
        List<Need> needs = new ArrayList<>();
        if (section == null) {
            return empty();
        }
        for (String key : section.getKeys(false)) {
            Material material = Material.matchMaterial(key);
            if (material == null) {
                onWarning.accept("Unknown material '" + key
                        + "' in a locked tier requirement - dropped.");
                continue;
            }
            ConfigurationSection row = section.getConfigurationSection(key);
            if (row == null) {
                // Tolerate a bare "MATERIAL: 64" shape, for a hand-edited state file.
                needs.add(new Need(material, section.getInt(key, 1), Dimension.OVERWORLD));
                continue;
            }
            needs.add(new Need(material,
                    row.getInt("amount", 1),
                    Dimension.parse(row.getString("dimension"), Dimension.OVERWORLD)));
        }
        return new Requirement(needs);
    }
}
