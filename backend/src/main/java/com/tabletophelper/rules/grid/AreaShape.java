package com.tabletophelper.rules.grid;

/**
 * The shape of an area of effect (PHB p.204-205, D246). What an {@link Area}'s size measures depends on it: a cone's
 * length, a cube's side, a sphere's or cylinder's radius, or a line's length.
 */
public enum AreaShape {
    CONE,
    CUBE,
    SPHERE,
    CYLINDER,
    LINE
}
