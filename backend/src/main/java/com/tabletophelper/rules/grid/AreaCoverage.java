package com.tabletophelper.rules.grid;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The cells an Area Template covers on a Battle Map (D246), the counterpart of the frontend's grid module: both run
 * the cases in src/test/resources/grid-cases.json and must agree. Areas are worked out in "feet space": the frontend
 * map's own pixel space with 5-foot cells and no offset, so square (x, y) spans [5x, 5x + 5] across and down, and a
 * hex's centre is where the frontend draws it with a 5-foot cell. Angles are in radians, 0 pointing right (+x) and
 * turning toward +y (down the screen). Only arithmetic, sqrt, and StrictMath's sin, cos and atan2 (fdlibm, as V8's) are
 * used, so both sides round alike.
 */
public final class AreaCoverage {

    private static final double EPSILON = 1e-9;
    /** How far a point may be from an outline and still touch it, in feet: far below any placement's own error. */
    private static final double TOUCH = 1e-6;
    /** How much of a creature's space a Self template may cover and still count as not covering it, in square feet. */
    private static final double AREA_EPSILON = 1e-6;
    /** How near two corners are taken to be the same point, in feet. */
    private static final double SAME_POINT = 1e-6;
    private static final Comparator<Footprints.Cell> BY_ROW =
            Comparator.comparingInt(Footprints.Cell::y).thenComparingInt(Footprints.Cell::x);
    private static final double SQRT3 = Math.sqrt(3);
    private static final double FEET = GridDistance.FEET_PER_CELL;
    /** A 5-foot hex's corner-to-centre distance. */
    private static final double HEX_R = FEET / SQRT3;

    /** A point in feet space. */
    public record Point(double x, double y) {
    }

    /**
     * An Area Template placed on the map, in feet space.
     *
     * @param shape     cone, cube, sphere, cylinder or line
     * @param sizeFeet  a cone's length, a cube's side, a sphere's or cylinder's radius, or a line's length
     * @param widthFeet a line's width; null for 5
     * @param origin    the point of origin: a sphere's or cylinder's centre, a cone's tip, the middle of a cube's near
     *                  face, or the middle of a line's start; for a Self area, {@link #selfOrigin} gives the point on the
     *                  creature's edge
     * @param direction which way a cone, cube or line points, in radians; ignored for spheres and cylinders
     */
    public record Template(AreaShape shape, double sizeFeet, Double widthFeet, Point origin, double direction) {

        public Template {
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(origin, "origin");
        }

        boolean round() {
            return shape == AreaShape.SPHERE || shape == AreaShape.CYLINDER;
        }

        /** The same template with its point of origin elsewhere. */
        public Template at(Point point) {
            return new Template(shape, sizeFeet, widthFeet, point, direction);
        }

        // A cube's side or a line's width: the length of its near face
        double faceWidth() {
            return shape == AreaShape.LINE ? (widthFeet != null ? widthFeet : FEET) : sizeFeet;
        }
    }

    private AreaCoverage() {
    }

    /** A cell's centre in feet space. */
    public static Point feetCentre(GridType grid, Footprints.Cell cell) {
        if (grid == GridType.SQUARE) {
            return new Point((cell.x() + 0.5) * FEET, (cell.y() + 0.5) * FEET);
        }
        if (grid == GridType.HEX_POINTY) {
            return new Point(FEET * (cell.x() + 0.5 + ((cell.y() & 1) != 0 ? 0.5 : 0)), HEX_R + cell.y() * 1.5 * HEX_R);
        }
        return new Point(HEX_R + cell.x() * 1.5 * HEX_R, FEET * (cell.y() + 0.5 + ((cell.x() & 1) != 0 ? 0.5 : 0)));
    }

    /**
     * The cells an Area Template covers on a map of width × height cells, under the map's Coverage Rule (D246): a cell
     * whose centre is inside (CENTRE, edges included), at least half of which is inside (HALF, DMG p.251, which words
     * it for circles; the map applies it to every shape), or any part of which is inside (ANY_PART, XGE p.86; touching
     * an edge isn't enough). Shapes follow the PHB (p.204-205): a cone is as wide as it is far from its tip, so a
     * triangle; a cube is a square with its origin in the middle of one side; a line is a rectangle of its width; a
     * sphere or cylinder is a circle of its radius, seen from above. Ordered by row, then column.
     */
    public static List<Footprints.Cell> coveredCells(GridType grid, CoverageRule rule, Template template, int width,
                                                     int height) {
        Work work = new Work();
        boolean round = template.round();
        double cx = template.origin().x();
        double cy = template.origin().y();
        double r = template.sizeFeet();
        double minX;
        double minY;
        double maxX;
        double maxY;
        int corners = 0;
        int orientation = 1;
        if (round) {
            minX = cx - r;
            maxX = cx + r;
            minY = cy - r;
            maxY = cy + r;
        } else {
            corners = work.templatePolygon(template);
            minX = Double.POSITIVE_INFINITY;
            minY = Double.POSITIVE_INFINITY;
            maxX = Double.NEGATIVE_INFINITY;
            maxY = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < corners; i++) {
                double x = work.template[2 * i];
                double y = work.template[2 * i + 1];
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
            orientation = work.orientation(corners);
        }
        int[] range = candidateRange(grid, minX, minY, maxX, maxY, width, height);
        List<Footprints.Cell> cells = new ArrayList<>();
        for (int y = range[1]; y <= range[3]; y++) {
            for (int x = range[0]; x <= range[2]; x++) {
                Footprints.Cell cell = new Footprints.Cell(x, y);
                boolean covered;
                if (rule == CoverageRule.CENTRE) {
                    Point centre = feetCentre(grid, cell);
                    double dx = centre.x() - cx;
                    double dy = centre.y() - cy;
                    covered = round
                            ? Math.sqrt(dx * dx + dy * dy) <= r + EPSILON
                            : work.insidePolygon(centre.x(), centre.y(), corners, orientation);
                } else {
                    int count = work.cellCorners(grid, x, y);
                    double inside = round ? work.circleArea(count, cx, cy, r)
                            : work.clippedArea(count, corners, orientation);
                    covered = rule == CoverageRule.HALF
                            ? inside >= polygonArea(work.cell, count) / 2 - EPSILON
                            : inside > EPSILON;
                }
                if (covered) {
                    cells.add(cell);
                }
            }
        }
        return cells;
    }

    /**
     * The cells within radiusFeet of a creature, its own included, on a map of width × height cells: a sphere or
     * cylinder centred on the creature itself (a Self area, as Spirit Guardians' 15 feet), counted as range is, from
     * the creature's space under the Diagonal Rule. The Coverage Rule plays no part: "within 15 feet of you" is counted
     * in whole squares or hexes. Ordered by row, then column.
     */
    public static List<Footprints.Cell> emanationCells(GridType grid, DiagonalRule rule, GridDistance.Placed creature,
                                                       int radiusFeet, int width, int height) {
        return aroundCells(grid, rule, Footprints.cells(grid, creature.size(), creature.cell().x(),
                creature.cell().y()), radiusFeet, width, height);
    }

    /**
     * The cells within radiusFeet of a space, the space's own included, on a map of width × height cells: the cells
     * whose distance to the nearest cell of the space is at most the radius, under the Diagonal Rule, as range is
     * counted (PHB p.192). A creature's space gives {@link #emanationCells}; an object's, as Guardian of Faith's Large
     * guardian ({@link #spaceAround}), the reach of "within 10 feet of the guardian" (PHB p.246). Ordered by row, then
     * column.
     */
    public static List<Footprints.Cell> aroundCells(GridType grid, DiagonalRule rule, List<Footprints.Cell> space,
                                                    int radiusFeet, int width, int height) {
        int reach = Math.floorDiv(radiusFeet, GridDistance.FEET_PER_CELL);
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (Footprints.Cell c : space) {
            minX = Math.min(minX, c.x());
            maxX = Math.max(maxX, c.x());
            minY = Math.min(minY, c.y());
            maxY = Math.max(maxY, c.y());
        }
        int x0 = Math.max(0, minX - reach - 1);
        int x1 = Math.min(width - 1, maxX + reach + 1);
        int y0 = Math.max(0, minY - reach - 1);
        int y1 = Math.min(height - 1, maxY + reach + 1);
        List<Footprints.Cell> cells = new ArrayList<>();
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                Footprints.Cell cell = new Footprints.Cell(x, y);
                for (Footprints.Cell own : space) {
                    if (GridDistance.cellDistanceFeet(grid, rule, own, cell) <= radiusFeet) {
                        cells.add(cell);
                        break;
                    }
                }
            }
        }
        return cells;
    }

    /**
     * The space of an object of a size centred on a point, in feet space (D246), as Guardian of Faith's Large guardian
     * on the intersection it was placed at (PHB p.246). On squares, the block of the size's side whose middle is
     * nearest the point: a Large one's 2×2 round an intersection. On hexes, a Large one's 3 hexes are those meeting at
     * the point when it is a corner (DMG p.251); any other size takes its shape round the hex holding the point.
     * Ordered by row, then column.
     */
    public static List<Footprints.Cell> spaceAround(GridType grid, CreatureSize size, Point point) {
        List<Footprints.Cell> cells;
        if (grid == GridType.SQUARE) {
            int side = size.squareSide();
            cells = new ArrayList<>(Footprints.cells(grid, size, (int) Math.round(point.x() / FEET - side / 2.0),
                    (int) Math.round(point.y() / FEET - side / 2.0)));
        } else {
            List<Footprints.Cell> at = cellsAtPoint(grid, point);
            if (size.hexCount() == 3 && at.size() == 3) {
                cells = new ArrayList<>(at);
            } else {
                Footprints.Cell holding = at.getFirst();
                cells = new ArrayList<>(Footprints.cells(grid, size, holding.x(), holding.y()));
            }
        }
        cells.sort(BY_ROW);
        return cells;
    }

    /**
     * The points where grid lines meet on the outline of a creature's space (DMG p.251's intersections), in feet
     * space: a block of squares' corners and the points every 5 feet between them, or the corners of its hexes that
     * lie on its outline. Ordered by y, then x.
     */
    public static List<Point> outlineIntersections(GridType grid, GridDistance.Placed creature) {
        List<Point> points = new ArrayList<>();
        if (grid == GridType.SQUARE) {
            int side = creature.size().squareSide();
            double left = creature.cell().x() * FEET;
            double top = creature.cell().y() * FEET;
            for (int j = 0; j <= side; j++) {
                for (int i = 0; i <= side; i++) {
                    if (i == 0 || j == 0 || i == side || j == side) {
                        points.add(new Point(left + i * FEET, top + j * FEET));
                    }
                }
            }
            return points;
        }
        List<Footprints.Cell> space = sortedSpace(grid, creature);
        Set<Footprints.Cell> own = new HashSet<>(space);
        Work work = new Work();
        for (Footprints.Cell c : space) {
            int count = work.cellCorners(grid, c.x(), c.y());
            for (int i = 0; i < count; i++) {
                Point corner = new Point(work.cell[2 * i], work.cell[2 * i + 1]);
                boolean seen = false;
                for (Point p : points) {
                    seen |= Math.abs(p.x() - corner.x()) < SAME_POINT && Math.abs(p.y() - corner.y()) < SAME_POINT;
                }
                if (seen) {
                    continue;
                }
                int shared = 0;
                for (Footprints.Cell meeting : cellsAtPoint(grid, corner)) {
                    shared += own.contains(meeting) ? 1 : 0;
                }
                // A corner inside the space is shared by three of its hexes
                if (shared < 3) {
                    points.add(corner);
                }
            }
        }
        points.sort(Comparator.comparingDouble(Point::y).thenComparingDouble(Point::x));
        return points;
    }

    /**
     * Where a Self cone, cube or line may start on a creature (D246): its template extends out from the creature,
     * touching its space and covering none of it (XGE p.86: "extend out from the caster and be positioned however the
     * caster likes within the bounds of the rules"), from an intersection on the creature's outline (DMG p.251). A
     * cone's tip is such an intersection. A cube's or line's near face holds its point of origin (PHB p.204): pointing
     * straight out of a side of a block of squares, the face's ends lie on grid lines and some of it lies along that
     * side, as a 10-foot cube fills four squares; pointing any other way, or on hexes, it is centred on such an
     * intersection. Returned as the template's origin (a cone's tip, the middle of a cube's or line's near face), in
     * the order of {@link #outlineIntersections}, or along the side; the template's own origin is ignored.
     */
    public static List<Point> selfOrigins(GridType grid, GridDistance.Placed creature, Template template) {
        double ux = StrictMath.cos(template.direction());
        double uy = StrictMath.sin(template.direction());
        List<Point> candidates;
        if (template.shape() != AreaShape.CONE && grid == GridType.SQUARE
                && (Math.abs(ux) < EPSILON || Math.abs(uy) < EPSILON)) {
            candidates = new ArrayList<>();
            double width = template.faceWidth();
            int side = creature.size().squareSide();
            double left = creature.cell().x() * FEET;
            double top = creature.cell().y() * FEET;
            // Pointing across (along x), the face runs down the left or right side; pointing down or up, along the
            // top or bottom
            boolean across = Math.abs(uy) < EPSILON;
            double from = across ? top : left;
            double to = from + side * FEET;
            double line = across ? (ux > 0 ? left + side * FEET : left) : (uy > 0 ? top + side * FEET : top);
            int first = (int) Math.floor((from - width) / FEET) + 1;
            int last = (int) Math.ceil(to / FEET) - 1;
            for (int k = first; k <= last; k++) {
                double middle = k * FEET + width / 2;
                candidates.add(across ? new Point(line, middle) : new Point(middle, line));
            }
        } else {
            candidates = outlineIntersections(grid, creature);
        }
        List<Point> allowed = new ArrayList<>();
        for (Point candidate : candidates) {
            if (!coversSpace(grid, creature, template.at(candidate))) {
                allowed.add(candidate);
            }
        }
        return allowed;
    }

    /**
     * Whether a Self cone, cube or line may start where its template's origin is (D246): its cone's tip, or a point of
     * its cube's or line's near face, on the creature's space, and none of the space covered. Any such point is
     * allowed, not only the intersections {@link #selfOrigins} offers.
     */
    public static boolean selfOriginAllowed(GridType grid, GridDistance.Placed creature, Template template) {
        double ux = StrictMath.cos(template.direction());
        double uy = StrictMath.sin(template.direction());
        double half = template.shape() == AreaShape.CONE ? 0 : template.faceWidth() / 2;
        double ax = template.origin().x() + half * uy;
        double ay = template.origin().y() - half * ux;
        double bx = template.origin().x() - half * uy;
        double by = template.origin().y() + half * ux;
        Work work = new Work();
        boolean touches = false;
        for (Footprints.Cell c : Footprints.cells(grid, creature.size(), creature.cell().x(), creature.cell().y())) {
            touches |= work.segmentMeetsCell(work.cellCorners(grid, c.x(), c.y()), ax, ay, bx, by);
        }
        return touches && !coversSpace(grid, creature, template);
    }

    /**
     * Where a Self cone, cube or line starts (D246): the origin its template was placed at when that is allowed
     * ({@link #selfOriginAllowed}), else the default one ({@link #defaultSelfOrigin}), as when the creature has moved
     * since, or the placement chose none.
     */
    public static Point placeSelf(GridType grid, GridDistance.Placed creature, Template template) {
        return selfOriginAllowed(grid, creature, template) ? template.origin()
                : defaultSelfOrigin(grid, creature, template);
    }

    /**
     * Where a Self cone, cube or line starts unless its caster chooses (D246): of {@link #selfOrigins} for its
     * direction, the one nearest {@link #selfOrigin}'s point, the first on a tie; that point itself if none is allowed.
     * The template's own origin is ignored.
     */
    public static Point defaultSelfOrigin(GridType grid, GridDistance.Placed creature, Template template) {
        Point edge = selfOrigin(grid, creature, template.direction());
        Point best = edge;
        double nearest = Double.POSITIVE_INFINITY;
        for (Point candidate : selfOrigins(grid, creature, template)) {
            double dx = candidate.x() - edge.x();
            double dy = candidate.y() - edge.y();
            double distance = Math.sqrt(dx * dx + dy * dy);
            if (distance < nearest - EPSILON) {
                best = candidate;
                nearest = distance;
            }
        }
        return best;
    }

    /**
     * The point where a ray from the middle of the creature's space, in a direction, leaves the space, in feet space
     * (D246): straight out of a square's side the side's middle, and diagonally its corner. A Self cone, cube or line
     * starts by default at the allowed origin nearest it ({@link #placeSelf}).
     */
    public static Point selfOrigin(GridType grid, GridDistance.Placed creature, double direction) {
        double ux = StrictMath.cos(direction);
        double uy = StrictMath.sin(direction);
        List<Footprints.Cell> cells = Footprints.cells(grid, creature.size(), creature.cell().x(), creature.cell().y());
        double sx = 0;
        double sy = 0;
        for (Footprints.Cell c : cells) {
            Point centre = feetCentre(grid, c);
            sx += centre.x();
            sy += centre.y();
        }
        double ox = sx / cells.size();
        double oy = sy / cells.size();
        if (grid == GridType.SQUARE) {
            double half = (creature.size().squareSide() * FEET) / 2;
            double tx = Math.abs(ux) < EPSILON ? Double.POSITIVE_INFINITY : half / Math.abs(ux);
            double ty = Math.abs(uy) < EPSILON ? Double.POSITIVE_INFINITY : half / Math.abs(uy);
            double t = Math.min(tx, ty);
            return new Point(ox + t * ux, oy + t * uy);
        }
        // The ray's span inside each hex, joined from the start while they touch
        Work work = new Work();
        List<double[]> spans = new ArrayList<>();
        for (Footprints.Cell c : cells) {
            int count = work.cellCorners(grid, c.x(), c.y());
            double enter = Double.NEGATIVE_INFINITY;
            double leave = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count && enter <= leave; i++) {
                int j = (i + 1) % count;
                // The edge's outward normal for corners in screen-clockwise order
                double nx = work.cell[2 * j + 1] - work.cell[2 * i + 1];
                double ny = -(work.cell[2 * j] - work.cell[2 * i]);
                double denominator = nx * ux + ny * uy;
                double distance = nx * (work.cell[2 * i] - ox) + ny * (work.cell[2 * i + 1] - oy);
                if (Math.abs(denominator) < EPSILON) {
                    if (distance < -EPSILON) {
                        enter = Double.POSITIVE_INFINITY;
                    }
                } else if (denominator > 0) {
                    leave = Math.min(leave, distance / denominator);
                } else {
                    enter = Math.max(enter, distance / denominator);
                }
            }
            if (enter <= leave + EPSILON) {
                spans.add(new double[] {enter, leave});
            }
        }
        spans.sort((a, b) -> Double.compare(a[0], b[0]));
        double reach = 0;
        for (double[] span : spans) {
            if (span[0] <= reach + EPSILON) {
                reach = Math.max(reach, span[1]);
            }
        }
        return new Point(ox + reach * ux, oy + reach * uy);
    }

    /**
     * The cells whose outline holds a point in feet space, its edges included: one inside a cell, two on a side, and
     * the three or four that meet at a corner. Ordered by row, then column.
     */
    public static List<Footprints.Cell> cellsAtPoint(GridType grid, Point point) {
        double half = FEET / 2;
        double px = point.x();
        double py = point.y();
        int x0;
        int x1;
        int y0;
        int y1;
        if (grid == GridType.SQUARE) {
            x0 = (int) Math.floor(px / FEET) - 1;
            x1 = x0 + 2;
            y0 = (int) Math.floor(py / FEET) - 1;
            y1 = y0 + 2;
        } else if (grid == GridType.HEX_POINTY) {
            x0 = (int) Math.floor(px / FEET) - 1;
            x1 = (int) Math.ceil(px / FEET);
            y0 = (int) Math.floor((py - 2 * HEX_R) / (1.5 * HEX_R));
            y1 = (int) Math.ceil(py / (1.5 * HEX_R));
        } else {
            x0 = (int) Math.floor((px - 2 * HEX_R) / (1.5 * HEX_R));
            x1 = (int) Math.ceil(px / (1.5 * HEX_R));
            y0 = (int) Math.floor(py / FEET) - 1;
            y1 = (int) Math.ceil(py / FEET);
        }
        double limit = half + EPSILON;
        List<Footprints.Cell> cells = new ArrayList<>();
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                Footprints.Cell cell = new Footprints.Cell(x, y);
                Point centre = feetCentre(grid, cell);
                double dx = px - centre.x();
                double dy = py - centre.y();
                // Inside when the point is within half a cell of the centre across each pair of opposite sides
                boolean inside = grid == GridType.SQUARE
                        ? Math.abs(dx) <= limit && Math.abs(dy) <= limit
                        : grid == GridType.HEX_POINTY
                        ? Math.abs(dx) <= limit && Math.abs(dx / 2 + dy * SQRT3 / 2) <= limit
                                && Math.abs(-dx / 2 + dy * SQRT3 / 2) <= limit
                        : Math.abs(dy) <= limit && Math.abs(dx * SQRT3 / 2 + dy / 2) <= limit
                                && Math.abs(-dx * SQRT3 / 2 + dy / 2) <= limit;
                if (inside) {
                    cells.add(cell);
                }
            }
        }
        return cells;
    }

    /**
     * How far a point in feet space is from a creature, as the range to an area's point of origin (D246): the range to
     * the nearest cell holding the point, counted as range to a creature is (PHB p.192), so a point on a corner is as
     * near as the nearest square or hex that meets there.
     */
    public static int pointRangeFeet(GridType grid, DiagonalRule rule, GridDistance.Placed creature, Point point) {
        int best = Integer.MAX_VALUE;
        for (Footprints.Cell cell : cellsAtPoint(grid, point)) {
            best = Math.min(best, GridDistance.rangeFeet(grid, rule, creature,
                    new GridDistance.Placed(CreatureSize.MEDIUM, cell)));
        }
        return best;
    }

    // The creature's cells, ordered by row, then column
    private static List<Footprints.Cell> sortedSpace(GridType grid, GridDistance.Placed creature) {
        List<Footprints.Cell> cells = new ArrayList<>(Footprints.cells(grid, creature.size(), creature.cell().x(),
                creature.cell().y()));
        cells.sort(BY_ROW);
        return cells;
    }

    // Whether the template covers any of the creature's space, beyond touching its outline
    private static boolean coversSpace(GridType grid, GridDistance.Placed creature, Template template) {
        Work work = new Work();
        int corners = work.templatePolygon(template);
        int orientation = work.orientation(corners);
        for (Footprints.Cell c : Footprints.cells(grid, creature.size(), creature.cell().x(), creature.cell().y())) {
            if (work.clippedArea(work.cellCorners(grid, c.x(), c.y()), corners, orientation) > AREA_EPSILON) {
                return true;
            }
        }
        return false;
    }

    // The cells to test: those whose centre lies within a cell's reach of the box, as [x0, y0, x1, y1]
    private static int[] candidateRange(GridType grid, double minX, double minY, double maxX, double maxY, int width,
                                        int height) {
        int x0;
        int x1;
        int y0;
        int y1;
        if (grid == GridType.SQUARE) {
            x0 = (int) Math.floor(minX / FEET);
            x1 = (int) Math.floor(maxX / FEET);
            y0 = (int) Math.floor(minY / FEET);
            y1 = (int) Math.floor(maxY / FEET);
        } else if (grid == GridType.HEX_POINTY) {
            x0 = (int) Math.floor(minX / FEET) - 1;
            x1 = (int) Math.ceil(maxX / FEET);
            y0 = (int) Math.floor((minY - 2 * HEX_R) / (1.5 * HEX_R));
            y1 = (int) Math.ceil(maxY / (1.5 * HEX_R));
        } else {
            x0 = (int) Math.floor((minX - 2 * HEX_R) / (1.5 * HEX_R));
            x1 = (int) Math.ceil(maxX / (1.5 * HEX_R));
            y0 = (int) Math.floor(minY / FEET) - 1;
            y1 = (int) Math.ceil(maxY / FEET);
        }
        return new int[] {Math.max(0, x0), Math.max(0, y0), Math.min(width - 1, x1), Math.min(height - 1, y1)};
    }

    // The area of a polygon in a buffer, by the shoelace formula
    private static double polygonArea(double[] points, int count) {
        double twice = 0;
        for (int i = 0; i < count; i++) {
            int j = (i + 1) % count;
            twice += points[2 * i] * points[2 * j + 1] - points[2 * j] * points[2 * i + 1];
        }
        return Math.abs(twice) / 2;
    }

    // The signed area of the circle of radius r at the origin inside the triangle (origin, a, b)
    private static double circleTriangleArea(double ax, double ay, double bx, double by, double r) {
        double rr = r * r;
        if (ax * ax + ay * ay <= rr && bx * bx + by * by <= rr) {
            return (ax * by - ay * bx) / 2;
        }
        double dx = bx - ax;
        double dy = by - ay;
        double a = dx * dx + dy * dy;
        if (a == 0) {
            return 0;
        }
        double b = ax * dx + ay * dy;
        double c = ax * ax + ay * ay - rr;
        double discriminant = b * b - a * c;
        if (discriminant <= 0) {
            return sector(ax, ay, bx, by, r);
        }
        double root = Math.sqrt(discriminant);
        double t1 = (-b - root) / a;
        double t2 = (-b + root) / a;
        if (t2 <= 0 || t1 >= 1) {
            return sector(ax, ay, bx, by, r);
        }
        double s1 = Math.max(t1, 0);
        double s2 = Math.min(t2, 1);
        double p1x = ax + s1 * dx;
        double p1y = ay + s1 * dy;
        double p2x = ax + s2 * dx;
        double p2y = ay + s2 * dy;
        return sector(ax, ay, p1x, p1y, r) + (p1x * p2y - p1y * p2x) / 2 + sector(p2x, p2y, bx, by, r);
    }

    private static double sector(double ux, double uy, double wx, double wy, double r) {
        return (r * r / 2) * StrictMath.atan2(ux * wy - uy * wx, ux * wx + uy * wy);
    }

    // Scratch buffers for one call: a cell has at most 6 corners and each template edge adds at most one more
    private static final class Work {
        final double[] bufferA = new double[32];
        final double[] bufferB = new double[32];
        final double[] template = new double[8];
        final double[] cell = new double[12];

        // Writes a cell's corners into cell, in feet space; returns how many
        int cellCorners(GridType grid, int x, int y) {
            if (grid == GridType.SQUARE) {
                double left = x * FEET;
                double top = y * FEET;
                double[] corners = {left, top, left + FEET, top, left + FEET, top + FEET, left, top + FEET};
                System.arraycopy(corners, 0, cell, 0, 8);
                return 4;
            }
            Point centre = feetCentre(grid, new Footprints.Cell(x, y));
            double half = FEET / 2;
            double r2 = HEX_R / 2;
            // Corners clockwise on screen from the right; pointy top has a corner up, flat top a corner right
            double[] offsets = grid == GridType.HEX_POINTY
                    ? new double[] {half, r2, 0, HEX_R, -half, r2, -half, -r2, 0, -HEX_R, half, -r2}
                    : new double[] {HEX_R, 0, r2, half, -r2, half, -HEX_R, 0, -r2, -half, r2, -half};
            for (int i = 0; i < 12; i += 2) {
                cell[i] = centre.x() + offsets[i];
                cell[i + 1] = centre.y() + offsets[i + 1];
            }
            return 6;
        }

        // Writes the template's polygon (a cone's triangle, a cube's square or a line's rectangle); returns how many
        // corners
        int templatePolygon(Template t) {
            double ux = StrictMath.cos(t.direction());
            double uy = StrictMath.sin(t.direction());
            // v is u turned a quarter toward +y
            double vx = -uy;
            double vy = ux;
            double ox = t.origin().x();
            double oy = t.origin().y();
            double length = t.sizeFeet();
            if (t.shape() == AreaShape.CONE) {
                double half = length / 2;
                double[] corners = {ox, oy, ox + length * ux + half * vx, oy + length * uy + half * vy,
                        ox + length * ux - half * vx, oy + length * uy - half * vy};
                System.arraycopy(corners, 0, template, 0, 6);
                return 3;
            }
            double half = (t.shape() == AreaShape.LINE ? (t.widthFeet() != null ? t.widthFeet() : FEET) : length) / 2;
            double[] corners = {ox - half * vx, oy - half * vy, ox + half * vx, oy + half * vy,
                    ox + length * ux + half * vx, oy + length * uy + half * vy,
                    ox + length * ux - half * vx, oy + length * uy - half * vy};
            System.arraycopy(corners, 0, template, 0, 8);
            return 4;
        }

        // 1 when the template polygon's corners turn one way, -1 the other, by the sign of its shoelace sum
        int orientation(int corners) {
            double twice = 0;
            for (int i = 0; i < corners; i++) {
                int j = (i + 1) % corners;
                twice += template[2 * i] * template[2 * j + 1] - template[2 * j] * template[2 * i + 1];
            }
            return twice >= 0 ? 1 : -1;
        }

        // Whether the segment from a to b meets the cell, its outline included, within TOUCH feet: the segment
        // clipped to each edge's inner side (Cyrus-Beck); a = b tests a point
        boolean segmentMeetsCell(int count, double ax, double ay, double bx, double by) {
            double enter = 0;
            double leave = 1;
            double dx = bx - ax;
            double dy = by - ay;
            for (int i = 0; i < count; i++) {
                int j = (i + 1) % count;
                // The edge's outward normal for corners in screen-clockwise order
                double nx = cell[2 * j + 1] - cell[2 * i + 1];
                double ny = -(cell[2 * j] - cell[2 * i]);
                double slack = TOUCH * Math.sqrt(nx * nx + ny * ny)
                        - (nx * (ax - cell[2 * i]) + ny * (ay - cell[2 * i + 1]));
                double along = nx * dx + ny * dy;
                if (Math.abs(along) < EPSILON) {
                    if (slack < 0) {
                        return false;
                    }
                } else if (along > 0) {
                    leave = Math.min(leave, slack / along);
                } else {
                    enter = Math.max(enter, slack / along);
                }
                if (enter > leave) {
                    return false;
                }
            }
            return true;
        }

        // The area of the cell inside the convex template polygon, by clipping the cell to each template edge
        double clippedArea(int cellCount, int templateCount, int orientation) {
            double[] input = bufferA;
            double[] output = bufferB;
            System.arraycopy(cell, 0, input, 0, cellCount * 2);
            int count = cellCount;
            for (int e = 0; e < templateCount && count > 0; e++) {
                double ax = template[2 * e];
                double ay = template[2 * e + 1];
                double bx = template[(2 * e + 2) % (2 * templateCount)];
                double by = template[(2 * e + 3) % (2 * templateCount)];
                double ex = bx - ax;
                double ey = by - ay;
                int out = 0;
                for (int i = 0; i < count; i++) {
                    double px = input[2 * i];
                    double py = input[2 * i + 1];
                    int j = (i + 1) % count;
                    double qx = input[2 * j];
                    double qy = input[2 * j + 1];
                    double pSide = orientation * (ex * (py - ay) - ey * (px - ax));
                    double qSide = orientation * (ex * (qy - ay) - ey * (qx - ax));
                    if (pSide >= 0) {
                        output[2 * out] = px;
                        output[2 * out + 1] = py;
                        out++;
                    }
                    if ((pSide >= 0) != (qSide >= 0)) {
                        double t = pSide / (pSide - qSide);
                        output[2 * out] = px + t * (qx - px);
                        output[2 * out + 1] = py + t * (qy - py);
                        out++;
                    }
                }
                double[] swap = input;
                input = output;
                output = swap;
                count = out;
            }
            return count < 3 ? 0 : polygonArea(input, count);
        }

        // The area of the cell inside a circle
        double circleArea(int cellCount, double cx, double cy, double r) {
            double total = 0;
            for (int i = 0; i < cellCount; i++) {
                int j = (i + 1) % cellCount;
                total += circleTriangleArea(cell[2 * i] - cx, cell[2 * i + 1] - cy, cell[2 * j] - cx,
                        cell[2 * j + 1] - cy, r);
            }
            return Math.abs(total);
        }

        // Whether a point lies in the convex template polygon, its edges included
        boolean insidePolygon(double px, double py, int templateCount, int orientation) {
            for (int e = 0; e < templateCount; e++) {
                double ax = template[2 * e];
                double ay = template[2 * e + 1];
                double bx = template[(2 * e + 2) % (2 * templateCount)];
                double by = template[(2 * e + 3) % (2 * templateCount)];
                double length = Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay));
                if (orientation * ((bx - ax) * (py - ay) - (by - ay) * (px - ax)) < -EPSILON * length) {
                    return false;
                }
            }
            return true;
        }
    }
}
