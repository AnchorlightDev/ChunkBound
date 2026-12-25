package dev.anchorlight.chunkbound.contribute;

import dev.anchorlight.chunkbound.shard.BorderShard;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.Dimension;
import dev.anchorlight.chunkbound.tier.GateManager;
import dev.anchorlight.chunkbound.tier.GateState;
import dev.anchorlight.chunkbound.tier.Requirement;
import dev.anchorlight.chunkbound.tier.StageTwo;
import dev.anchorlight.chunkbound.tier.Tier;
import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.stonelib.scaling.ScaledTarget;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Handing things in: what leaves the player's inventory, and what they are told.
 *
 * <p>The shard tests are the important half. A Border Shard opens a border tier, so the order of
 * operations around consuming one is the difference between a key and a wasted evening.
 */
class ContributionPostTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private World world;
    private ContributionManager contributions;
    private ContributionPost post;
    private BorderShard shards;
    private GateManager gates;
    private Player player;
    private PointsManager points;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);

        contributions = new ContributionManager(harness.plugin, harness.stateStore);
        contributions.load();
        post = new ContributionPost(harness.plugin, harness.stateStore);
        post.load();
        shards = new BorderShard(harness.plugin);
        gates = mock(GateManager.class);

        when(harness.plugin.contributions()).thenReturn(contributions);
        when(harness.plugin.contributionPost()).thenReturn(post);
        when(harness.plugin.shards()).thenReturn(shards);
        when(harness.plugin.gates()).thenReturn(gates);
        // Built before the stubbing, not inside it. Creating a mock or calling another mock
        // inside a thenReturn(...) leaves Mockito with an unfinished stub and fails every test in
        // the class with a message that points at the wrong line.
        points = mock(PointsManager.class);
        var ladder = new dev.anchorlight.chunkbound.tier.TierLadder(
                harness.configs, java.util.logging.Logger.getLogger("ContributionPostTest"));
        when(harness.plugin.points()).thenReturn(points);
        when(harness.plugin.ladder()).thenReturn(ladder);

        player = server.addPlayer();
        contributions.activate(tier());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static Tier tier() {
        return new Tier(0, "t0", "Test Tier", 64,
                new Requirement(List.of(
                        new Requirement.Need(Material.COBBLESTONE, 100, Dimension.OVERWORLD),
                        new Requirement.Need(Material.OAK_LOG, 50, Dimension.OVERWORLD))),
                ScaledTarget.Spec.fixed(100), StageTwo.SHARD, null, null, 1, -1.0);
    }

    private int held(Material material) {
        return ContributionManager.countHeld(player, material);
    }

    // ------------------------------------------------------------- hand-ins

    @Test
    void handingInRemovesExactlyWhatWasAccepted() {
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));

        post.handIn(player, Material.COBBLESTONE, 64);

        assertEquals(64, contributions.banked());
        assertEquals(0, held(Material.COBBLESTONE));
    }

    /**
     * Partial acceptance, from the inventory side. Taking the whole stack when only part of it is
     * wanted is the version of this bug that actually costs a player something.
     */
    @Test
    void handingInMoreThanIsWantedLeavesTheSurplus() {
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));
        post.handIn(player, Material.COBBLESTONE, 64);
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));

        post.handIn(player, Material.COBBLESTONE, 64);

        assertEquals(100, contributions.banked(), "the tier only wanted 100");
        assertEquals(28, held(Material.COBBLESTONE), "the surplus must stay with the player");
    }

    @Test
    void handingInMoreThanIsHeldTakesOnlyWhatIsHeld() {
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 10));

        post.handIn(player, Material.COBBLESTONE, 64);

        assertEquals(10, contributions.banked());
        assertEquals(0, held(Material.COBBLESTONE));
    }

    @Test
    void handingInSomethingUnwantedTakesNothing() {
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 16));

        post.handIn(player, Material.DIAMOND, 16);

        assertEquals(0, contributions.banked());
        assertEquals(16, held(Material.DIAMOND));
    }

    @Test
    void handingInEverythingTakesEveryWantedMaterialAndLeavesTheRest() {
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));
        player.getInventory().addItem(new ItemStack(Material.OAK_LOG, 32));
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));

        post.handInEverything(player);

        assertEquals(96, contributions.banked());
        assertEquals(0, held(Material.COBBLESTONE));
        assertEquals(0, held(Material.OAK_LOG));
        assertEquals(5, held(Material.DIAMOND), "unwanted items must be left alone");
    }

    @Test
    void handingInEverythingWithNothingUsefulTakesNothing() {
        player.getInventory().addItem(new ItemStack(Material.DIAMOND, 5));

        post.handInEverything(player);

        assertEquals(0, contributions.banked());
        assertEquals(5, held(Material.DIAMOND));
    }

    @Test
    void handingInWithNoActiveTierTakesNothing() {
        contributions.deactivate();
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));

        post.handIn(player, Material.COBBLESTONE, 64);

        assertEquals(64, held(Material.COBBLESTONE));
    }

    @Test
    void contributingPaysPointsPerUnit() {
        harness.tiersConfig.set("contribute.points_per_unit", 0.5);
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));

        post.handIn(player, Material.COBBLESTONE, 64);

        verify(points).add(player.getUniqueId(), 32);
    }

    @Test
    void aZeroRateMeansNoPointsAtAll() {
        harness.tiersConfig.set("contribute.points_per_unit", 0.0);
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 64));

        post.handIn(player, Material.COBBLESTONE, 64);

        verify(points, never()).add(any(), anyInt());
    }

    // ---------------------------------------------------------------- shards

    @Test
    void handingOverAShardWhenOneIsWantedConsumesExactlyOne() {
        when(gates.stageTwoState()).thenReturn(GateState.SHARD_AWAITED);
        when(gates.onShardHandedIn(player)).thenReturn(true);
        player.getInventory().setItemInMainHand(shards.item(3));

        post.handInShard(player);

        verify(gates).onShardHandedIn(player);
        assertEquals(2, shards.countHeld(player), "exactly one shard should be consumed");
    }

    /**
     * The ordering that matters: check, accept, then consume. A shard spent on a tier that was not
     * waiting for one is the worst bug in the item's life cycle.
     */
    @Test
    void aShardIsNotConsumedWhenNothingIsWaitingForOne() {
        when(gates.stageTwoState()).thenReturn(GateState.FILLING);
        player.getInventory().setItemInMainHand(shards.item());

        post.handInShard(player);

        verify(gates, never()).onShardHandedIn(any());
        assertEquals(1, shards.countHeld(player), "the shard must still be in their hand");
    }

    @Test
    void aShardIsNotConsumedWhenTheGateRefusesIt() {
        when(gates.stageTwoState()).thenReturn(GateState.SHARD_AWAITED);
        when(gates.onShardHandedIn(player)).thenReturn(false);
        player.getInventory().setItemInMainHand(shards.item());

        post.handInShard(player);

        assertEquals(1, shards.countHeld(player),
                "a refused hand-in must leave the shard with the player");
    }

    @Test
    void handingOverSomethingThatIsNotAShardDoesNothing() {
        when(gates.stageTwoState()).thenReturn(GateState.SHARD_AWAITED);
        player.getInventory().setItemInMainHand(new ItemStack(Material.AMETHYST_SHARD, 8));

        post.handInShard(player);

        verify(gates, never()).onShardHandedIn(any());
        assertEquals(8, player.getInventory().getItemInMainHand().getAmount());
    }

    // ------------------------------------------------------------- the post

    @Test
    void thePostIsRememberedAcrossARestart() {
        Location at = new Location(world, 12, 64, -7);
        post.setPost(at);

        ContributionPost reloaded = new ContributionPost(harness.plugin, harness.reopenState());
        reloaded.load();

        assertTrue(reloaded.isPost(at));
        assertEquals(12, reloaded.post().getBlockX());
        assertEquals(-7, reloaded.post().getBlockZ());
    }

    @Test
    void onlyTheExactBlockIsThePost() {
        post.setPost(new Location(world, 12, 64, -7));

        assertTrue(post.isPost(new Location(world, 12, 64, -7)));
        assertFalse(post.isPost(new Location(world, 13, 64, -7)));
        assertFalse(post.isPost(new Location(world, 12, 65, -7)));
        assertFalse(post.isPost(null));
    }

    @Test
    void clearingThePostLeavesNothingBehind() {
        post.setPost(new Location(world, 12, 64, -7));
        post.setPost(null);

        assertNull(post.post());
        assertFalse(post.isPost(new Location(world, 12, 64, -7)));
    }

    // ------------------------------------------------------------ reporting

    @Test
    void theWantedSummaryNamesWhatIsOutstanding() {
        String summary = post.wantedSummary();

        assertTrue(summary.contains("Cobblestone"), summary);
        assertTrue(summary.contains("Oak Log"), summary);
    }

    @Test
    void theWantedSummaryDropsMaterialsThatAreSatisfied() {
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 100));
        post.handIn(player, Material.COBBLESTONE, 100);

        String summary = post.wantedSummary();

        assertFalse(summary.contains("Cobblestone"), summary);
        assertTrue(summary.contains("Oak Log"), summary);
    }

    @Test
    void theWantedSummaryReadsSensiblyWhenNothingIsLeft() {
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 100));
        player.getInventory().addItem(new ItemStack(Material.OAK_LOG, 50));
        post.handInEverything(player);

        assertEquals("nothing", post.wantedSummary());
    }

    @Test
    void materialNamesAreMadeReadable() {
        assertEquals("Oak Log", ContributionPost.friendly(Material.OAK_LOG));
        assertEquals("Cobblestone", ContributionPost.friendly(Material.COBBLESTONE));
        assertEquals("Netherite Scrap", ContributionPost.friendly(Material.NETHERITE_SCRAP));
    }

    @Test
    void oneLinePerRequirementIsProduced() {
        assertEquals(2, post.wantedLines().size());
    }

    // ------------------------------------------------- renamed and tagged items

    private ItemStack renamed(Material material, int amount) {
        ItemStack stack = new ItemStack(material, amount);
        var meta = stack.getItemMeta();
        meta.displayName(net.kyori.adventure.text.Component.text("Mine"));
        stack.setItemMeta(meta);
        return stack;
    }

    /** One renamed stack used to be credited on every click and never removed. */
    @Test
    void aRenamedStackIsNeitherCreditedNorTaken() {
        player.getInventory().addItem(renamed(Material.COBBLESTONE, 64));

        post.handIn(player, Material.COBBLESTONE, 64);
        post.handInEverything(player);

        assertEquals(0, contributions.banked(), "credit without removal fills a tier for free");
        assertEquals(64, player.getInventory().getItem(0).getAmount());
        verify(points, never()).add(any(), anyInt());
    }

    @Test
    void onlyThePlainPartOfAMixedInventoryIsCredited() {
        player.getInventory().addItem(renamed(Material.COBBLESTONE, 64));
        player.getInventory().addItem(new ItemStack(Material.COBBLESTONE, 10));

        post.handIn(player, Material.COBBLESTONE, 64);

        assertEquals(10, contributions.banked());
        assertEquals(0, held(Material.COBBLESTONE));
    }
}
