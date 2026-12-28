import { describe, expect, it } from 'vitest';
import type { CreatureSize, GridType } from '../types/map';
import {
  anchorFor, cellAt, cellCentre, fits, footprint, initials, tokenPlacement, type GridGeometry,
} from './grid';

const SIZES: CreatureSize[] = ['TINY', 'SMALL', 'MEDIUM', 'LARGE', 'HUGE', 'GARGANTUAN'];
const GRIDS: GridType[] = ['SQUARE', 'HEX_POINTY', 'HEX_FLAT'];
const geometry = (gridType: GridType): GridGeometry => ({ gridType, cellSize: 70, offsetX: 12, offsetY: -7 });
const key = (cells: { x: number; y: number }[]) => cells.map(c => `${c.x},${c.y}`).sort();

describe('Battle Map grid (D246)', () => {
  it('covers as many cells as Footprints.java: squares by side, hexes 1, 3, 7 and 12', () => {
    const square = SIZES.map(size => footprint('SQUARE', size, 5, 5).length);
    expect(square).toEqual([1, 1, 1, 4, 9, 16]);
    for (const grid of ['HEX_POINTY', 'HEX_FLAT'] as const) {
      // Odd and even rows and columns shift differently in offset coordinates
      for (const [x, y] of [[6, 6], [7, 7], [6, 7], [7, 6]]) {
        const counts = SIZES.map(size => new Set(key(footprint(grid, size, x, y))).size);
        expect(counts).toEqual([1, 1, 1, 3, 7, 12]);
      }
    }
  });

  it('draws the same hexes as the backend for a Large creature on an odd row', () => {
    // Pointy top, odd-r: anchor (3, 1) is axial (3, 1); the triangle adds (4, 1) and (3, 2), which is offset (4, 2)
    expect(key(footprint('HEX_POINTY', 'LARGE', 3, 1))).toEqual(['3,1', '4,1', '4,2']);
    // Flat top, odd-q: anchor (1, 3) is axial (1, 3); the triangle adds (2, 3) -> offset (2, 4) and (1, 4)
    expect(key(footprint('HEX_FLAT', 'LARGE', 1, 3))).toEqual(['1,3', '1,4', '2,4']);
  });

  it('fits a creature only when every cell it covers is on the map', () => {
    expect(fits('SQUARE', 'HUGE', 7, 7, 10, 10)).toBe(true);
    expect(fits('SQUARE', 'HUGE', 8, 7, 10, 10)).toBe(false);
    expect(fits('HEX_POINTY', 'HUGE', 0, 5, 10, 10)).toBe(false);
    expect(fits('HEX_POINTY', 'MEDIUM', 0, 0, 1, 1)).toBe(true);
  });

  it.each(GRIDS)('finds the cell under each cell centre on a %s grid', grid => {
    const g = geometry(grid);
    for (let y = 0; y < 6; y++) {
      for (let x = 0; x < 6; x++) {
        const centre = cellCentre(g, { x, y });
        expect(cellAt(g, centre)).toEqual({ x, y });
        // A point a third of a cell from the centre is still in it
        expect(cellAt(g, { x: centre.x + 20, y: centre.y - 15 })).toEqual({ x, y });
      }
    }
  });

  it.each(GRIDS)('drops a token of every size back on its own anchor on a %s grid', grid => {
    const g = geometry(grid);
    for (const size of SIZES) {
      for (const [x, y] of [[4, 4], [5, 5], [4, 5], [5, 4]]) {
        const { centre } = tokenPlacement(g, size, { x, y });
        expect(anchorFor(g, size, centre), `${size} at ${x},${y}`).toEqual({ x, y });
      }
    }
  });

  it('puts a Tiny token in its quarter of the square', () => {
    const g = geometry('SQUARE');
    const square = cellCentre(g, { x: 2, y: 2 });
    const corners = [0, 1, 2, 3].map(quarter => tokenPlacement(g, 'TINY', { x: 2, y: 2 }, quarter).centre);
    expect(corners.map(c => [Math.sign(c.x - square.x), Math.sign(c.y - square.y)])).toEqual([[-1, -1], [1, -1], [1, 1], [-1, 1]]);
  });

  it('labels a token with two letters, keeping a trailing number', () => {
    expect(initials('Bexa Quill')).toBe('BQ');
    expect(initials('Goblin')).toBe('GO');
    expect(initials('Goblin 3')).toBe('G3');
    expect(initials('Young Red Dragon')).toBe('YD');
    expect(initials('  ')).toBe('?');
  });
});
