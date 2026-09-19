package dev.anchorlight.chunkbound.world;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What counts as ground a crater can be put in.
 *
 * <p>This exists because of a live test event: a meteor landed on a frozen lake and left a square
 * hole in the ice with a single magma block at the bottom. Nothing was broken in the sense of
 * throwing - it did exactly what it was told. The bug was that ice satisfied the placement check.
 *
 * <p>{@code Terrain.standable} is the wrong question for this and always was. It asks whether a
 * <em>player</em> could stand somewhere, and a player can stand on ice perfectly well. A crater
 * needs a different thing: material below that will still be there once the hole is dug. The hub
 * siting needed the same thing and failed the same way over an ocean, so the test now lives
 * against the shared check rather than the meteor's own copy.
 */
class GroundTest {

    @Test
    void iceIsNotGround() {
        // The exact case that shipped. Ice is solid, so every generic "is this solid ground" test
        // says yes; what is under it is water, which the crater is forbidden to remove.
        assertFalse(Ground.solid(Material.ICE));
        assertFalse(Ground.solid(Material.PACKED_ICE));
        assertFalse(Ground.solid(Material.BLUE_ICE));
        assertFalse(Ground.solid(Material.FROSTED_ICE));
    }

    @Test
    void liquidsAreNotGround() {
        assertFalse(Ground.solid(Material.WATER));
        assertFalse(Ground.solid(Material.LAVA));
    }

    @Test
    void powderSnowIsNotGround() {
        assertFalse(Ground.solid(Material.POWDER_SNOW));
    }

    @Test
    void airIsNotGround() {
        assertFalse(Ground.solid(Material.AIR));
        assertFalse(Ground.solid(Material.CAVE_AIR));
    }

    @Test
    void passableTerrainCoverIsNotGround() {
        // A snow layer or a tuft of grass is the top of the column on a snowy map, and neither is
        // anything to put a crater in.
        assertFalse(Ground.solid(Material.SNOW));
        assertFalse(Ground.solid(Material.SHORT_GRASS));
    }

    @Test
    void ordinaryTerrainIsGround() {
        assertTrue(Ground.solid(Material.STONE));
        assertTrue(Ground.solid(Material.DIRT));
        assertTrue(Ground.solid(Material.GRASS_BLOCK));
        assertTrue(Ground.solid(Material.DEEPSLATE));
        assertTrue(Ground.solid(Material.SAND));
    }

    @Test
    void snowBlocksAreGround() {
        // A full snow block is not a snow layer: it is a metre of packed snow with ground under
        // it, and a crater in a snowfield is a perfectly good crater.
        assertTrue(Ground.solid(Material.SNOW_BLOCK));
    }
}
