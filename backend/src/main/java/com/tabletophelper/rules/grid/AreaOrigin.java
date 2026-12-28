package com.tabletophelper.rules.grid;

/**
 * Where an area's point of origin is (PHB p.204, D246). SELF: the caster or monster itself, for a spell whose range is
 * Self with an area and for a breath weapon; a cone, line or cube then starts at the edge of the creature's space, and
 * a sphere or cylinder is centred on the creature, its radius counted from the creature's space. POINT: a point within
 * range that the caster chooses, a grid intersection on a Battle Map (DMG p.251).
 */
public enum AreaOrigin {
    SELF,
    POINT
}
