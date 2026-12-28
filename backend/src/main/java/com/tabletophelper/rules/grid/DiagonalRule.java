package com.tabletophelper.rules.grid;

/**
 * How a Battle Map counts a diagonal step on a square grid (D246): every diagonal 5 feet, as the PHB's "Playing on a
 * Grid" counts it, or the DMG's variant, where every second diagonal costs 10 feet (5-10-5). A hex grid has no
 * diagonals, so the rule changes nothing there.
 */
public enum DiagonalRule {
    EVERY_FIVE,
    FIVE_TEN_FIVE
}
