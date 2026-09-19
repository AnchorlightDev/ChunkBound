package dev.anchorlight.chunkbound.world;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check that stops the hub being sited on a rock in the sea.
 *
 * <p>A single standable column was the whole test before, and it is not enough. The hub is the
 * centre of a one-chunk border, so what matters is not whether one block is dry but whether the
 * area the ring will enclose is land at all.
 */
class GroundLandFractionTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Fills a square at y as the top of the column. */
    private void fill(int centreX, int centreZ, int half, int y, Material material) {
        for (int x = centreX - half; x <= centreX + half; x++) {
            for (int z = centreZ - half; z <= centreZ + half; z++) {
                world.getBlockAt(x, y, z).setType(material);
            }
        }
    }

    @Test
    void solidGroundReadsAsFullyLand() {
        fill(0, 0, 12, 63, Material.STONE);

        assertTrue(Ground.landFraction(world, 0, 0, 8, 2) > 0.95);
    }

    @Test
    void anAllWaterAreaReadsAsNoLand() {
        fill(0, 0, 12, 63, Material.WATER);

        // The ocean case. Every column resolves, none of them is ground.
        assertTrue(Ground.landFraction(world, 0, 0, 8, 2) < 0.05);
    }

    @Test
    void aFrozenLakeReadsAsNoLand() {
        fill(0, 0, 12, 63, Material.ICE);

        // Ice is solid and standable, which is exactly why it needs saying.
        assertTrue(Ground.landFraction(world, 0, 0, 8, 2) < 0.05);
    }

    @Test
    void aRockInTheSeaDoesNotPassAsASite() {
        fill(0, 0, 12, 63, Material.WATER);
        fill(0, 0, 1, 63, Material.STONE);

        // The column at the centre is perfectly standable - that was the old test, and this is
        // the shape that passed it while being unplayable.
        Location centre = world.getBlockAt(0, 63, 0).getLocation().add(0, 1, 0);
        assertTrue(Ground.solid(world.getBlockAt(centre.getBlockX(),
                centre.getBlockY() - 1, centre.getBlockZ()).getType()));
        assertFalse(Ground.landFraction(world, 0, 0, 8, 2) >= 0.8);
    }

    @Test
    void aCoastlineIsJudgedOnHowMuchLandItActuallyHas() {
        fill(0, 0, 12, 63, Material.WATER);
        // Half the sampled square is land.
        for (int x = 0; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                world.getBlockAt(x, 63, z).setType(Material.SAND);
            }
        }
        double fraction = Ground.landFraction(world, 0, 0, 8, 2);

        assertTrue(fraction > 0.4 && fraction < 0.7,
                "a beach should read as roughly half land, got " + fraction);
    }
}
