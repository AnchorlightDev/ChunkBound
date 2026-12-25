package dev.anchorlight.chunkbound.util;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * A crude gear score, used to weight who a boss comes after.
 *
 * <p>Deliberately crude: it exists to tell "kitted out in enchanted diamond" apart from "punching
 * things in a shirt", not to model combat. Precision would buy nothing - the score only feeds a
 * weighted random pick.
 *
 * <p>Kept local rather than moved to StoneLib. It looks generic, but the tier weights encode an
 * opinion about how much better diamond is than iron <em>for the purpose of deciding who a boss
 * hunts</em>, and that opinion is tied to this event's difficulty curve. A shared library shipping
 * these numbers would be shipping a balance decision that every consumer silently inherits, which
 * is worse than each plugin having its own small copy.
 */
public final class Gear {

    private Gear() {
    }

    /**
     * Armour material, weapon and enchantment levels, each weighted and then summed. At least 1 for
     * any player, so an unequipped one can still be chosen - just rarely.
     */
    public static double score(Player player) {
        if (player == null) {
            return 0;
        }
        double score = 1;
        var equipment = player.getInventory();
        for (ItemStack piece : equipment.getArmorContents()) {
            score += armourValue(piece);
            score += enchantmentValue(piece);
        }
        ItemStack hand = equipment.getItemInMainHand();
        score += weaponValue(hand);
        score += enchantmentValue(hand);
        return score;
    }

    private static double armourValue(ItemStack piece) {
        if (piece == null || piece.getType() == Material.AIR) {
            return 0;
        }
        String name = piece.getType().name();
        double tier = tierOf(name);
        // Chestplates and leggings carry most of the protection, so weight by slot roughly.
        double slot = name.endsWith("_CHESTPLATE") ? 1.4
                : name.endsWith("_LEGGINGS") ? 1.2
                : name.endsWith("_HELMET") || name.endsWith("_BOOTS") ? 1.0 : 0;
        return tier * slot;
    }

    private static double weaponValue(ItemStack hand) {
        if (hand == null || hand.getType() == Material.AIR) {
            return 0;
        }
        String name = hand.getType().name();
        if (name.endsWith("_SWORD") || name.endsWith("_AXE")) {
            return tierOf(name) * 2.0;
        }
        if (name.equals("BOW") || name.equals("CROSSBOW") || name.equals("TRIDENT")) {
            return 6.0;
        }
        return 0;
    }

    private static double tierOf(String materialName) {
        if (materialName.startsWith("NETHERITE_")) {
            return 6;
        }
        if (materialName.startsWith("DIAMOND_")) {
            return 5;
        }
        if (materialName.startsWith("IRON_")) {
            return 3;
        }
        if (materialName.startsWith("CHAINMAIL_")) {
            return 2.5;
        }
        if (materialName.startsWith("GOLDEN_")) {
            return 2;
        }
        if (materialName.startsWith("STONE_")) {
            return 1.5;
        }
        if (materialName.startsWith("LEATHER_") || materialName.startsWith("WOODEN_")) {
            return 1;
        }
        return 0;
    }

    /**
     * Enchantment levels, with Sharpness and Protection counting double. Enough that a Sharpness V
     * iron sword outscores a plain diamond one.
     */
    private static double enchantmentValue(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) {
            return 0;
        }
        double total = 0;
        for (var entry : item.getEnchantments().entrySet()) {
            Enchantment enchantment = entry.getKey();
            double weight = enchantment.equals(Enchantment.SHARPNESS)
                    || enchantment.equals(Enchantment.PROTECTION) ? 1.5 : 0.75;
            total += entry.getValue() * weight;
        }
        return total;
    }
}
