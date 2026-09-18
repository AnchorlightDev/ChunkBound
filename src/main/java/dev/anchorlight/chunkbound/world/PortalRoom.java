package dev.anchorlight.chunkbound.world;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.EndPortalFrame;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds a stronghold-style portal room.
 *
 * <p>The fallback for when no real stronghold is close enough - see {@link PortalDecision}, which
 * owns the choice between the two. Player-supplied eyes of ender light it exactly as vanilla,
 * which keeps the dragon on the table as the closing objective.
 *
 * <p>Ported from RuinRun with one change: the centre is a parameter rather than read from config
 * inside each method. RuinRun reads {@code portal_room.x/y/z} in {@code place}, in
 * {@code eyesPlaced} and in {@code validateAndLog}, which is fine while the coordinate is always
 * the configured one - and wrong the moment the portal might instead be a real stronghold
 * somewhere else. Passing it in makes it impossible for two callers to disagree about where the
 * portal is.
 */
public final class PortalRoom {

    /** Frame offsets from the portal centre, and the direction each one must face. */
    private static final int[][] FRAME_OFFSETS = {
            {-1, -2}, {0, -2}, {1, -2},
            {-1, 2}, {0, 2}, {1, 2},
            {-2, -1}, {-2, 0}, {-2, 1},
            {2, -1}, {2, 0}, {2, 1}
    };

    private final ChunkBoundPlugin plugin;

    public PortalRoom(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
    }

    /** Frames on the north side face south, and so on - every frame looks into the portal. */
    private static BlockFace facingFor(int offsetX, int offsetZ) {
        if (offsetZ <= -2) {
            return BlockFace.SOUTH;
        }
        if (offsetZ >= 2) {
            return BlockFace.NORTH;
        }
        if (offsetX <= -2) {
            return BlockFace.EAST;
        }
        return BlockFace.WEST;
    }

    /**
     * Builds the room at a centre.
     *
     * <p>Existing frames keep their eyes, so this is safe to re-run: a staff member repairing a
     * griefed room does not undo the community's progress toward lighting it.
     *
     * <p><strong>The eye state is captured before anything is touched.</strong> That ordering is
     * the whole of it, and getting it wrong is silent: the shell loop below clears the room
     * interior, and the frame positions are inside that interior, so reading {@code hasEye()} at
     * the moment each frame is placed reads a block that was set to air moments earlier and
     * always answers false. The room would then be rebuilt correctly, with twelve blank frames,
     * and the end-frames goal - which counts eyes - would quietly regress with it.
     */
    public void place(Location centre) {
        if (centre == null || centre.getWorld() == null) {
            plugin.getLogger().severe("Cannot place the portal room - no valid centre.");
            return;
        }
        World world = centre.getWorld();
        var config = plugin.configs().main();
        int roomRadius = Math.max(4, config.getInt("portal_room.room_radius", 5));
        int roomHeight = Math.max(4, config.getInt("portal_room.room_height", 5));
        Material shell = Material.STONE_BRICKS;

        // Read first, build second. See the note above.
        boolean[] hadEye = new boolean[FRAME_OFFSETS.length];
        int preserved = 0;
        for (int i = 0; i < FRAME_OFFSETS.length; i++) {
            Block block = world.getBlockAt(centre.getBlockX() + FRAME_OFFSETS[i][0],
                    centre.getBlockY(), centre.getBlockZ() + FRAME_OFFSETS[i][1]);
            hadEye[i] = block.getBlockData() instanceof EndPortalFrame existing
                    && existing.hasEye();
            if (hadEye[i]) {
                preserved++;
            }
        }

        for (int x = -roomRadius; x <= roomRadius; x++) {
            for (int z = -roomRadius; z <= roomRadius; z++) {
                for (int y = -1; y <= roomHeight; y++) {
                    boolean boundary = Math.abs(x) == roomRadius || Math.abs(z) == roomRadius
                            || y == -1 || y == roomHeight;
                    Block block = world.getBlockAt(centre.getBlockX() + x,
                            centre.getBlockY() + y, centre.getBlockZ() + z);
                    block.setType(boundary ? shell : Material.AIR, false);
                }
            }
        }
        // A lava pool under the portal, as in a real stronghold portal room.
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                world.getBlockAt(centre.getBlockX() + x, centre.getBlockY() - 1,
                        centre.getBlockZ() + z).setType(Material.LAVA, false);
            }
        }
        for (int i = 0; i < FRAME_OFFSETS.length; i++) {
            int[] offset = FRAME_OFFSETS[i];
            Block block = world.getBlockAt(centre.getBlockX() + offset[0], centre.getBlockY(),
                    centre.getBlockZ() + offset[1]);
            block.setType(Material.END_PORTAL_FRAME, false);
            if (block.getBlockData() instanceof EndPortalFrame frame) {
                frame.setFacing(facingFor(offset[0], offset[1]));
                frame.setEye(hadEye[i]);
                block.setBlockData(frame, false);
            }
        }
        plugin.getLogger().info("Portal room placed at " + describe(centre) + " with 12 frames"
                + (preserved > 0 ? ", preserving " + preserved + " eye(s)" : "") + ".");
    }

    /**
     * Checks the frames at a centre.
     *
     * @return a list of problems; empty when all twelve are present and correctly oriented
     */
    public List<String> problemsAt(Location centre) {
        List<String> problems = new ArrayList<>();
        if (centre == null || centre.getWorld() == null) {
            problems.add("no valid centre");
            return problems;
        }
        World world = centre.getWorld();
        for (int[] offset : FRAME_OFFSETS) {
            Block block = world.getBlockAt(centre.getBlockX() + offset[0], centre.getBlockY(),
                    centre.getBlockZ() + offset[1]);
            if (!(block.getBlockData() instanceof EndPortalFrame frame)) {
                problems.add("missing frame at offset " + offset[0] + "," + offset[1]);
                continue;
            }
            BlockFace expected = facingFor(offset[0], offset[1]);
            if (frame.getFacing() != expected) {
                problems.add("frame at offset " + offset[0] + "," + offset[1]
                        + " faces " + frame.getFacing() + ", expected " + expected);
            }
        }
        return problems;
    }

    /** How many frames at a centre currently hold an eye. */
    public int eyesPlacedAt(Location centre) {
        if (centre == null || centre.getWorld() == null) {
            return 0;
        }
        World world = centre.getWorld();
        int count = 0;
        for (int[] offset : FRAME_OFFSETS) {
            Block block = world.getBlockAt(centre.getBlockX() + offset[0], centre.getBlockY(),
                    centre.getBlockZ() + offset[1]);
            if (block.getBlockData() instanceof EndPortalFrame frame && frame.hasEye()) {
                count++;
            }
        }
        return count;
    }

    /** How many frames exist at a centre at all, eyed or not. */
    public int framesAt(Location centre) {
        if (centre == null || centre.getWorld() == null) {
            return 0;
        }
        World world = centre.getWorld();
        int count = 0;
        for (int[] offset : FRAME_OFFSETS) {
            Block block = world.getBlockAt(centre.getBlockX() + offset[0], centre.getBlockY(),
                    centre.getBlockZ() + offset[1]);
            if (block.getBlockData() instanceof EndPortalFrame) {
                count++;
            }
        }
        return count;
    }

    static String describe(Location location) {
        if (location == null) {
            return "unknown";
        }
        return location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ();
    }
}
