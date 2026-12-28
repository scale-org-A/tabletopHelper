package com.tabletophelper.rules.grid;

import com.tabletophelper.rules.grid.Footprints.Cell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The cells a Token covers on square and hex grids (PHB p.191, D246). */
class FootprintsTest {

    @ParameterizedTest(name = "{0} on squares covers a {1}×{1} block")
    @CsvSource({"TINY, 1", "SMALL, 1", "MEDIUM, 1", "LARGE, 2", "HUGE, 3", "GARGANTUAN, 4"})
    @DisplayName("On squares a creature covers a block down and right of its anchor")
    void squareBlocks(CreatureSize size, int side) {
        List<Cell> cells = Footprints.cells(GridType.SQUARE, size, 5, 7);

        assertThat(cells).hasSize(side * side)
                .contains(new Cell(5, 7), new Cell(5 + side - 1, 7 + side - 1))
                .allMatch(cell -> cell.x() >= 5 && cell.y() >= 7);
    }

    @ParameterizedTest(name = "{0} on {1} covers {2} different hexes")
    @CsvSource({
            "MEDIUM, HEX_POINTY, 1", "LARGE, HEX_POINTY, 3", "HUGE, HEX_POINTY, 7", "GARGANTUAN, HEX_POINTY, 12",
            "TINY, HEX_FLAT, 1", "LARGE, HEX_FLAT, 3", "HUGE, HEX_FLAT, 7", "GARGANTUAN, HEX_FLAT, 12"})
    @DisplayName("On hexes a creature covers its size's count of different hexes, on odd and even rows alike")
    void hexCounts(CreatureSize size, GridType grid, int count) {
        for (int y = 3; y <= 4; y++) {
            for (int x = 3; x <= 4; x++) {
                List<Cell> cells = Footprints.cells(grid, size, x, y);
                assertThat(new HashSet<>(cells)).hasSize(count).contains(new Cell(x, y));
            }
        }
    }

    @Test
    @DisplayName("A Large creature on pointy-top hexes covers its anchor, the hex east and the hex below-right")
    void largePointy() {
        assertThat(Footprints.cells(GridType.HEX_POINTY, CreatureSize.LARGE, 2, 2))
                .containsExactlyInAnyOrder(new Cell(2, 2), new Cell(3, 2), new Cell(2, 3));
        // Odd rows sit half a hex right, so the hex below-right of (2, 3) is (3, 4)
        assertThat(Footprints.cells(GridType.HEX_POINTY, CreatureSize.LARGE, 2, 3))
                .containsExactlyInAnyOrder(new Cell(2, 3), new Cell(3, 3), new Cell(3, 4));
    }

    @Test
    @DisplayName("A Large creature on flat-top hexes covers its anchor, the hex below and the hex lower-right")
    void largeFlat() {
        assertThat(Footprints.cells(GridType.HEX_FLAT, CreatureSize.LARGE, 2, 2))
                .containsExactlyInAnyOrder(new Cell(2, 2), new Cell(3, 2), new Cell(2, 3));
        // Odd columns sit half a hex down, so from (3, 2) the lower-right hex is (4, 3)
        assertThat(Footprints.cells(GridType.HEX_FLAT, CreatureSize.LARGE, 3, 2))
                .containsExactlyInAnyOrder(new Cell(3, 2), new Cell(4, 3), new Cell(3, 3));
    }

    @Test
    @DisplayName("A Huge creature on hexes covers its anchor and the six hexes around it, on an odd row")
    void hugeOddRow() {
        assertThat(Footprints.cells(GridType.HEX_POINTY, CreatureSize.HUGE, 2, 3)).containsExactlyInAnyOrder(
                new Cell(2, 3), new Cell(1, 3), new Cell(3, 3),
                new Cell(2, 2), new Cell(3, 2), new Cell(2, 4), new Cell(3, 4));
    }

    @Test
    @DisplayName("A Gargantuan creature covers the Large triangle and the nine hexes around it")
    void gargantuanContainsLarge() {
        List<Cell> gargantuan = Footprints.cells(GridType.HEX_POINTY, CreatureSize.GARGANTUAN, 5, 5);

        assertThat(gargantuan).containsAll(Footprints.cells(GridType.HEX_POINTY, CreatureSize.LARGE, 5, 5));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(GridType.class)
    @DisplayName("A creature fits only when every cell it covers is on the map")
    void fits(GridType grid) {
        assertThat(Footprints.fits(grid, CreatureSize.MEDIUM, 0, 0, 1, 1)).isTrue();
        assertThat(Footprints.fits(grid, CreatureSize.MEDIUM, 1, 0, 1, 1)).isFalse();
        assertThat(Footprints.fits(grid, CreatureSize.MEDIUM, -1, 0, 5, 5)).isFalse();
        assertThat(Footprints.fits(grid, CreatureSize.LARGE, 3, 3, 5, 5)).isTrue();
        assertThat(Footprints.fits(grid, CreatureSize.LARGE, 4, 3, 5, 5)).isFalse();
        // A Huge creature on hexes reaches one hex past its anchor on every side; on squares it reaches right and down
        assertThat(Footprints.fits(grid, CreatureSize.HUGE, 0, 2, 10, 10)).isEqualTo(grid == GridType.SQUARE);
    }
}
