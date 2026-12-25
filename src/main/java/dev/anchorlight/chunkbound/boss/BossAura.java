package dev.anchorlight.chunkbound.boss;

import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * A continuous effect applied to every player within a boss's aura radius.
 *
 * <p>Auras are the difference between a boss you fight and a boss you are inside the weather of.
 * Kept to vanilla potion effects so nothing here needs a client mod or a resource pack.
 */
public enum BossAura {

    /** Hunger and weakness. Attrition rather than burst. */
    FAMINE(PotionEffectType.HUNGER, PotionEffectType.WEAKNESS),

    /** Mining fatigue, so nobody digs their way out of the fight. */
    DEEP(PotionEffectType.MINING_FATIGUE),

    /** Slowness, for a boss that should feel heavy to be near. */
    DREAD(PotionEffectType.SLOWNESS);

    private final PotionEffectType[] effects;

    BossAura(PotionEffectType... effects) {
        this.effects = effects;
    }

    public PotionEffectType[] effects() {
        return effects;
    }

    /** Parses a config list, warning about unknown names rather than throwing. */
    public static List<BossAura> parseList(List<String> raw, String bossId, Logger logger) {
        List<BossAura> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String name : raw) {
            try {
                out.add(valueOf(name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                logger.warning("Boss " + bossId + " lists unknown aura '" + name + "' - ignored.");
            }
        }
        return out;
    }
}
