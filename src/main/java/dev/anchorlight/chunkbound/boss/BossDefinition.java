package dev.anchorlight.chunkbound.boss;

import dev.anchorlight.stonelib.message.MiniMessages;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

import java.util.List;

/**
 * A boss is five things: one or more base mobs, boosted attributes, a set of abilities on a timer,
 * a set of continuous auras, and a bossbar. Everything else is theming, so the definition stays
 * thin and the behaviour lives in {@link BossInstance}.
 *
 * <p>The obvious alternative is an enum of boss kinds with a hard-coded spawn and ability method for
 * each, but then every new boss is a code change. Bosses are composed instead: the base mobs, the
 * abilities and the auras are all named in config, so a new gate boss is a config entry. Only a
 * brand new kind of ability or aura needs code.
 *
 * @param members    the base mobs to spawn. More than one makes a pack, which shares a health pool
 *                   unless config says otherwise.
 * @param abilities  fired together on the ability timer
 * @param auras      applied continuously to players in {@code auraRadius}
 * @param sharedPool when true the pack shares one health pool, so damage to any member counts
 *                   against all of them and the bossbar tracks the total
 * @param raw        this boss's own config section, for the settings not broken out above
 *                   ({@code pull_radius}, {@code max_guards}, sounds and so on)
 */
public record BossDefinition(String id,
                             String displayName,
                             List<EntityType> members,
                             double health,
                             double damage,
                             double speedMultiplier,
                             double knockbackResistance,
                             int abilityIntervalTicks,
                             List<BossAbility> abilities,
                             List<BossAura> auras,
                             double auraRadius,
                             int auraAmplifier,
                             boolean sharedPool,
                             int payout,
                             int killerBonus,
                             double bossbarRadius,
                             AntiCheese antiCheese,
                             ConfigurationSection raw) {

    /**
     * The display name with its MiniMessage markup stripped.
     *
     * <p>Message placeholder values are inserted as inert text and can never carry formatting, so
     * a name passed as {@code <name>} must be flattened first or the raw tags render literally.
     * Use {@link #displayName()} where a Component is wanted - bossbars, entity names, titles - and
     * this wherever the name goes into a placeholder.
     */
    public String plainName() {
        return MiniMessages.plain(MiniMessages.parse(displayName()));
    }

    public boolean has(BossAbility ability) {
        return abilities.contains(ability);
    }

    public boolean has(BossAura aura) {
        return auras.contains(aura);
    }

    /**
     * Players will pillar up, box themselves in, or dig a trench and trap the boss. No single layer
     * covers all of that, so all five are on by default and each is individually toggleable.
     */
    public record AntiCheese(boolean noBuildBubble, double noBuildRadius,
                             boolean antiCamp, double campHeight, int campSeconds,
                             boolean rangedFallback, int rangedAfterSeconds,
                             boolean stuckCheck, int stuckSeconds, double stuckDistance,
                             boolean leash, double leashDistance) {

        public static AntiCheese from(ConfigurationSection section) {
            if (section == null) {
                return defaults();
            }
            return new AntiCheese(
                    section.getBoolean("no_build_bubble.enabled", true),
                    section.getDouble("no_build_bubble.radius", 20.0),
                    section.getBoolean("anti_camp.enabled", true),
                    section.getDouble("anti_camp.height_above_ground", 5.0),
                    section.getInt("anti_camp.seconds", 4),
                    section.getBoolean("ranged_fallback.enabled", true),
                    section.getInt("ranged_fallback.after_seconds", 10),
                    section.getBoolean("stuck_check.enabled", true),
                    section.getInt("stuck_check.seconds", 10),
                    section.getDouble("stuck_check.min_movement", 2.0),
                    section.getBoolean("leash.enabled", true),
                    section.getDouble("leash.distance", 80.0));
        }

        public static AntiCheese defaults() {
            return new AntiCheese(true, 20.0, true, 5.0, 4, true, 10, true, 10, 2.0, true, 80.0);
        }
    }
}
