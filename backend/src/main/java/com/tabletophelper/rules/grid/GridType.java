package com.tabletophelper.rules.grid;

/**
 * A Battle Map's grid (D246): squares, or hexes with a point or a flat side at the top. Each square or hex is 5 feet.
 * Hex cells are addressed in offset coordinates, as a rectangular map is drawn: on a pointy-top grid odd rows sit half
 * a hex to the right, on a flat-top grid odd columns sit half a hex down.
 */
public enum GridType {
    SQUARE,
    HEX_POINTY,
    HEX_FLAT;

    public boolean isHex() {
        return this != SQUARE;
    }
}
