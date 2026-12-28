package com.tabletophelper.rules.grid;

import java.util.Objects;

/**
 * An area of effect as a Battle Map draws its Area Template (PHB p.204-205, D246).
 *
 * @param shape      cone, cube, sphere, cylinder or line
 * @param origin     the creature itself (SELF) or a point within range (POINT)
 * @param sizeFeet   a cone's length (its width at that distance is the same), a cube's side, a sphere's or cylinder's
 *                   radius, or a line's length
 * @param widthFeet  a line's width, 5 feet unless the spell or action says otherwise; null for any other shape
 * @param heightFeet a cylinder's height; null for any other shape, or when the text gives none
 * @param around     for a sphere or cylinder on a point, the size of an object centred on the point whose space the
 *                   radius is counted from, as range is ({@link AreaCoverage#spaceAround}): Guardian of Faith's Large
 *                   guardian, whose trigger reaches "within 10 feet of the guardian" (PHB p.246); null for an area
 *                   measured from the point itself
 * @param centred    for a cube on a point, whether the text centres it on the point ("a 20-foot cube centered on that
 *                   point", Erupting Earth, XGE p.155), so its range is measured to its middle ({@link #middle}) rather
 *                   than to the middle of its near face, the point of origin of a cube (PHB p.204); null for any
 *                   other, so it is left out of the JSON as around is ({@link #centredOnPoint})
 */
public record Area(AreaShape shape, AreaOrigin origin, int sizeFeet, Integer widthFeet, Integer heightFeet,
                   CreatureSize around, Boolean centred) {

    /** A line's width when the text gives none, as most breath weapons' "5 feet wide". */
    public static final int DEFAULT_LINE_WIDTH = 5;

    public Area {
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(origin, "origin");
        if (sizeFeet <= 0) {
            throw new IllegalArgumentException("An area's size must be positive: " + sizeFeet);
        }
        if (shape == AreaShape.LINE && widthFeet == null) {
            widthFeet = DEFAULT_LINE_WIDTH;
        }
        if (shape != AreaShape.LINE) {
            widthFeet = null;
        }
        if (shape != AreaShape.CYLINDER) {
            heightFeet = null;
        }
        if (origin != AreaOrigin.POINT || shape != AreaShape.SPHERE && shape != AreaShape.CYLINDER) {
            around = null;
        }
        centred = origin == AreaOrigin.POINT && shape == AreaShape.CUBE && Boolean.TRUE.equals(centred)
                ? Boolean.TRUE : null;
    }

    /** An area on its point, or round an object there, that isn't a cube centred on the point. */
    public Area(AreaShape shape, AreaOrigin origin, int sizeFeet, Integer widthFeet, Integer heightFeet,
                CreatureSize around) {
        this(shape, origin, sizeFeet, widthFeet, heightFeet, around, null);
    }

    /** Whether it is a cube centred on its point. */
    public boolean centredOnPoint() {
        return Boolean.TRUE.equals(centred);
    }

    /** An area measured from its point of origin, or from its creature for a Self area. */
    public Area(AreaShape shape, AreaOrigin origin, int sizeFeet, Integer widthFeet, Integer heightFeet) {
        this(shape, origin, sizeFeet, widthFeet, heightFeet, null);
    }

    /** A cone, cube or sphere. */
    public static Area of(AreaShape shape, AreaOrigin origin, int sizeFeet) {
        return new Area(shape, origin, sizeFeet, null, null);
    }

    /**
     * The point a placed template's range is measured to (D246): a centred cube's middle, half its side on from its
     * point of origin in the direction it points (degrees, clockwise from the x axis, y down); any other area's point
     * of origin itself.
     */
    public AreaCoverage.Point middle(double x, double y, double directionDegrees) {
        if (!centredOnPoint()) {
            return new AreaCoverage.Point(x, y);
        }
        double angle = Math.toRadians(directionDegrees);
        double half = sizeFeet / 2.0;
        return new AreaCoverage.Point(x + half * Math.cos(angle), y + half * Math.sin(angle));
    }
}
