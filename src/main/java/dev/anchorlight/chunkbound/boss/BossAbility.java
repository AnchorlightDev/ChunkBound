package dev.anchorlight.chunkbound.boss;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * A scripted behaviour fired on a boss's ability timer.
 *
 * <p>Composable: a definition lists the abilities it wants and they all fire together on the
 * interval. That is how ChunkBound gets varied gate bosses out of config rather than out of a
 * hard-coded method per boss.
 */
public enum BossAbility {

    /** A ring of skeleton guards. Capped by {@code max_guards}. */
    SUMMON_GUARDS,

    /** Heals while any guard is alive, so the guards have to be dealt with first. */
    HEAL_WHILE_GUARDED,

    /** Drags everyone nearby toward the boss. Doubles as an answer to camping at range. */
    PULL_PLAYERS,

    /** Re-targets every member at the nearest player, so a pack never idles out of range. */
    RETARGET,

    /** A short blindness on everyone in aura range. Disorienting, not disabling. */
    BLIND_NEARBY,

    /** Throws every player close to the boss upward and back. Breaks up a melee pile-on. */
    SHOCKWAVE;

    /** Parses a config list, warning about unknown names rather than throwing. */
    public static List<BossAbility> parseList(List<String> raw, String bossId, Logger logger) {
        List<BossAbility> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String name : raw) {
            try {
                out.add(valueOf(name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                logger.warning("Boss " + bossId + " lists unknown ability '" + name + "' - ignored.");
            }
        }
        return out;
    }
}
