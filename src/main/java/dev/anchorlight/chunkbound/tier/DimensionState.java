package dev.anchorlight.chunkbound.tier;

import dev.anchorlight.stonelib.yaml.YamlStore;

import java.util.EnumSet;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Which dimensions the server has actually reached.
 *
 * <p>This is the gate on a tier's resource mix: Nether materials only enter a requirement once a
 * portal has been lit, and End materials only once a player has entered the End. Without it, an
 * early tier could ask for netherrack from a server that has no way to get any, which is a stalled
 * event with no visible cause.
 *
 * <p>One source of truth, deliberately. The Nether being reached is also a server goal and is
 * noticed by a listener, but both of those report <em>here</em> rather than each answering the
 * question separately - two systems that each detect the same milestone will eventually disagree,
 * and the one that gates the tier ladder is the one that matters.
 *
 * <p>Latching: only a staff reset clears it. A portal that has been lit stays lit as far as the
 * ladder is concerned, even if somebody later breaks it.
 */
public final class DimensionState {

    private static final String KEY_NETHER = "reached.nether";
    private static final String KEY_END = "reached.end";

    private final YamlStore store;
    private final Logger logger;

    private boolean nether;
    private boolean end;

    public DimensionState(YamlStore store, Logger logger) {
        this.store = store;
        this.logger = logger;
    }

    /** Reads latched state back from the store. Call after the store has been loaded. */
    public void load() {
        nether = store.getBoolean(KEY_NETHER, false);
        end = store.getBoolean(KEY_END, false);
        if (nether || end) {
            logger.info("Dimensions already reached: " + describe() + ".");
        }
    }

    /**
     * Records that the Nether has been reached.
     *
     * @return true if this was the first time, so the caller can announce it
     */
    public boolean reachNether() {
        if (nether) {
            return false;
        }
        nether = true;
        store.set(KEY_NETHER, true);
        store.save();
        logger.info("The Nether has been reached - Nether materials now enter tier requirements "
                + "as tiers are locked from here on.");
        return true;
    }

    /**
     * Records that the End has been reached.
     *
     * @return true if this was the first time
     */
    public boolean reachEnd() {
        if (end) {
            return false;
        }
        end = true;
        store.set(KEY_END, true);
        store.save();
        logger.info("The End has been reached - End materials now enter tier requirements "
                + "as tiers are locked from here on.");
        return true;
    }

    public boolean netherReached() {
        return nether;
    }

    public boolean endReached() {
        return end;
    }

    /**
     * The dimensions a tier locked right now may draw materials from.
     *
     * <p>The Overworld is always included: a tier with nothing reachable in it would complete
     * instantly, which is worse than one that is merely easy.
     */
    public Set<Dimension> reachable() {
        Set<Dimension> out = EnumSet.of(Dimension.OVERWORLD);
        if (nether) {
            out.add(Dimension.NETHER);
        }
        if (end) {
            out.add(Dimension.END);
        }
        return out;
    }

    /** Staff reset, for a fresh event on the same world folder. */
    public void reset() {
        nether = false;
        end = false;
        store.set(KEY_NETHER, false);
        store.set(KEY_END, false);
        store.save();
    }

    public String describe() {
        return "overworld" + (nether ? ", nether" : "") + (end ? ", end" : "");
    }
}
