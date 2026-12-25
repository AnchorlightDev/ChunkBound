package dev.anchorlight.chunkbound.challenge;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.CustomTrigger;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.GoalType;
import dev.anchorlight.chunkbound.challenge.ChallengeDefs.TimedType;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.PortalCreateEvent;

/**
 * Turns ordinary play into challenge progress.
 *
 * <p>Two of these matter beyond their own challenge. Lighting a Nether portal latches the
 * dimension gate that decides whether a tier may ask for Nether materials, and placing an end
 * portal frame feeds the frame-count goal wherever the portal actually is - see
 * {@code PortalDecision} for why "wherever it actually is" is the important part.
 */
public final class ChallengeListener implements Listener {

    private final ChunkBoundPlugin plugin;

    public ChallengeListener(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean live() {
        return plugin.schedule().live();
    }

    @EventHandler(ignoreCancelled = true)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        if (!live()) {
            return;
        }
        plugin.challenges().onAdvancement(event.getPlayer(),
                event.getAdvancement().getKey().toString());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!live()) {
            return;
        }
        Player player = event.getPlayer();
        plugin.challenges().contribute(goalIdOf(GoalType.BLOCKS_PLACED),
                player.getUniqueId(), 1);
        plugin.challenges().progressTimed(TimedType.BLOCKS_PLACED, player, 1);

        if (event.getBlockPlaced().getType() == Material.END_PORTAL_FRAME) {
            // Player-placed frames register wherever they are, which is the whole point: the
            // frame goal must not be pinned to a configured coordinate that players may not be
            // using.
            plugin.portal().onFramePlaced(event.getBlockPlaced().getLocation());
        }
    }

    /**
     * Lighting a Nether portal.
     *
     * <p>Latched centrally on {@code DimensionState} rather than only counted as a goal, because
     * the tier ladder's resource mix gates on it and needs one unambiguous answer.
     */
    @EventHandler(ignoreCancelled = true)
    public void onPortalCreate(PortalCreateEvent event) {
        if (!live() || event.getReason() != PortalCreateEvent.CreateReason.FIRE) {
            return;
        }
        Player lighter = event.getEntity() instanceof Player player ? player : null;
        plugin.challenges().contribute(goalIdOf(GoalType.NETHER_PORTAL_LIT),
                lighter == null ? null : lighter.getUniqueId(), 1);
        // Remembered here because this is the only moment anything knows where a portal is -
        // nothing in Minecraft indexes them, and searching a border for portal blocks later is
        // thousands of chunks of work. See NetherPortals.
        // Overworld ones only: a breach through a portal lit inside the Nether would spill mobs
        // into the wrong dimension.
        if (event.getWorld().getEnvironment() == World.Environment.NORMAL) {
            event.getBlocks().stream()
                    .filter(state -> state.getType() == Material.NETHER_PORTAL)
                    .findFirst()
                    .ifPresent(state -> plugin.netherPortals().remember(state.getLocation()));
        }
        if (plugin.dimensions().reachNether()) {
            plugin.messages().sendNamed(org.bukkit.Bukkit.getServer(), "dimension.nether_reached");
        }
    }

    /**
     * Setting foot in the End.
     *
     * <p>The End half of the dimension gate. Without it the End materials written into the late
     * tiers could never be asked for, whatever the community had reached.
     */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        if (!live() || event.getPlayer().getWorld().getEnvironment()
                != World.Environment.THE_END) {
            return;
        }
        if (plugin.dimensions().reachEnd()) {
            plugin.messages().sendNamed(org.bukkit.Bukkit.getServer(), "dimension.end_reached");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!live() || event.getClickedBlock() == null) {
            return;
        }
        if (event.getClickedBlock().getType() == Material.END_PORTAL_FRAME) {
            // An eye going in is checked a tick later, once the block state has actually changed.
            org.bukkit.Bukkit.getScheduler().runTask(plugin,
                    () -> plugin.portal().onFrameUsed(event.getClickedBlock(),
                            event.getPlayer().getUniqueId()));
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (!live()) {
            return;
        }
        Player killer = event.getEntity().getKiller();
        if (killer == null) {
            return;
        }
        plugin.challenges().progressTimed(TimedType.MOB_KILLS, killer, 1);
        plugin.villages().onMobKilled(killer, event.getEntityType());

        if (plugin.worldEvents() != null && plugin.worldEvents().bloodMoonActive()) {
            plugin.challenges().contribute(goalIdOf(GoalType.MOB_KILLS_BLOOD_MOON),
                    killer.getUniqueId(), 1);
        }
        if (event.getEntityType() == EntityType.ENDERMAN) {
            plugin.challenges().onCustomTrigger(killer, CustomTrigger.ENDERMAN_KILL, 1);
        }
        Material weapon = killer.getInventory().getItemInMainHand().getType();
        if (weapon == Material.WOODEN_SWORD) {
            plugin.challenges().progressTimed(TimedType.KILL_WITH_WOODEN_SWORD, killer, 1);
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!live()) {
            return;
        }
        plugin.challenges().failTimed(TimedType.NO_DEATHS);
        plugin.challenges().onCustomTrigger(event.getEntity(), CustomTrigger.DEATHS,
                plugin.points().deaths(event.getEntity().getUniqueId()));
    }

    /**
     * Polled solo triggers that have no event of their own.
     *
     * <p>Called from the plugin upkeep tick rather than given a listener, because "is wearing full
     * iron" and "is carrying a blaze rod in the Overworld" are states, not moments.
     */
    public void pollStateTriggers() {
        if (!live()) {
            return;
        }
        for (Player player : org.bukkit.Bukkit.getOnlinePlayers()) {
            if (ChallengeManager.fullIron(player)) {
                plugin.challenges().onCustomTrigger(player, CustomTrigger.FULL_IRON_ARMOUR, 1);
            }
            if (player.getWorld().getEnvironment() == World.Environment.NORMAL
                    && player.getInventory().contains(Material.BLAZE_ROD)) {
                plugin.challenges().onCustomTrigger(player,
                        CustomTrigger.BLAZE_ROD_IN_OVERWORLD, 1);
            }
            plugin.challenges().onCustomTrigger(player, CustomTrigger.UNITS_CONTRIBUTED,
                    plugin.contributions().lifetimeOf(player.getUniqueId()));
        }
    }

    /** The first configured goal of a type, so listeners need not hard-code goal ids. */
    private String goalIdOf(GoalType type) {
        for (var goal : plugin.challenges().serverGoals()) {
            if (goal.type() == type) {
                return goal.id();
            }
        }
        return null;
    }
}
