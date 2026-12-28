package com.tabletophelper.rules.grid;

import java.util.ArrayList;
import java.util.List;

/**
 * Distances on a Battle Map (D246), the counterpart of the frontend's grid module: both run the cases in
 * src/test/resources/grid-cases.json and must agree. Distances are in feet, 5 to a square or hex.
 */
public final class GridDistance {

    /** A square's side or a hex's width across its flats, in feet (PHB p.192, DMG p.250). */
    public static final int FEET_PER_CELL = 5;

    /** A creature on the map: its size and the cell its token is anchored at. */
    public record Placed(CreatureSize size, Footprints.Cell cell) {
    }

    private GridDistance() {
    }

    /** The distance between two cells in feet: squares under the Diagonal Rule, hexes 5 feet a step. */
    public static int cellDistanceFeet(GridType grid, DiagonalRule rule, Footprints.Cell a, Footprints.Cell b) {
        if (grid == GridType.SQUARE) {
            return squareFeet(rule, Math.abs(a.x() - b.x()), Math.abs(a.y() - b.y()));
        }
        return FEET_PER_CELL * hexSteps(grid, a, b);
    }

    /**
     * The range between two creatures in feet (PHB p.192, "Playing on a Grid"): counted from a square next to one to
     * the other's space by the shortest route, which is the distance between their nearest cells. Creatures side by
     * side are 5 feet apart, whatever their size; creatures sharing a cell are 0. On hex grids it is hex steps × 5.
     */
    public static int rangeFeet(GridType grid, DiagonalRule rule, Placed a, Placed b) {
        if (grid == GridType.SQUARE) {
            int aSide = a.size().squareSide();
            int bSide = b.size().squareSide();
            int dx = Math.max(0, Math.max(b.cell().x() - (a.cell().x() + aSide - 1),
                    a.cell().x() - (b.cell().x() + bSide - 1)));
            int dy = Math.max(0, Math.max(b.cell().y() - (a.cell().y() + aSide - 1),
                    a.cell().y() - (b.cell().y() + bSide - 1)));
            return squareFeet(rule, dx, dy);
        }
        List<Footprints.Cell> aCells = Footprints.cells(grid, a.size(), a.cell().x(), a.cell().y());
        List<Footprints.Cell> bCells = Footprints.cells(grid, b.size(), b.cell().x(), b.cell().y());
        int best = Integer.MAX_VALUE;
        for (Footprints.Cell p : aCells) {
            for (Footprints.Cell q : bCells) {
                best = Math.min(best, hexSteps(grid, p, q));
            }
        }
        return FEET_PER_CELL * best;
    }

    /**
     * Feet from a gap of dx columns and dy rows of squares under the Diagonal Rule: every diagonal 5 feet (PHB
     * p.192), or every second one 10 (DMG p.252), counted along the shortest route.
     */
    static int squareFeet(DiagonalRule rule, int dx, int dy) {
        int longer = Math.max(dx, dy);
        int shorter = Math.min(dx, dy);
        return FEET_PER_CELL * (rule == DiagonalRule.FIVE_TEN_FIVE ? longer + shorter / 2 : longer);
    }

    /**
     * The cells a straight line from one cell to another passes, one for each step of 5 feet, the first cell left out
     * and the last included (D246), for a move whose route isn't known, as Spike Growth's count (PHB p.277). On squares
     * a step for each square along the longer axis, rounded to the nearest square across; on hexes a step for each hex
     * between them, rounded to the nearest hex in cube coordinates.
     */
    public static List<Footprints.Cell> lineCells(GridType grid, Footprints.Cell from, Footprints.Cell to) {
        List<Footprints.Cell> cells = new ArrayList<>();
        if (grid == GridType.SQUARE) {
            int dx = to.x() - from.x();
            int dy = to.y() - from.y();
            int steps = Math.max(Math.abs(dx), Math.abs(dy));
            for (int i = 1; i <= steps; i++) {
                cells.add(new Footprints.Cell(from.x() + Math.round((float) dx * i / steps),
                        from.y() + Math.round((float) dy * i / steps)));
            }
            return cells;
        }
        int[] a = Footprints.toAxial(grid, from.x(), from.y());
        int[] b = Footprints.toAxial(grid, to.x(), to.y());
        int steps = hexSteps(grid, from, to);
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            // Nudged off the edges between hexes, so a line along one rounds the same way each step
            double q = a[0] + (b[0] - a[0]) * t + 1e-6;
            double r = a[1] + (b[1] - a[1]) * t + 2e-6;
            double s = -q - r;
            long rq = Math.round(q);
            long rr = Math.round(r);
            long rs = Math.round(s);
            double offQ = Math.abs(rq - q);
            double offR = Math.abs(rr - r);
            double offS = Math.abs(rs - s);
            if (offQ > offR && offQ > offS) {
                rq = -rr - rs;
            } else if (offR > offS) {
                rr = -rq - rs;
            }
            cells.add(Footprints.fromAxial(grid, (int) rq, (int) rr));
        }
        return cells;
    }

    static int hexSteps(GridType grid, Footprints.Cell a, Footprints.Cell b) {
        int[] p = Footprints.toAxial(grid, a.x(), a.y());
        int[] q = Footprints.toAxial(grid, b.x(), b.y());
        int dq = p[0] - q[0];
        int dr = p[1] - q[1];
        return (Math.abs(dq) + Math.abs(dr) + Math.abs(dq + dr)) / 2;
    }
}
