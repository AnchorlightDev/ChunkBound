package dev.anchorlight.chunkbound.village;

import dev.anchorlight.chunkbound.config.ConfigManager;

import java.util.List;
import java.util.Random;

/**
 * Names for villages and the people in them.
 *
 * <p>The word lists are curated in {@code villages.yml} rather than generated from any real-place
 * source: real city names read wrong beside bosses called The Hollow King and The Deep Thing.
 *
 * <p><strong>Names are stable across restarts without being persisted.</strong> The generator is
 * seeded on the village's block X and Z, so the same village always resolves to the same name and
 * there is nothing to save. The catch is that editing the word lists mid-event can rename villages
 * that already exist.
 */
public final class VillageNames {

    private static final List<String> FALLBACK_PREFIXES =
            List.of("Ash", "Grey", "Thorn", "Cold", "Raven", "Black", "Marrow", "Bitter");
    private static final List<String> FALLBACK_SUFFIXES =
            List.of("ford", "hollow", "wick", "moor", "barrow", "mere", "gate", "fen");
    private static final List<String> FALLBACK_GIVEN_NAMES =
            List.of("Maren", "Halric", "Ode", "Bess", "Corwin", "Tamsin");

    private final ConfigManager configs;

    public VillageNames(ConfigManager configs) {
        this.configs = configs;
    }

    /**
     * The village's name, derived from its centre coordinates.
     *
     * <p>Mixing X and Z into one seed rather than concatenating them keeps neighbouring villages
     * from landing on adjacent list entries and reading as a series.
     */
    public String village(int blockX, int blockZ) {
        Random random = seeded(blockX, blockZ, 0);
        List<String> standalone = list("naming.standalone", List.of());
        double standaloneChance = configs.villages().getDouble("naming.standalone_chance", 0.10);
        if (!standalone.isEmpty() && random.nextDouble() < standaloneChance) {
            return standalone.get(random.nextInt(standalone.size()));
        }
        List<String> prefixes = list("naming.prefixes", FALLBACK_PREFIXES);
        List<String> suffixes = list("naming.suffixes", FALLBACK_SUFFIXES);
        return prefixes.get(random.nextInt(prefixes.size()))
                + suffixes.get(random.nextInt(suffixes.size()));
    }

    /** The questgiver's name. Seeded differently so it does not track the village name. */
    public String person(int blockX, int blockZ) {
        Random random = seeded(blockX, blockZ, 1);
        List<String> given = list("naming.given_names", FALLBACK_GIVEN_NAMES);
        return given.get(random.nextInt(given.size()));
    }

    /**
     * A generator seeded from a coordinate pair and a salt.
     *
     * <p>The salt is what lets one village produce several unrelated names - its own, its
     * questgiver's - without any of them being derivable from the others. The multipliers are
     * arbitrary large primes that spread nearby coordinates far apart; changing them renames every
     * village.
     */
    private Random seeded(int blockX, int blockZ, int salt) {
        long seed = (long) blockX * 73_856_093L ^ (long) blockZ * 19_349_663L ^ salt * 83_492_791L;
        return new Random(seed);
    }

    private List<String> list(String path, List<String> fallback) {
        List<String> configured = configs.villages().getStringList(path);
        return configured.isEmpty() ? fallback : configured;
    }
}
