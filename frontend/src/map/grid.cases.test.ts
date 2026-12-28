import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import type { CoverageRule, CreatureSize, DiagonalRule, GridType } from '../types/map';
import {
  aroundCells, cellDistanceFeet, cellsAtPoint, coveredCells, defaultSelfOrigin, emanationCells, footprint, placeSelf,
  pointRangeFeet, rangeFeet, selfOrigin, selfOriginAllowed, selfOrigins, spaceAround, type AreaTemplate, type Cell,
  type Point,
} from './grid';

/**
 * The shared Battle Map grid cases (D246). The backend's GridCasesTest runs the same file, so the two grid modules must
 * agree on every distance, range, footprint, covered cell, Self origin and space round a point.
 */
interface Cases {
  distance: { grid: GridType; diagonal: DiagonalRule; a: number[]; b: number[]; feet: number }[];
  range: {
    grid: GridType; diagonal: DiagonalRule; feet: number;
    a: { size: CreatureSize; cell: number[] }; b: { size: CreatureSize; cell: number[] };
  }[];
  footprints: { grid: GridType; size: CreatureSize; cell: number[]; cells: number[][] }[];
  coverage: {
    name: string; grid: GridType; coverage: CoverageRule; shape: AreaTemplate['shape']; sizeFeet: number;
    widthFeet: number | null; origin: number[]; directionDegrees: number; width: number; height: number;
    cells: number[][];
  }[];
  emanation: {
    grid: GridType; diagonal: DiagonalRule; size: CreatureSize; cell: number[]; radiusFeet: number; width: number;
    height: number; cells: number[][];
  }[];
  selfOrigin: { grid: GridType; size: CreatureSize; cell: number[]; directionDegrees: number; point: number[] }[];
  pointRange: {
    grid: GridType; diagonal: DiagonalRule; size: CreatureSize; cell: number[]; point: number[]; cells: number[][];
    feet: number;
  }[];
  selfPlacement: {
    name: string; grid: GridType; coverage: CoverageRule; size: CreatureSize; cell: number[];
    shape: AreaTemplate['shape']; sizeFeet: number; widthFeet: number | null; directionDegrees: number;
    chosen: number[] | null; width: number; height: number; allowed?: boolean; origins: number[][]; origin: number[];
    cells: number[][];
  }[];
  around: {
    name: string; grid: GridType; diagonal: DiagonalRule; size: CreatureSize; point: number[]; radiusFeet: number;
    width: number; height: number; space: number[][]; cells: number[][];
  }[];
}

const FILE = resolve(__dirname, '../../../backend/src/test/resources/grid-cases.json');
const cases = JSON.parse(readFileSync(FILE, 'utf8')) as Cases;

const radians = (degrees: number) => degrees * Math.PI / 180;
const pairs = (cells: Cell[]) => cells.map(c => [c.x, c.y]);
const sorted = (cells: number[][]) => [...cells].sort((p, q) => p[1] - q[1] || p[0] - q[0]);
const at = (cell: number[]) => ({ x: cell[0], y: cell[1] });

describe('shared grid cases (D246)', () => {
  it.each(cases.distance)('distance $grid $diagonal $a to $b is $feet ft', ({ grid, diagonal, a, b, feet }) => {
    expect(cellDistanceFeet(grid, diagonal, at(a), at(b))).toBe(feet);
  });

  it.each(cases.range)('range $grid $diagonal is $feet ft', ({ grid, diagonal, a, b, feet }) => {
    expect(rangeFeet(grid, diagonal, { size: a.size, cell: at(a.cell) }, { size: b.size, cell: at(b.cell) })).toBe(feet);
  });

  it.each(cases.footprints)('footprint $grid $size at $cell', ({ grid, size, cell, cells }) => {
    expect(sorted(pairs(footprint(grid, size, cell[0], cell[1])))).toEqual(cells);
  });

  it.each(cases.coverage)('$name', c => {
    const template: AreaTemplate = {
      shape: c.shape, sizeFeet: c.sizeFeet, widthFeet: c.widthFeet, origin: at(c.origin),
      direction: radians(c.directionDegrees),
    };
    expect(pairs(coveredCells(c.grid, c.coverage, template, c.width, c.height))).toEqual(c.cells);
  });

  it.each(cases.emanation)('emanation $grid $diagonal $size $radiusFeet ft', c => {
    expect(pairs(emanationCells(c.grid, c.diagonal, { size: c.size, cell: at(c.cell) }, c.radiusFeet, c.width,
      c.height))).toEqual(c.cells);
  });

  it.each(cases.selfOrigin)('self origin $grid $size at $directionDegrees degrees', c => {
    const point = selfOrigin(c.grid, { size: c.size, cell: at(c.cell) }, radians(c.directionDegrees));
    expect(point.x).toBeCloseTo(c.point[0], 9);
    expect(point.y).toBeCloseTo(c.point[1], 9);
  });

  const close = (point: Point, pair: number[]) => {
    expect(point.x).toBeCloseTo(pair[0], 9);
    expect(point.y).toBeCloseTo(pair[1], 9);
  };

  it.each(cases.selfPlacement)('$name', c => {
    const caster = { size: c.size, cell: at(c.cell) };
    const template: AreaTemplate = {
      shape: c.shape, sizeFeet: c.sizeFeet, widthFeet: c.widthFeet, origin: c.chosen ? at(c.chosen) : { x: 0, y: 0 },
      direction: radians(c.directionDegrees),
    };
    const origins = selfOrigins(c.grid, caster, template);
    expect(origins).toHaveLength(c.origins.length);
    origins.forEach((origin, i) => close(origin, c.origins[i]));
    if (c.chosen) expect(selfOriginAllowed(c.grid, caster, template)).toBe(c.allowed);
    const origin = c.chosen ? placeSelf(c.grid, caster, template) : defaultSelfOrigin(c.grid, caster, template);
    close(origin, c.origin);
    expect(pairs(coveredCells(c.grid, c.coverage, { ...template, origin }, c.width, c.height))).toEqual(c.cells);
  });

  it.each(cases.around)('$name', c => {
    const space = spaceAround(c.grid, c.size, at(c.point));
    expect(pairs(space)).toEqual(c.space);
    expect(pairs(aroundCells(c.grid, c.diagonal, space, c.radiusFeet, c.width, c.height))).toEqual(c.cells);
  });

  it.each(cases.pointRange)('point range $grid $diagonal $size at $cell to $point is $feet ft', c => {
    const point = at(c.point);
    expect(pairs(cellsAtPoint(c.grid, point))).toEqual(c.cells);
    expect(pointRangeFeet(c.grid, c.diagonal, { size: c.size, cell: at(c.cell) }, point)).toBe(c.feet);
  });
});

describe('grid maths by the rules (D246)', () => {
  const medium = (x: number, y: number) => ({ size: 'MEDIUM' as const, cell: { x, y } });

  it('counts the DMG variant diagonals 5-10-5 and the PHB ones 5 each (PHB p.192, DMG p.252)', () => {
    expect(cellDistanceFeet('SQUARE', 'EVERY_FIVE', { x: 0, y: 0 }, { x: 4, y: 4 })).toBe(20);
    expect(cellDistanceFeet('SQUARE', 'FIVE_TEN_FIVE', { x: 0, y: 0 }, { x: 4, y: 4 })).toBe(30);
  });

  it('puts a creature next to a Large one 5 feet from it, from any side (PHB p.192)', () => {
    const ogre = { size: 'LARGE' as const, cell: { x: 4, y: 4 } };
    for (const [x, y] of [[3, 3], [6, 4], [5, 6], [3, 5], [6, 6]]) {
      expect(rangeFeet('SQUARE', 'FIVE_TEN_FIVE', ogre, medium(x, y))).toBe(5);
    }
    // One square further is out of a 5-foot reach but within a reach weapon's 10 (PHB p.147)
    expect(rangeFeet('SQUARE', 'EVERY_FIVE', ogre, medium(7, 4))).toBe(10);
  });

  it('covers 52 squares with a Fireball at an intersection under the centre rule', () => {
    expect(coveredCells('SQUARE', 'CENTRE', { shape: 'SPHERE', sizeFeet: 20, origin: { x: 40, y: 40 } }, 16, 16))
      .toHaveLength(52);
  });

  it('makes a cone as wide as it is far from its tip (PHB p.204)', () => {
    const cone = coveredCells('SQUARE', 'CENTRE',
      { shape: 'CONE', sizeFeet: 15, origin: selfOrigin('SQUARE', medium(2, 7), 0), direction: 0 }, 16, 16);
    expect(pairs(cone)).toEqual([[5, 6], [3, 7], [4, 7], [5, 7], [5, 8]]);
  });

  it('starts a Self cone, line or cube at the edge of the creature, at a corner diagonally', () => {
    expect(selfOrigin('SQUARE', medium(2, 7), 0)).toEqual({ x: 15, y: 37.5 });
    const corner = selfOrigin('SQUARE', medium(2, 7), Math.PI / 4);
    expect(corner.x).toBeCloseTo(15, 9);
    expect(corner.y).toBeCloseTo(40, 9);
  });

  it('measures a Self sphere from the creature\'s space, as range is', () => {
    const large = { size: 'LARGE' as const, cell: { x: 5, y: 5 } };
    expect(emanationCells('SQUARE', 'EVERY_FIVE', large, 15, 16, 16)).toHaveLength(64);
    expect(emanationCells('SQUARE', 'FIVE_TEN_FIVE', large, 15, 16, 16)).toHaveLength(52);
  });

  it('evaluates a 60-foot cone on a hex map under the half rule well inside a millisecond', () => {
    const start = performance.now();
    for (let i = 0; i < 200; i++) {
      coveredCells('HEX_POINTY', 'HALF', { shape: 'CONE', sizeFeet: 60, origin: { x: 100, y: 100 }, direction: i / 30 },
        60, 60);
    }
    expect((performance.now() - start) / 200).toBeLessThan(1);
  });
});
