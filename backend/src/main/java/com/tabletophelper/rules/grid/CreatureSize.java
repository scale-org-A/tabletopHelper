package com.tabletophelper.rules.grid;

import java.util.Locale;

/**
 * A creature's size category and the space its Token takes on a Battle Map (PHB p.191, D246): Tiny a quarter of a
 * square, up to four sharing one; Small and Medium one square; Large 2×2, Huge 3×3 and Gargantuan 4×4. On hex grids
 * Large takes 3 hexes, Huge 7 and Gargantuan 12, as DMG p.251 ("Creature Size and Space") gives them (D246).
 */
public enum CreatureSize {
    TINY(1, 1),
    SMALL(1, 1),
    MEDIUM(1, 1),
    LARGE(2, 3),
    HUGE(3, 7),
    GARGANTUAN(4, 12);

    private final int squareSide;
    private final int hexCount;

    CreatureSize(int squareSide, int hexCount) {
        this.squareSide = squareSide;
        this.hexCount = hexCount;
    }

    /** The side of the block of squares it takes; a Tiny creature's one square is shared. */
    public int squareSide() {
        return squareSide;
    }

    /** How many hexes it takes. */
    public int hexCount() {
        return hexCount;
    }

    /**
     * The size a stat block or race names, as "Large" or "Small/Medium". A race that may be either of two sizes takes
     * the larger, which on the grid is the same one square; anything unknown or missing, as a race's "Varies" or a
     * shape the DM decides, is Medium.
     */
    public static CreatureSize of(String name) {
        if (name == null || name.isBlank()) {
            return MEDIUM;
        }
        CreatureSize largest = null;
        for (String part : name.split("/")) {
            try {
                CreatureSize size = valueOf(part.trim().toUpperCase(Locale.ROOT));
                if (largest == null || size.ordinal() > largest.ordinal()) {
                    largest = size;
                }
            } catch (IllegalArgumentException unknown) {
                // A word that names no size, such as "Varies"
            }
        }
        return largest != null ? largest : MEDIUM;
    }
}
