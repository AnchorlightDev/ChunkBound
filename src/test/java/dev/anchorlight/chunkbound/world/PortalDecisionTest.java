package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.challenge.ChallengeManager;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.TierLadder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The End route decision.
 *
 * <p>Acceptance test 4, as a unit test. The failure this guards against is specific and nasty: a
 * restart that searches again, reaches a different conclusion, and leaves two portal rooms in the
 * world - one of which nothing is watching.
 *
 * <p>MockBukkit does not implement structure search, so these tests exercise the fallback branch.
 * That is the branch the idempotency bug would live in anyway, since it is the one that writes to
 * the world.
 */
class PortalDecisionTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private World world;
    private PortalDecision portal;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");

        harness = new PluginHarness(tempDir);
        harness.tiersConfig.set("tiers", List.of(
                Map.of("id", "last", "diameter", 1000, "stage_two", "SHARD",
                        "requirement", Map.of("overworld", Map.of("COBBLESTONE", 10)))));

        TierLadder ladder = new TierLadder(harness.configs, harness.plugin.getLogger());
        ladder.reload();

        when(harness.plugin.overworld()).thenReturn(world);
        when(harness.plugin.hubLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(harness.plugin.ladder()).thenReturn(ladder);
        when(harness.plugin.challenges()).thenReturn(mock(ChallengeManager.class));

        portal = new PortalDecision(harness.plugin, harness.stateStore);
        portal.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PortalDecision reload() {
        PortalDecision reloaded = new PortalDecision(harness.plugin, harness.reopenState());
        reloaded.load();
        return reloaded;
    }

    // -------------------------------------------------------------- deciding

    @Test
    void nothingIsDecidedUntilItIsAskedFor() {
        assertFalse(portal.decided());
        assertEquals(PortalDecision.Route.UNDECIDED, portal.route());
        assertEquals(null, portal.centre());
    }

    @Test
    void decidingPlacesARoomAndRecordsWhereItIs() {
        portal.decideIfNeeded();

        assertTrue(portal.decided());
        assertEquals(PortalDecision.Route.PLACED_ROOM, portal.route());
        assertNotNull(portal.centre());
        assertEquals(world, portal.centre().getWorld());
    }

    @Test
    void thePlacedRoomActuallyHasTwelveFrames() {
        portal.decideIfNeeded();

        PortalRoom room = new PortalRoom(harness.plugin);
        assertEquals(12, room.framesAt(portal.centre()));
        assertTrue(room.problemsAt(portal.centre()).isEmpty(),
                "a freshly placed room should validate clean");
    }

    @Test
    void theRoomIsPlacedOutTowardTheFinalRingNotOnTopOfTheHub() {
        portal.decideIfNeeded();

        Location centre = portal.centre();
        double distance = Math.hypot(centre.getX(), centre.getZ());
        // distance_fraction defaults to 0.75 of a 500-block final radius.
        assertTrue(distance > 100, "the portal should not be reachable at the start (was " + distance + ")");
        assertTrue(distance <= 500, "the portal must be inside the final ring (was " + distance + ")");
    }

    // ------------------------------------------------------------ idempotency

    /** The headline: a restart must not search again and must not place a second room. */
    @Test
    void aRestartDoesNotPlaceASecondRoom() {
        portal.decideIfNeeded();
        Location first = portal.centre();

        // Drop a marker inside the room. Rebuilding clears the interior to air, so if the marker
        // survives, nothing was rebuilt.
        Location marker = first.clone().add(0, 2, 0);
        world.getBlockAt(marker).setType(Material.GOLD_BLOCK);

        PortalDecision afterRestart = reload();
        afterRestart.decideIfNeeded();

        assertEquals(PortalDecision.Route.PLACED_ROOM, afterRestart.route());
        assertEquals(first, afterRestart.centre(), "the coordinate must not move on a restart");
        assertEquals(Material.GOLD_BLOCK, world.getBlockAt(marker).getType(),
                "the room was rebuilt on restart - that is a second placement");
    }

    @Test
    void decidingTwiceInOneSessionIsAlsoANoOp() {
        portal.decideIfNeeded();
        Location first = portal.centre();

        Location marker = first.clone().add(0, 2, 0);
        world.getBlockAt(marker).setType(Material.GOLD_BLOCK);
        portal.decideIfNeeded();

        assertEquals(first, portal.centre());
        assertEquals(Material.GOLD_BLOCK, world.getBlockAt(marker).getType());
    }

    @Test
    void theDecisionSurvivesARestartIntact() {
        portal.decideIfNeeded();
        Location expected = portal.centre();

        PortalDecision afterRestart = reload();

        assertTrue(afterRestart.decided());
        assertEquals(expected, afterRestart.centre());
        assertEquals(PortalDecision.Route.PLACED_ROOM, afterRestart.route());
    }

    // ------------------------------------------------------ eyes and rebuilds

    @Test
    void rebuildingByHandPreservesEyesAlreadyInserted() {
        portal.decideIfNeeded();
        Location centre = portal.centre();
        PortalRoom room = new PortalRoom(harness.plugin);

        // Insert an eye, as a player would.
        Location frame = centre.clone().add(-1, 0, -2);
        var block = world.getBlockAt(frame);
        if (block.getBlockData() instanceof org.bukkit.block.data.type.EndPortalFrame data) {
            data.setEye(true);
            block.setBlockData(data, false);
        }
        assertEquals(1, room.eyesPlacedAt(centre));

        assertTrue(portal.placeNow(), "staff repair should work on a placed room");

        assertEquals(1, room.eyesPlacedAt(centre),
                "a staff repair must not undo the community's progress");
        assertEquals(12, room.framesAt(centre));
    }

    // ------------------------------------------------------------------ reset

    @Test
    void resettingAllowsANewDecision() {
        portal.decideIfNeeded();
        assertTrue(portal.decided());

        portal.reset();

        assertFalse(portal.decided());
        assertEquals(PortalDecision.Route.UNDECIDED, portal.route());
        assertFalse(reload().decided(), "the reset must persist");
    }

    @Test
    void aDecisionWhoseWorldHasGoneIsTreatedAsUndecided() {
        portal.decideIfNeeded();
        assertTrue(portal.decided());

        var store = harness.reopenState();
        store.set("portal.world", "a_world_that_does_not_exist");
        store.save();

        PortalDecision reloaded = new PortalDecision(harness.plugin, store);
        reloaded.load();

        assertFalse(reloaded.decided(),
                "a route pointing at a missing world must not be trusted");
    }

    // -------------------------------------------------------------- reporting

    @Test
    void describeReadsSensiblyBeforeAndAfter() {
        assertEquals("undecided", portal.describe());

        portal.decideIfNeeded();

        assertNotEquals("undecided", portal.describe());
        assertTrue(portal.describe().contains("PLACED_ROOM"));
    }

    @Test
    void validatingAnUndecidedRouteDoesNotThrow() {
        portal.validateAndLog();
    }

    @Test
    void aFixedCoordinateIsHonouredWhenAskedFor() {
        harness.mainConfig.set("portal_room.use_fixed_coordinate", true);
        harness.mainConfig.set("portal_room.x", 123);
        harness.mainConfig.set("portal_room.y", 30);
        harness.mainConfig.set("portal_room.z", 456);

        portal.decideIfNeeded();

        assertEquals(123, portal.centre().getBlockX());
        assertEquals(30, portal.centre().getBlockY());
        assertEquals(456, portal.centre().getBlockZ());
    }

    // ------------------------------------------------------------ the frame goal

    /** In an adopted stronghold the listener is the only thing that can move this goal. */
    @Test
    void usingAFrameCountsEveryEyeInItsPortal() {
        ChallengeManager challenges = harness.plugin.challenges();
        var goal = mock(dev.anchorlight.chunkbound.challenge.ChallengeDefs.ServerGoal.class);
        when(goal.id()).thenReturn("the_frames");
        when(goal.type()).thenReturn(
                dev.anchorlight.chunkbound.challenge.ChallengeDefs.GoalType.END_FRAMES_FILLED);
        when(challenges.serverGoals()).thenReturn(List.of(goal));
        when(challenges.progress("the_frames")).thenReturn(1);
        var player = java.util.UUID.randomUUID();

        // Opposite corners of one portal, nowhere near any decided coordinate.
        for (int[] at : new int[][]{{700, 698}, {704, 702}, {700, 700}}) {
            var block = world.getBlockAt(at[0], 40, at[1]);
            block.setType(Material.END_PORTAL_FRAME);
            var data = (org.bukkit.block.data.type.EndPortalFrame) block.getBlockData();
            data.setEye(true);
            block.setBlockData(data);
        }

        portal.onFrameUsed(world.getBlockAt(700, 40, 698), player);

        org.mockito.Mockito.verify(challenges).contribute("the_frames", player, 2);
    }

    @Test
    void structureSearchesAreAskedForInChunks() {
        assertEquals(45, StructureGuarantee.searchRadiusChunks(720));
        assertEquals(1, StructureGuarantee.searchRadiusChunks(8));
        assertEquals(2, StructureGuarantee.searchRadiusChunks(17));
    }
}
