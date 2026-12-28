package com.tabletophelper.encounter.state;

import com.tabletophelper.shared.ValidationException;
import io.swagger.v3.oas.annotations.media.Schema;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

/**
 * Where a player put an Area Template on the Battle Map (D246), sent with the cast or action it aims. The area's shape
 * and size are never the client's: the server takes them from the spell's or action's own Targeting and works out
 * the cells it covers from this placement.
 * <p>
 * Coordinates are in "feet space", the grid module's convention ({@code rules/grid/AreaCoverage}): 5-foot cells and no
 * offset, so square (x, y) spans [5x, 5x + 5] across and down.
 *
 * @param x         the point of origin across, in feet: a sphere's or cylinder's centre, a cone's tip, the middle of a
 *                  cube's near face or the middle of a line's start. For a Self cone, cube or line it is the origin
 *                  the caster chose on the edge of its own space, which the server checks for a player
 *                  ({@code AreaCoverage.selfOriginAllowed}) and replaces with the default one when it no longer
 *                  lies there ({@code AreaCoverage.placeSelf}); for a Self sphere or cylinder it is ignored, the area
 *                  surrounding the caster's own space
 * @param y         the point of origin down, in feet, as x
 * @param direction which way a cone, cube or line points, in degrees: 0 points right (+x), turning toward +y (down the
 *                  screen); ignored for a sphere or cylinder
 */
public record AreaPlacement(
        @Schema(requiredMode = REQUIRED) double x,
        @Schema(requiredMode = REQUIRED) double y,
        @Schema(requiredMode = REQUIRED) double direction) {

    /** How far from the map's corner a point of origin may be, in feet, far past any map's size. */
    public static final double LIMIT_FEET = 100_000;

    /**
     * Refuses a placement whose numbers aren't finite or whose point lies beyond {@link #LIMIT_FEET}.
     *
     * @throws ValidationException for such a placement
     */
    public void requireValid() {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(direction)) {
            throw new ValidationException("An area's placement needs finite numbers");
        }
        if (Math.abs(x) > LIMIT_FEET || Math.abs(y) > LIMIT_FEET) {
            throw new ValidationException("An area's point of origin must be within " + (int) LIMIT_FEET
                    + " ft of the map's corner");
        }
    }

    /** The direction in radians, as the grid module takes it: degrees × π / 180, as the browser works it out. */
    public double radians() {
        return direction * Math.PI / 180;
    }
}
