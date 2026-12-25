package dev.anchorlight.chunkbound.worldevent;

import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

/**
 * A weighted list of mobs, read from config rows such as {@code {material: BLAZE, weight: 8}}.
 *
 * <p>The rows look like loot rows, but StoneLib's loot table cannot read them: it only accepts item
 * names, and most mobs are not items.
 */
final class MobMix {

    private record Entry(EntityType type, double weight) {
    }

    private final List<Entry> entries;
    private final double totalWeight;

    private MobMix(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        this.totalWeight = entries.stream().mapToDouble(Entry::weight).sum();
    }

    /** Reads the rows, warning about and skipping any that do not name a living mob. */
    static MobMix from(List<Map<?, ?>> rows, Logger logger) {
        List<Entry> entries = new ArrayList<>();
        for (Map<?, ?> row : rows) {
            String name = String.valueOf(row.get("material"));
            EntityType type = livingType(name);
            if (type == null) {
                logger.warning("'" + name + "' is not a mob that can be spawned - entry skipped.");
                continue;
            }
            double weight = row.get("weight") instanceof Number number ? number.doubleValue() : 1.0;
            if (weight > 0) {
                entries.add(new Entry(type, weight));
            }
        }
        return new MobMix(entries);
    }

    private static EntityType livingType(String name) {
        try {
            EntityType type = EntityType.valueOf(name.trim().toUpperCase(Locale.ROOT));
            return type.isAlive() && type.isSpawnable() ? type : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Picks one mob by weight, or {@code fallback} when no row was usable. */
    EntityType pick(Random random, EntityType fallback) {
        double roll = random.nextDouble() * totalWeight;
        for (Entry entry : entries) {
            roll -= entry.weight();
            if (roll < 0) {
                return entry.type();
            }
        }
        return entries.isEmpty() ? fallback : entries.getLast().type();
    }
}
