package com.tabletophelper.rules.grid;

import com.tabletophelper.rules.grid.Footprints.Cell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Distances, ranges and areas on a Battle Map by the rules (PHB p.192, p.204-205, DMG p.251-252, D246). */
class GridDistanceTest {

    private static GridDistance.Placed medium(int x, int y) {
        return new GridDistance.Placed(CreatureSize.MEDIUM, new Cell(x, y));
    }

    @ParameterizedTest(name = "{0} squares across and {1} down: {2} ft every-5, {3} ft 5-10-5")
    @CsvSource({"1, 1, 5, 5", "2, 2, 10, 15", "3, 2, 15, 20", "4, 4, 20, 30", "6, 0, 30, 30", "5, 1, 25, 25"})
    @DisplayName("Diagonals cost 5 feet each, or every second one 10 under the DMG variant")
    void diagonals(int dx, int dy, int everyFive, int fiveTenFive) {
        assertThat(GridDistance.cellDistanceFeet(GridType.SQUARE, DiagonalRule.EVERY_FIVE, new Cell(0, 0),
                new Cell(dx, dy))).isEqualTo(everyFive);
        assertThat(GridDistance.cellDistanceFeet(GridType.SQUARE, DiagonalRule.FIVE_TEN_FIVE, new Cell(0, 0),
                new Cell(dx, dy))).isEqualTo(fiveTenFive);
    }

    @Test
    @DisplayName("A creature next to a Large one is 5 feet from it on every side, and one square further 10")
    void largeAdjacency() {
        GridDistance.Placed ogre = new GridDistance.Placed(CreatureSize.LARGE, new Cell(4, 4));
        for (Cell next : List.of(new Cell(3, 3), new Cell(6, 4), new Cell(5, 6), new Cell(3, 5), new Cell(6, 6))) {
            assertThat(GridDistance.rangeFeet(GridType.SQUARE, DiagonalRule.FIVE_TEN_FIVE, ogre,
                    medium(next.x(), next.y()))).as(next.toString()).isEqualTo(5);
        }
        assertThat(GridDistance.rangeFeet(GridType.SQUARE, DiagonalRule.EVERY_FIVE, ogre, medium(7, 4))).isEqualTo(10);
    }

    @Test
    @DisplayName("Hex range is the steps between the nearest hexes, 5 feet each, whichever way the grid turns")
    void hexRange() {
        GridDistance.Placed giant = new GridDistance.Placed(CreatureSize.HUGE, new Cell(5, 5));
        assertThat(GridDistance.rangeFeet(GridType.HEX_POINTY, DiagonalRule.EVERY_FIVE, giant, medium(7, 5)))
                .isEqualTo(5);
        assertThat(GridDistance.rangeFeet(GridType.HEX_FLAT, DiagonalRule.FIVE_TEN_FIVE, medium(0, 0), medium(0, 3)))
                .isEqualTo(15);
    }

    @Test
    @DisplayName("A Fireball at a grid intersection covers 52 squares by centres and 60 by any part")
    void fireball() {
        AreaCoverage.Template fireball = new AreaCoverage.Template(AreaShape.SPHERE, 20, null,
                new AreaCoverage.Point(40, 40), 0);

        assertThat(AreaCoverage.coveredCells(GridType.SQUARE, CoverageRule.CENTRE, fireball, 16, 16)).hasSize(52);
        assertThat(AreaCoverage.coveredCells(GridType.SQUARE, CoverageRule.HALF, fireball, 16, 16)).hasSize(52);
        assertThat(AreaCoverage.coveredCells(GridType.SQUARE, CoverageRule.ANY_PART, fireball, 16, 16)).hasSize(60);
    }

    @Test
    @DisplayName("A 15-foot cone from a Medium caster's side is one square wide, then one, then three")
    void cone() {
        AreaCoverage.Point origin = AreaCoverage.selfOrigin(GridType.SQUARE, medium(2, 7), 0);
        AreaCoverage.Template cone = new AreaCoverage.Template(AreaShape.CONE, 15, null, origin, 0);

        assertThat(origin).isEqualTo(new AreaCoverage.Point(15, 37.5));
        assertThat(AreaCoverage.coveredCells(GridType.SQUARE, CoverageRule.CENTRE, cone, 16, 16)).containsExactly(
                new Cell(5, 6), new Cell(3, 7), new Cell(4, 7), new Cell(5, 7), new Cell(5, 8));
    }

    @Test
    @DisplayName("Spirit Guardians' 15 feet round a Large caster counts from its space, as range does")
    void emanation() {
        GridDistance.Placed large = new GridDistance.Placed(CreatureSize.LARGE, new Cell(5, 5));

        assertThat(AreaCoverage.emanationCells(GridType.SQUARE, DiagonalRule.EVERY_FIVE, large, 15, 16, 16))
                .hasSize(64);
        assertThat(AreaCoverage.emanationCells(GridType.SQUARE, DiagonalRule.FIVE_TEN_FIVE, large, 15, 16, 16))
                .hasSize(52);
    }

    @Test
    @DisplayName("A template beyond the map's edge covers only the cells on the map")
    void edges() {
        AreaCoverage.Template cloud = new AreaCoverage.Template(AreaShape.CYLINDER, 20, null,
                new AreaCoverage.Point(0, 0), 0);

        assertThat(AreaCoverage.coveredCells(GridType.HEX_FLAT, CoverageRule.ANY_PART, cloud, 10, 10))
                .isNotEmpty()
                .allMatch(cell -> cell.x() >= 0 && cell.y() >= 0 && cell.x() < 10 && cell.y() < 10);
    }

    @Test
    @DisplayName("A straight line between two hexes takes one hex a step, each next to the one before")
    void hexLine() {
        for (GridType grid : List.of(GridType.HEX_POINTY, GridType.HEX_FLAT)) {
            Cell from = new Cell(2, 3);
            Cell to = new Cell(9, 7);
            List<Cell> line = GridDistance.lineCells(grid, from, to);

            assertThat(line).hasSize(GridDistance.cellDistanceFeet(grid, DiagonalRule.EVERY_FIVE, from, to) / 5);
            assertThat(line.getLast()).isEqualTo(to);
            Cell before = from;
            for (Cell step : line) {
                assertThat(GridDistance.cellDistanceFeet(grid, DiagonalRule.EVERY_FIVE, before, step))
                        .as(grid + " " + before + " to " + step).isEqualTo(5);
                before = step;
            }
        }
    }

    @Test
    @DisplayName("A straight line along a row of squares takes each square in turn")
    void squareLine() {
        assertThat(GridDistance.lineCells(GridType.SQUARE, new Cell(0, 0), new Cell(3, 1)))
                .containsExactly(new Cell(1, 0), new Cell(2, 1), new Cell(3, 1));
        assertThat(GridDistance.lineCells(GridType.SQUARE, new Cell(4, 4), new Cell(4, 4))).isEmpty();
    }
}
