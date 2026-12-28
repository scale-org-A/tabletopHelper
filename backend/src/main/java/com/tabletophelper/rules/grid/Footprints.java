package com.tabletophelper.rules.grid;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The cells a Token covers on a Battle Map, from the cell it is anchored at (D246).
 *
 * <p>On a square grid the anchor is the top-left square of the creature's block. On a hex grid it is one of the
 * creature's hexes: Medium and Huge are centred on the anchor (one hex, then it and its six neighbours), while Large
 * and Gargantuan are centred on a corner of the anchor, the one it shares with its axial neighbours (q+1, r) and
 * (q, r+1) (three hexes, then those three and the nine around them). The frontend's grid module draws the same shapes.
 */
public final class Footprints {

    /** A cell in a map's own columns and rows; see {@link GridType} for how hex rows and columns are offset. */
    public record Cell(int x, int y) {
    }

    private static final int[][] HEX_NEIGHBOURS = {{1, 0}, {1, -1}, {0, -1}, {-1, 0}, {-1, 1}, {0, 1}};
    private static final int[][] HEX_TRIANGLE = {{0, 0}, {1, 0}, {0, 1}};

    private Footprints() {
    }

    /** Every cell the creature covers when anchored at (x, y), in no particular order; some may lie off the map. */
    public static List<Cell> cells(GridType grid, CreatureSize size, int x, int y) {
        if (grid == GridType.SQUARE) {
            int side = size.squareSide();
            List<Cell> cells = new ArrayList<>(side * side);
            for (int dy = 0; dy < side; dy++) {
                for (int dx = 0; dx < side; dx++) {
                    cells.add(new Cell(x + dx, y + dy));
                }
            }
            return cells;
        }
        int[] anchor = toAxial(grid, x, y);
        List<Cell> cells = new ArrayList<>();
        for (int[] offset : hexShape(size)) {
            cells.add(fromAxial(grid, anchor[0] + offset[0], anchor[1] + offset[1]));
        }
        return cells;
    }

    /** Whether every cell the creature covers anchored at (x, y) lies on a map of the given size. */
    public static boolean fits(GridType grid, CreatureSize size, int x, int y, int widthCells, int heightCells) {
        return cells(grid, size, x, y).stream()
                .allMatch(cell -> cell.x() >= 0 && cell.y() >= 0 && cell.x() < widthCells && cell.y() < heightCells);
    }

    private static List<int[]> hexShape(CreatureSize size) {
        return switch (size.hexCount()) {
            case 1 -> List.<int[]>of(new int[] {0, 0});
            case 3 -> List.of(HEX_TRIANGLE);
            case 7 -> withNeighbours(List.<int[]>of(new int[] {0, 0}));
            case 12 -> withNeighbours(List.of(HEX_TRIANGLE));
            default -> throw new IllegalStateException("No hex shape for " + size);
        };
    }

    private static List<int[]> withNeighbours(List<int[]> hexes) {
        Set<List<Integer>> seen = new LinkedHashSet<>();
        for (int[] hex : hexes) {
            seen.add(List.of(hex[0], hex[1]));
            for (int[] step : HEX_NEIGHBOURS) {
                seen.add(List.of(hex[0] + step[0], hex[1] + step[1]));
            }
        }
        return seen.stream().map(hex -> new int[] {hex.get(0), hex.get(1)}).toList();
    }

    static int[] toAxial(GridType grid, int col, int row) {
        return grid == GridType.HEX_POINTY
                ? new int[] {col - (row - (row & 1)) / 2, row}
                : new int[] {col, row - (col - (col & 1)) / 2};
    }

    static Cell fromAxial(GridType grid, int q, int r) {
        return grid == GridType.HEX_POINTY
                ? new Cell(q + (r - (r & 1)) / 2, r)
                : new Cell(q, r + (q - (q & 1)) / 2);
    }
}
