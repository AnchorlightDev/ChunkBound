package dev.anchorlight.chunkbound.worldevent;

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
 * needs a different thing: material below that will still be there once the hole is dug.
 */
class MeteorGroundTest {

    @Test
    void iceIsNotCraterGround() {
        // The exact case that shipped. Ice is solid, so every generic "is this solid ground" test
        // says yes; what is under it is water, which the crater is forbidden to remove.
        assertFalse(MeteorEvent.craterGround(Material.ICE));
        assertFalse(MeteorEvent.craterGround(Material.PACKED_ICE));
        assertFalse(MeteorEvent.craterGround(Material.BLUE_ICE));
        assertFalse(MeteorEvent.craterGround(Material.FROSTED_ICE));
    }

    @Test
    void liquidsAreNotCraterGround() {
        assertFalse(MeteorEvent.craterGround(Material.WATER));
        assertFalse(MeteorEvent.craterGround(Material.LAVA));
    }

    @Test
    void powderSnowIsNotCraterGround() {
        assertFalse(MeteorEvent.craterGround(Material.POWDER_SNOW));
    }

    @Test
    void airIsNotCraterGround() {
        assertFalse(MeteorEvent.craterGround(Material.AIR));
        assertFalse(MeteorEvent.craterGround(Material.CAVE_AIR));
    }

    @Test
    void passableTerrainCoverIsNotCraterGround() {
        // A snow layer or a tuft of grass is the top of the column on a snowy map, and neither is
        // anything to put a crater in.
        assertFalse(MeteorEvent.craterGround(Material.SNOW));
        assertFalse(MeteorEvent.craterGround(Material.SHORT_GRASS));
    }

    @Test
    void ordinaryTerrainIsCraterGround() {
        assertTrue(MeteorEvent.craterGround(Material.STONE));
        assertTrue(MeteorEvent.craterGround(Material.DIRT));
        assertTrue(MeteorEvent.craterGround(Material.GRASS_BLOCK));
        assertTrue(MeteorEvent.craterGround(Material.DEEPSLATE));
        assertTrue(MeteorEvent.craterGround(Material.SAND));
    }

    @Test
    void snowBlocksAreCraterGround() {
        // A full snow block is not a snow layer: it is a metre of packed snow with ground under
        // it, and a crater in a snowfield is a perfectly good crater.
        assertTrue(MeteorEvent.craterGround(Material.SNOW_BLOCK));
    }
}
