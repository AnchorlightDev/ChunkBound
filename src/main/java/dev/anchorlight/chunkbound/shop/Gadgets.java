package dev.anchorlight.chunkbound.shop;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.stonelib.ItemBuilder;
import dev.anchorlight.stonelib.message.MiniMessages;
import dev.anchorlight.stonelib.sound.Sounds;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Single-use gadgets.
 *
 * <p>Each is one item, consumed on use, identified by a persistent tag rather than by its display
 * name.
 *
 * <p><strong>None of them damage the world, and that property is load-bearing.</strong> The
 * "Unstable Charge" is an explicit radius-damage pass, not a real explosion - there is no
 * block-break path to get wrong. The terrain inside the border <em>is</em> the resource supply for
 * the next tier, so a bought explosive that cratered it would not merely be ugly, it would let one
 * hoarded balance damage everybody else's route to the next expansion. If a gadget is added
 * later, keep this property.
 */
public final class Gadgets {

    /** Tag on a gadget item naming which gadget it is. */
    private static final String GADGET_KEY = "gadget";

    public enum Gadget {

        /** Launches everything nearby away from you. */
        KNOCKBACK(Material.PISTON, "Shove"),
        /** Throws you where you are looking. */
        GRAPPLE(Material.FISHING_ROD, "Grappling Hook"),
        /** Damage, no world destruction. */
        SAFE_TNT(Material.TNT, "Unstable Charge"),
        /** Swaps position with a player you are looking at. */
        SWAP(Material.ENDER_PEARL, "Position Swap"),
        /** A few seconds of invisibility. */
        VANISH(Material.GLASS_BOTTLE, "Brief Absence");

        private final Material icon;
        private final String label;

        Gadget(Material icon, String label) {
            this.icon = icon;
            this.label = label;
        }

        public Material icon() {
            return icon;
        }

        public String label() {
            return label;
        }

        static Gadget parseName(String raw) {
            if (raw == null) {
                return null;
            }
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    private final ChunkBoundPlugin plugin;
    private final NamespacedKey key;

    public Gadgets(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, GADGET_KEY);
    }

    public NamespacedKey key() {
        return key;
    }

    public Gadget parse(String raw) {
        return Gadget.parseName(raw);
    }

    private ConfigurationSection config() {
        var section = plugin.configs().shop().getConfigurationSection("gadgets");
        return section == null ? plugin.configs().shop().createSection("gadgets") : section;
    }

    /**
     * What the gadget does, as configured lore lines.
     *
     * <p>Read by the shop menu as well as by the item, so the shelf and the thing on it cannot
     * disagree. The alternative was a second copy of each description in {@code shop.yml} as entry
     * lore, which would have drifted the first time one of the numbers above it changed.
     */
    public List<Component> lore(Gadget gadget) {
        List<Component> lore = new ArrayList<>();
        for (String line : config().getStringList(gadget.name().toLowerCase(Locale.ROOT) + ".lore")) {
            lore.add(MiniMessages.parse(line).decoration(TextDecoration.ITALIC, false));
        }
        return lore;
    }

    /** Builds the item a player receives when they buy a gadget. */
    public ItemStack item(Gadget gadget) {
        List<Component> lore = new ArrayList<>(lore(gadget));
        lore.add(MiniMessages.parse(plugin.messages().raw("shop.gadget_single_use"))
                .decoration(TextDecoration.ITALIC, false));

        return ItemBuilder.of(gadget.icon())
                .name(MiniMessages.parse(plugin.messages().raw("shop.gadget_name"),
                                "name", gadget.label())
                        .decoration(TextDecoration.ITALIC, false))
                .lore(lore)
                .tag(key, gadget.name())
                .hideDetails()
                .build();
    }

    /** The gadget an item is, or null. */
    public Gadget gadgetOf(ItemStack item) {
        return Gadget.parseName(ItemBuilder.tagOf(item, key));
    }

    /** Uses a gadget. Returns true if it fired, in which case the caller consumes the item. */
    public boolean use(Player player, Gadget gadget) {
        return switch (gadget) {
            case KNOCKBACK -> knockback(player);
            case GRAPPLE -> grapple(player);
            case SAFE_TNT -> safeTnt(player);
            case SWAP -> swap(player);
            case VANISH -> vanish(player);
        };
    }

    private boolean knockback(Player player) {
        double radius = config().getDouble("knockback.radius", 6.0);
        double strength = config().getDouble("knockback.strength", 1.6);
        int pushed = 0;
        for (Entity entity : player.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof LivingEntity living) || living.equals(player)) {
                continue;
            }
            Vector away = living.getLocation().toVector().subtract(player.getLocation().toVector());
            // Standing on the same spot gives no direction to push in, so use the player's facing.
            if (away.lengthSquared() < 0.01) {
                away = player.getLocation().getDirection().clone();
            }
            living.setVelocity(away.normalize().multiply(strength).setY(0.45));
            pushed++;
        }
        player.getWorld().spawnParticle(Particle.SWEEP_ATTACK, player.getLocation().add(0, 1, 0),
                20, radius / 3, 0.6, radius / 3, 0.01);
        Sounds.atLocation("entity.player.attack.sweep", player.getLocation(), 1.0f, 0.8f);
        plugin.messages().sendNamedActionBar(player, "shop.gadget_knockback", "count", pushed);
        return true;
    }

    private boolean grapple(Player player) {
        double strength = config().getDouble("grapple.strength", 1.5);
        Vector direction = player.getLocation().getDirection().normalize().multiply(strength);
        // A little lift, so it throws rather than dragging along the ground.
        direction.setY(Math.max(direction.getY(), config().getDouble("grapple.min_lift", 0.6)));
        player.setVelocity(direction);
        Sounds.atLocation("entity.fishing_bobber.throw", player.getLocation(), 1.0f, 1.2f);
        return true;
    }

    /**
     * Damage without world destruction.
     *
     * <p>An explicit radius-damage pass rather than a real explosion, so there is no block-break
     * path to get wrong - not "an explosion with block damage disabled", which is one config
     * mistake away from cratering the map.
     */
    private boolean safeTnt(Player player) {
        double radius = config().getDouble("safe_tnt.radius", 5.0);
        double damage = config().getDouble("safe_tnt.damage", 8.0);
        int delay = Math.max(0, config().getInt("safe_tnt.fuse_ticks", 40));
        Location at = player.getLocation().clone();

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            org.bukkit.World world = at.getWorld();
            if (world == null) {
                return;
            }
            world.spawnParticle(Particle.EXPLOSION, at.clone().add(0, 1, 0), 8, 1.5, 1.0, 1.5, 0.01);
            Sounds.atLocation("entity.generic.explode", at, 1.4f, 1.0f);
            for (Entity entity : world.getNearbyEntities(at, radius, radius, radius)) {
                if (!(entity instanceof LivingEntity living)) {
                    continue;
                }
                // Falls off with distance, so standing at the edge is survivable.
                double distance = living.getLocation().distance(at);
                double scaled = damage * Math.max(0.0, 1.0 - distance / radius);
                if (scaled > 0) {
                    living.damage(scaled);
                }
            }
        }, delay);
        Sounds.atLocation("entity.tnt.primed", at, 1.0f, 1.0f);
        plugin.messages().sendNamedActionBar(player, "shop.gadget_tnt_armed", "seconds", delay / 20);
        return true;
    }

    private boolean swap(Player player) {
        double range = config().getDouble("swap.range", 40.0);
        Player target = lookingAt(player, range);
        if (target == null) {
            plugin.messages().sendNamedActionBar(player, "shop.gadget_swap_no_target");
            return false;
        }
        Location mine = player.getLocation().clone();
        Location theirs = target.getLocation().clone();
        player.teleport(theirs);
        target.teleport(mine);
        Sounds.atLocation("entity.enderman.teleport", mine, 1.0f, 1.0f);
        Sounds.atLocation("entity.enderman.teleport", theirs, 1.0f, 1.0f);
        plugin.messages().sendNamed(Bukkit.getServer(), "shop.gadget_swapped",
                "player", player.getName(), "target", target.getName());
        return true;
    }

    /** The player nearest to the buyer's line of sight, so it is aimed rather than random. */
    private Player lookingAt(Player player, double range) {
        Vector direction = player.getLocation().getDirection().normalize();
        Player best = null;
        double bestDot = config().getDouble("swap.min_aim", 0.97);
        for (Player candidate : player.getWorld().getPlayers()) {
            if (candidate.equals(player)) {
                continue;
            }
            Vector toward = candidate.getLocation().toVector()
                    .subtract(player.getLocation().toVector());
            if (toward.length() > range || toward.lengthSquared() < 0.01) {
                continue;
            }
            // 1.0 means looking straight at them, 0 means they are off to the side.
            double dot = toward.normalize().dot(direction);
            if (dot > bestDot) {
                bestDot = dot;
                best = candidate;
            }
        }
        return best;
    }

    private boolean vanish(Player player) {
        int seconds = Math.max(1, config().getInt("vanish.seconds", 8));
        player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY,
                seconds * 20, 0, false, false, true));
        Sounds.atLocation("entity.illusioner.mirror_move", player.getLocation(), 1.0f, 1.0f);
        plugin.messages().sendNamedActionBar(player, "shop.gadget_vanish", "seconds", seconds);
        return true;
    }
}
