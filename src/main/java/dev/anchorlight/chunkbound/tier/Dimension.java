package dev.anchorlight.chunkbound.tier;

import java.util.Locale;

/**
 * Which world a requirement's materials come from.
 *
 * <p>This is the axis the resource mix is authored along. The Overworld is the backbone because
 * that is where most players are; the Nether and the End are accelerants for players who have
 * pushed ahead. Nobody should ever be <em>forced</em> through a portal to contribute meaningfully,
 * which is why the Overworld share stays dominant and why the other two are gated on the server
 * actually having got there.
 */
public enum Dimension {

    /** Always available. The backbone of every tier. */
    OVERWORLD,

    /** Gated on the server having lit a Nether portal. */
    NETHER,

    /** Gated on a player having entered the End. */
    END;

    public static Dimension parse(String raw, Dimension fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    public String lower() {
        return name().toLowerCase(Locale.ROOT);
    }
}
