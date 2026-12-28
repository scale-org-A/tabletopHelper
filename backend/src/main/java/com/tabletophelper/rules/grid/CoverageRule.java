package com.tabletophelper.rules.grid;

/**
 * When an area covers a square on a Battle Map (D246): its centre is inside the area (the default), at least half of
 * it is (DMG p.251), or any part of it is (XGE p.86). A creature is in the area if any of its squares is covered.
 */
public enum CoverageRule {
    CENTRE,
    HALF,
    ANY_PART
}
