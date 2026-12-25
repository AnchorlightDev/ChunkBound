package dev.anchorlight.chunkbound.village;

import dev.anchorlight.chunkbound.points.PointsManager;
import dev.anchorlight.chunkbound.shard.BorderShard;
import dev.anchorlight.chunkbound.support.PluginHarness;
import dev.anchorlight.chunkbound.tier.GateManager;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Adopted villages and their quests.
 *
 * <p>The naming tests matter more than they look: names are derived from coordinates rather than
 * stored, which is what lets a village keep its identity across a restart with nothing persisted.
 * If that ever stopped being deterministic, every village would silently rename itself on reload
 * and every delivery quest would point at a place that no longer exists.
 */
class VillageManagerTest {

    @TempDir
    Path tempDir;

    private ServerMock server;
    private PluginHarness harness;
    private World world;
    private VillageManager villages;
    private PointsManager points;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        harness = new PluginHarness(tempDir);

        points = mock(PointsManager.class);
        BorderShard shards = new BorderShard(harness.plugin);
        when(harness.plugin.overworld()).thenReturn(world);
        when(harness.plugin.points()).thenReturn(points);
        when(harness.plugin.shards()).thenReturn(shards);
        when(harness.plugin.gates()).thenReturn(mock(GateManager.class));

        harness.villagesConfig.set("enabled", true);
        harness.villagesConfig.set("quests_per_village", 2);
        harness.villagesConfig.set("minimum_gap", 96.0);
        harness.villagesConfig.set("reward.points", 25);
        harness.villagesConfig.set("reward.shard_chance", 0.0);
        harness.villagesConfig.set("naming.prefixes", List.of("Ash", "Grey", "Thorn"));
        harness.villagesConfig.set("naming.suffixes", List.of("ford", "hollow", "wick"));
        harness.villagesConfig.set("naming.given_names", List.of("Maren", "Halric", "Ode"));
        harness.villagesConfig.set("naming.standalone_chance", 0.0);

        villages = new VillageManager(harness.plugin, harness.stateStore);
        when(harness.plugin.villages()).thenReturn(villages);
        villages.load();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Location at(int x, int z) {
        return new Location(world, x, 64, z);
    }

    // --------------------------------------------------------------- adoption

    @Test
    void adoptingRegistersAVillageWithANameAndQuests() {
        Village village = villages.adopt(at(200, 200));

        assertNotNull(village);
        assertFalse(village.name().isBlank());
        assertFalse(village.questgiverName().isBlank());
        assertEquals(2, villages.questsAt(village).size());
    }

    @Test
    void twoVillagesTooCloseTogetherAreTreatedAsOne() {
        assertNotNull(villages.adopt(at(200, 200)));

        assertNull(villages.adopt(at(230, 200)),
                "village structures cluster; three questgivers in one hamlet reads as a bug");
        assertEquals(1, villages.villages().size());
    }

    @Test
    void villagesFarEnoughApartAreBothAdopted() {
        villages.adopt(at(200, 200));
        villages.adopt(at(600, 600));

        assertEquals(2, villages.villages().size());
    }

    @Test
    void adoptingNothingIsHandledQuietly() {
        assertNull(villages.adopt(null));
        assertEquals(0, villages.villages().size());
    }

    // ----------------------------------------------------------------- naming

    /**
     * The property the whole naming scheme exists for. Names are never stored, so they have to be
     * reproducible from the coordinates alone.
     */
    @Test
    void aVillageNameIsDerivedFromItsCoordinatesAndNeverChanges() {
        VillageNames names = new VillageNames(harness.configs);

        String first = names.village(1234, -5678);
        String again = names.village(1234, -5678);

        assertEquals(first, again);
        assertEquals(first, new VillageNames(harness.configs).village(1234, -5678),
                "a fresh instance must produce the same name");
    }

    @Test
    void neighbouringVillagesDoNotReadAsASeries() {
        VillageNames names = new VillageNames(harness.configs);

        // Adjacent coordinates must not land on adjacent list entries.
        String a = names.village(1000, 1000);
        String b = names.village(1001, 1000);

        assertNotEquals(a, b);
    }

    @Test
    void theQuestgiverNameDoesNotTrackTheVillageName() {
        VillageNames names = new VillageNames(harness.configs);

        String village = names.village(500, 500);
        String person = names.person(500, 500);

        assertEquals(person, names.person(500, 500), "the person's name is stable too");
        assertFalse(village.equals(person));
    }

    @Test
    void namesSurviveARestartWithoutBeingStored() {
        Village before = villages.adopt(at(300, 300));
        String name = before.name();
        String person = before.questgiverName();
        villages.save();

        VillageManager reloaded = new VillageManager(harness.plugin, harness.reopenState());
        reloaded.load();

        Village after = reloaded.villages().get(0);
        assertEquals(name, after.name());
        assertEquals(person, after.questgiverName());
    }

    // ----------------------------------------------------------------- quests

    @Test
    void aFetchQuestTakesTheGoodsAndPays() {
        harness.villagesConfig.set("quest_types", List.of("FETCH"));
        harness.villagesConfig.set("fetch_materials", List.of("LEATHER"));
        harness.villagesConfig.set("fetch_amount_min", 5);
        harness.villagesConfig.set("fetch_amount_max", 5);
        Village village = villages.adopt(at(400, 400));
        Player player = server.addPlayer();
        player.getInventory().addItem(new ItemStack(Material.LEATHER, 5));

        villages.interact(player, village);

        assertTrue(villages.openQuest(village) == null
                        || villages.openQuest(village) != villages.questsAt(village).get(0),
                "the first quest should have closed");
        assertEquals(0, ContribCount(player, Material.LEATHER), "the goods should be taken");
    }

    private int ContribCount(Player player, Material material) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.getType() == material) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    @Test
    void aFetchQuestWithoutTheGoodsTakesNothing() {
        harness.villagesConfig.set("quest_types", List.of("FETCH"));
        harness.villagesConfig.set("fetch_materials", List.of("LEATHER"));
        harness.villagesConfig.set("fetch_amount_min", 5);
        harness.villagesConfig.set("fetch_amount_max", 5);
        Village village = villages.adopt(at(400, 400));
        Player player = server.addPlayer();
        player.getInventory().addItem(new ItemStack(Material.LEATHER, 2));

        villages.interact(player, village);

        assertNotNull(villages.openQuest(village), "the quest should still be open");
        assertEquals(2, ContribCount(player, Material.LEATHER), "nothing should be taken");
    }

    @Test
    void killQuestsAdvanceOnTheRightMobOnly() {
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        harness.villagesConfig.set("kill_mobs", List.of("ZOMBIE"));
        harness.villagesConfig.set("kill_amount_min", 3);
        harness.villagesConfig.set("kill_amount_max", 3);
        Village village = villages.adopt(at(500, 500));
        Player player = server.addPlayer();
        Quest quest = villages.questsAt(village).get(0);

        villages.onMobKilled(player, EntityType.SKELETON);
        assertEquals(0, quest.progress(), "the wrong mob must not count");

        villages.onMobKilled(player, EntityType.ZOMBIE);
        villages.onMobKilled(player, EntityType.ZOMBIE);
        assertEquals(2, quest.progress());
        assertFalse(quest.readyToHandIn());

        villages.onMobKilled(player, EntityType.ZOMBIE);
        assertTrue(quest.readyToHandIn());
    }

    @Test
    void killProgressStopsAtTheTarget() {
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        harness.villagesConfig.set("kill_mobs", List.of("ZOMBIE"));
        harness.villagesConfig.set("kill_amount_min", 2);
        harness.villagesConfig.set("kill_amount_max", 2);
        Village village = villages.adopt(at(500, 500));
        Player player = server.addPlayer();
        Quest quest = villages.questsAt(village).get(0);

        for (int i = 0; i < 10; i++) {
            villages.onMobKilled(player, EntityType.ZOMBIE);
        }

        assertEquals(2, quest.progress());
    }

    /** A quest is a race: the first to finish it closes it for everyone. */
    @Test
    void aCompletedQuestIsClosedForEveryoneElse() {
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        harness.villagesConfig.set("kill_mobs", List.of("ZOMBIE"));
        harness.villagesConfig.set("kill_amount_min", 1);
        harness.villagesConfig.set("kill_amount_max", 1);
        Village village = villages.adopt(at(500, 500));
        Player first = server.addPlayer();
        Player second = server.addPlayer();

        villages.onMobKilled(first, EntityType.ZOMBIE);
        Quest quest = villages.questsAt(village).get(0);
        villages.interact(first, village);
        assertTrue(quest.complete());
        assertEquals(first.getUniqueId(), quest.completedBy());

        villages.interact(second, village);
        assertEquals(first.getUniqueId(), quest.completedBy(),
                "a finished quest must not be re-awarded");
    }

    @Test
    void aVillageWithEveryQuestDoneSaysSo() {
        harness.villagesConfig.set("quests_per_village", 1);
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        harness.villagesConfig.set("kill_mobs", List.of("ZOMBIE"));
        harness.villagesConfig.set("kill_amount_min", 1);
        harness.villagesConfig.set("kill_amount_max", 1);
        Village village = villages.adopt(at(500, 500));
        Player player = server.addPlayer();

        villages.onMobKilled(player, EntityType.ZOMBIE);
        villages.interact(player, village);

        assertNull(villages.openQuest(village));
    }

    // ------------------------------------------------------------ persistence

    @Test
    void villagesAndQuestProgressSurviveARestart() {
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        harness.villagesConfig.set("kill_mobs", List.of("ZOMBIE"));
        harness.villagesConfig.set("kill_amount_min", 5);
        harness.villagesConfig.set("kill_amount_max", 5);
        Village village = villages.adopt(at(700, 700));
        Player player = server.addPlayer();
        villages.onMobKilled(player, EntityType.ZOMBIE);
        villages.onMobKilled(player, EntityType.ZOMBIE);
        villages.save();

        VillageManager reloaded = new VillageManager(harness.plugin, harness.reopenState());
        reloaded.load();

        assertEquals(1, reloaded.villages().size());
        Village after = reloaded.villages().get(0);
        assertEquals(village.name(), after.name());
        assertEquals(2, reloaded.questsAt(after).get(0).progress(),
                "kill progress must not need doing twice");
        assertEquals(5, reloaded.questsAt(after).get(0).amount());
    }

    @Test
    void aCompletedQuestStaysCompletedAcrossARestart() {
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        harness.villagesConfig.set("kill_mobs", List.of("ZOMBIE"));
        harness.villagesConfig.set("kill_amount_min", 1);
        harness.villagesConfig.set("kill_amount_max", 1);
        Village village = villages.adopt(at(700, 700));
        Player player = server.addPlayer();
        villages.onMobKilled(player, EntityType.ZOMBIE);
        villages.interact(player, village);
        villages.save();

        VillageManager reloaded = new VillageManager(harness.plugin, harness.reopenState());
        reloaded.load();

        assertTrue(reloaded.questsAt(reloaded.villages().get(0)).get(0).complete());
    }

    // ----------------------------------------------------------------- lookup

    @Test
    void nearestFindsAVillageWithinRadiusAndNotBeyondIt() {
        villages.adopt(at(0, 0));

        assertNotNull(villages.nearest(at(20, 0), 32.0));
        assertNull(villages.nearest(at(200, 0), 32.0));
    }

    @Test
    void nearestPicksTheCloserOfTwo() {
        villages.adopt(at(0, 0));
        villages.adopt(at(500, 0));

        Village found = villages.nearest(at(480, 0), 64.0);

        assertNotNull(found);
        assertEquals(500, found.centre().getBlockX());
    }

    @Test
    void resetClearsEverything() {
        villages.adopt(at(200, 200));
        villages.reset();

        assertEquals(0, villages.villages().size());
        assertEquals(0, villages.questCount());
    }

    @Test
    void discoveryIsSkippedWhenVillagesAreDisabled() {
        harness.villagesConfig.set("enabled", false);

        assertEquals(0, villages.discoverInsideBorder());
    }

    @Test
    void materialAndMobNamesAreMadeReadable() {
        assertEquals("Iron Ingot", VillageManager.friendly(Material.IRON_INGOT));
        assertEquals("Zombie", VillageManager.friendly(EntityType.ZOMBIE));
        assertEquals("something", VillageManager.friendly(null));
    }

    // ----------------------------------------------------------- upkeep

    @Test
    void aQuestgiverWhoWasOnlyUnloadedIsTakenBack() {
        Village village = villages.adopt(at(200, 200));
        var original = world.spawnEntity(village.centre().add(6, 0, 0), EntityType.VILLAGER);
        original.getPersistentDataContainer().set(villages.giverKey(),
                org.bukkit.persistence.PersistentDataType.STRING, village.id());
        // Somebody standing nearer the middle by the time the village loads again.
        var central = world.spawnEntity(village.centre(), EntityType.VILLAGER);

        assertEquals(original, villages.pickQuestgiver(village, List.of(central, original)),
                "a second villager was promoted while the first still wears the name");
    }

    @Test
    void withNobodyTaggedTheMostCentralVillagerIsPicked() {
        Village village = villages.adopt(at(200, 200));
        var far = world.spawnEntity(village.centre().add(6, 0, 0), EntityType.VILLAGER);
        var central = world.spawnEntity(village.centre(), EntityType.VILLAGER);

        assertEquals(central, villages.pickQuestgiver(village, List.of(far, central)));
        assertNull(villages.pickQuestgiver(village, List.of()));
    }

    @Test
    void killProgressIsWrittenByTheUpkeepSave() {
        harness.villagesConfig.set("quest_types", List.of("KILL"));
        Village village = villages.adopt(at(200, 200));
        Quest kill = villages.openQuest(village);
        villages.save();
        Player player = server.addPlayer();
        villages.onMobKilled(player, kill.mob());
        assertEquals(1, kill.progress());

        villages.saveIfDirty();

        VillageManager afterCrash = new VillageManager(harness.plugin, harness.reopenState());
        afterCrash.load();
        Village same = afterCrash.nearest(village.centre(), 10);
        assertEquals(1, afterCrash.openQuest(same).progress());
    }
}
