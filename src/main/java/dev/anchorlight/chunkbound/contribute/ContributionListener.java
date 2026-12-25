package dev.anchorlight.chunkbound.contribute;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * The physical way to contribute: a Contribution Post at the hub.
 *
 * <p>Right-clicking the post with a stack hands that stack in; right-clicking empty-handed hands
 * in everything useful the player is carrying. The command does the same thing and is the reliable
 * path, but a block people can walk up to is what makes contributing feel like part of the world
 * rather than part of the UI.
 *
 * <p>The post is a single persisted location, not "any barrel". The hub places it and staff can
 * move it with {@code /chunkbound post set}. Making every container of a type into a turn-in point
 * means somebody's storage barrel silently eats their cobblestone.
 */
public final class ContributionListener implements Listener {

    private final ChunkBoundPlugin plugin;

    public ContributionListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK
                || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !plugin.contributionPost().isPost(block.getLocation())) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();

        if (!plugin.schedule().live()) {
            plugin.messages().sendNamed(player, "contribute.not_live");
            return;
        }
        var held = player.getInventory().getItemInMainHand();

        // A shard is handed over at the post, not dropped or right-clicked into the air. Requiring
        // a deliberate trip to a known block is what stops the item that opens a border tier being
        // spent by a misclick.
        if (plugin.shards().is(held)) {
            plugin.contributionPost().handInShard(player);
            return;
        }
        if (!plugin.contributions().active()) {
            plugin.messages().sendNamed(player, "contribute.no_active_tier");
            return;
        }
        if (held.getType() == Material.AIR) {
            plugin.contributionPost().handInEverything(player);
        } else {
            plugin.contributionPost().handIn(player, held.getType(), held.getAmount());
        }
    }

    /**
     * Stops the post and the hub platform being broken by anyone but staff.
     *
     * <p>A turn-in point that a player can accidentally mine is a turn-in point that will be
     * accidentally mined, most likely during the one tier where it matters.
     */
    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Location location = event.getBlock().getLocation();
        boolean post = plugin.contributionPost().isPost(location);
        boolean platform = plugin.hubBuilding().isPlatform(location);
        if (!post && !platform) {
            return;
        }
        if (event.getPlayer().hasPermission("chunkbound.admin")) {
            // Staff keep the ability to take the hub apart, but silently letting it happen is how
            // an event ends up with a turn-in point nobody can click and nobody noticed breaking.
            plugin.getLogger().warning("STAFF: " + event.getPlayer().getName() + " broke the "
                    + (post ? "contribution post" : "hub platform") + ". It will be put back on"
                    + " the next upkeep tick; use /chunkbound post set to move it properly.");
            return;
        }
        event.setCancelled(true);
        plugin.messages().sendNamed(event.getPlayer(),
                post ? "contribute.post_protected" : "contribute.platform_protected");
    }
}
