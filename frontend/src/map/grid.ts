import type { CoverageRule, CreatureSize, DiagonalRule, GridType } from '../types/map';

/**
 * Battle Map grid maths (D246), the counterpart of the backend's rules/grid. Cells are addressed in the grid's own
 * columns and rows; hex grids use offset coordinates, odd rows shifted right half a hex on a pointy-top grid and odd
 * columns shifted down half a hex on a flat-top one. Footprints match Footprints.java cell for cell.
 *
 * Positions on the map are in pixels of the map's own space: the background image's, or, on a plain grid, cells drawn
 * cellSize pixels wide. cellSize is a square's side, a pointy-top hex's width or a flat-top hex's height.
 */

export interface Cell { x: number; y: number }
export interface Point { x: number; y: number }

export interface GridGeometry {
  gridType: GridType;
  cellSize: number;
  offsetX: number;
  offsetY: number;
}

const SQRT3 = Math.sqrt(3);
const HEX_NEIGHBOURS: [number, number][] = [[1, 0], [1, -1], [0, -1], [-1, 0], [-1, 1], [0, 1]];
const HEX_TRIANGLE: [number, number][] = [[0, 0], [1, 0], [0, 1]];

const SQUARE_SIDE: Record<CreatureSize, number> = { TINY: 1, SMALL: 1, MEDIUM: 1, LARGE: 2, HUGE: 3, GARGANTUAN: 4 };
const HEX_COUNT: Record<CreatureSize, number> = { TINY: 1, SMALL: 1, MEDIUM: 1, LARGE: 3, HUGE: 7, GARGANTUAN: 12 };

/** A hex's corner-to-centre distance. */
function hexRadius(geometry: GridGeometry) {
  return geometry.cellSize / SQRT3;
}

function toAxial(gridType: GridType, col: number, row: number): [number, number] {
  return gridType === 'HEX_POINTY'
    ? [col - (row - (row & 1)) / 2, row]
    : [col, row - (col - (col & 1)) / 2];
}

function fromAxial(gridType: GridType, q: number, r: number): Cell {
  return gridType === 'HEX_POINTY'
    ? { x: q + (r - (r & 1)) / 2, y: r }
    : { x: q, y: r + (q - (q & 1)) / 2 };
}

function hexShape(size: CreatureSize): [number, number][] {
  const count = HEX_COUNT[size];
  if (count === 1) return [[0, 0]];
  if (count === 3) return HEX_TRIANGLE;
  const base: [number, number][] = count === 7 ? [[0, 0]] : HEX_TRIANGLE;
  const seen = new Map<string, [number, number]>();
  for (const [q, r] of base) {
    seen.set(`${q},${r}`, [q, r]);
    for (const [dq, dr] of HEX_NEIGHBOURS) seen.set(`${q + dq},${r + dr}`, [q + dq, r + dr]);
  }
  return [...seen.values()];
}

/** Every cell a creature covers anchored at (x, y); some may lie off the map. */
export function footprint(gridType: GridType, size: CreatureSize, x: number, y: number): Cell[] {
  if (gridType === 'SQUARE') {
    const side = SQUARE_SIDE[size];
    const cells: Cell[] = [];
    for (let dy = 0; dy < side; dy++) for (let dx = 0; dx < side; dx++) cells.push({ x: x + dx, y: y + dy });
    return cells;
  }
  const [q, r] = toAxial(gridType, x, y);
  return hexShape(size).map(([dq, dr]) => fromAxial(gridType, q + dq, r + dr));
}

/** Whether every cell the creature covers anchored at (x, y) lies on a map of the given size. */
export function fits(gridType: GridType, size: CreatureSize, x: number, y: number, width: number, height: number) {
  return footprint(gridType, size, x, y).every(c => c.x >= 0 && c.y >= 0 && c.x < width && c.y < height);
}

/** The centre of a cell, in map pixels. */
export function cellCentre(geometry: GridGeometry, cell: Cell): Point {
  const { gridType, cellSize, offsetX, offsetY } = geometry;
  if (gridType === 'SQUARE') {
    return { x: offsetX + (cell.x + 0.5) * cellSize, y: offsetY + (cell.y + 0.5) * cellSize };
  }
  const radius = hexRadius(geometry);
  if (gridType === 'HEX_POINTY') {
    return { x: offsetX + cellSize * (cell.x + 0.5 + (cell.y & 1 ? 0.5 : 0)), y: offsetY + radius + cell.y * 1.5 * radius };
  }
  return { x: offsetX + radius + cell.x * 1.5 * radius, y: offsetY + cellSize * (cell.y + 0.5 + (cell.x & 1 ? 0.5 : 0)) };
}

/** The six corners of a hex cell, in map pixels, for drawing it. */
export function hexCorners(geometry: GridGeometry, cell: Cell): Point[] {
  const centre = cellCentre(geometry, cell);
  const radius = hexRadius(geometry);
  const start = geometry.gridType === 'HEX_POINTY' ? 30 : 0;
  return Array.from({ length: 6 }, (_, i) => {
    const angle = ((start + 60 * i) * Math.PI) / 180;
    return { x: centre.x + radius * Math.cos(angle), y: centre.y + radius * Math.sin(angle) };
  });
}

function roundAxial(q: number, r: number): [number, number] {
  const s = -q - r;
  let rq = Math.round(q);
  let rr = Math.round(r);
  const rs = Math.round(s);
  const dq = Math.abs(rq - q);
  const dr = Math.abs(rr - r);
  const ds = Math.abs(rs - s);
  if (dq > dr && dq > ds) rq = -rr - rs;
  else if (dr > ds) rr = -rq - rs;
  // Adding zero turns Math.round's -0 into 0
  return [rq + 0, rr + 0];
}

/** The cell under a point in map pixels: where a dropped token snaps. */
export function cellAt(geometry: GridGeometry, point: Point): Cell {
  const { gridType, cellSize, offsetX, offsetY } = geometry;
  if (gridType === 'SQUARE') {
    return { x: Math.floor((point.x - offsetX) / cellSize), y: Math.floor((point.y - offsetY) / cellSize) };
  }
  const radius = hexRadius(geometry);
  // Relative to the centre of cell (0, 0), then to fractional axial coordinates (Red Blob Games)
  const origin = cellCentre(geometry, { x: 0, y: 0 });
  const px = point.x - origin.x;
  const py = point.y - origin.y;
  const [q, r] = gridType === 'HEX_POINTY'
    ? [(SQRT3 / 3 * px - py / 3) / radius, (2 / 3 * py) / radius]
    : [(2 / 3 * px) / radius, (-px / 3 + SQRT3 / 3 * py) / radius];
  const [rq, rr] = roundAxial(q, r);
  return fromAxial(gridType, rq, rr);
}

/** The map's size in pixels, from its grid. */
export function gridExtent(geometry: GridGeometry, width: number, height: number): Point {
  const { gridType, cellSize, offsetX, offsetY } = geometry;
  if (gridType === 'SQUARE') return { x: offsetX + width * cellSize, y: offsetY + height * cellSize };
  const radius = hexRadius(geometry);
  if (gridType === 'HEX_POINTY') {
    return { x: offsetX + cellSize * (width + 0.5), y: offsetY + radius * (2 + 1.5 * (height - 1)) };
  }
  return { x: offsetX + radius * (2 + 1.5 * (width - 1)), y: offsetY + cellSize * (height + 0.5) };
}

/** How much of its cells a token fills, so the grid shows around it. */
const TOKEN_FILL = 0.88;
/** A Tiny token's radius in half cells: a little under a quarter of the square, so four fit. */
const TINY_RADIUS_IN_HALF_CELLS = 0.45;
/** A shape of n hexes is about this times the square root of n hexes across. */
const HEX_SHAPE_WIDTH_PER_ROOT = 0.95;

/**
 * Where a token is drawn: the centre of the cells it covers, and its radius. A Tiny token sits in its quarter of the
 * square, 0 to 3 from the top left, clockwise, a little under half a cell across. A token is drawn a little smaller than
 * the cells it covers, so the grid shows around it; a hex shape's width is a little under the square root of its count.
 */
export function tokenPlacement(geometry: GridGeometry, size: CreatureSize, cell: Cell, quarter?: number | null):
  { centre: Point; radius: number } {
  const cells = footprint(geometry.gridType, size, cell.x, cell.y).map(c => cellCentre(geometry, c));
  const centre = {
    x: cells.reduce((sum, c) => sum + c.x, 0) / cells.length,
    y: cells.reduce((sum, c) => sum + c.y, 0) / cells.length,
  };
  const unit = geometry.cellSize / 2;
  if (size === 'TINY') {
    const q = quarter ?? 0;
    const dx = q === 1 || q === 2 ? unit / 2 : -unit / 2;
    const dy = q === 2 || q === 3 ? unit / 2 : -unit / 2;
    return { centre: { x: centre.x + dx, y: centre.y + dy }, radius: unit * TINY_RADIUS_IN_HALF_CELLS };
  }
  const across = geometry.gridType === 'SQUARE'
    ? SQUARE_SIDE[size]
    : Math.max(1, Math.sqrt(HEX_COUNT[size]) * HEX_SHAPE_WIDTH_PER_ROOT);
  return { centre, radius: unit * across * TOKEN_FILL };
}

/** The anchor cell for a token whose centre is dropped at a point: the inverse of tokenPlacement. */
export function anchorFor(geometry: GridGeometry, size: CreatureSize, centre: Point): Cell {
  if (geometry.gridType === 'SQUARE') {
    const side = SQUARE_SIDE[size];
    const half = ((side - 1) * geometry.cellSize) / 2;
    return cellAt(geometry, { x: centre.x - half, y: centre.y - half });
  }
  // A hex shape's centre is its anchor's for Medium and Huge. For Large and Gargantuan it is a corner of the anchor,
  // so the point is moved back by the step from the shape's centre to its anchor's centre, the same for every anchor
  const count = HEX_COUNT[size];
  if (count === 3 || count === 12) {
    const anchorCentre = cellCentre(geometry, { x: 0, y: 0 });
    const shapeCentre = tokenPlacement(geometry, size, { x: 0, y: 0 }).centre;
    return cellAt(geometry, { x: centre.x - (shapeCentre.x - anchorCentre.x), y: centre.y - (shapeCentre.y - anchorCentre.y) });
  }
  return cellAt(geometry, centre);
}

/** Two letters for a token: a name's initials, or its first two letters, ignoring a trailing number. */
export function initials(name: string): string {
  const words = name.replace(/\s+\d+$/, '').split(/\s+/).filter(Boolean);
  if (words.length === 0) return '?';
  const letters = words.length > 1 ? words[0][0] + words[words.length - 1][0] : words[0].slice(0, 2);
  const number = name.match(/\s(\d+)$/)?.[1];
  return (number ? letters[0] + number : letters).toUpperCase();
}

// ── Distance, range and area coverage (D246) ─────────────────────────────────────────────────────────────────────
//
// The counterpart of the backend's GridDistance and AreaCoverage: both run the cases in
// backend/src/test/resources/grid-cases.json and must agree. Distances are in feet, 5 to a square or hex. Areas are
// worked out in "feet space": the map's own pixel space with cellSize 5 and no offset, so square (x, y) spans
// [5x, 5x + 5] across and down, and a hex's centre is cellCentre's with a 5-foot cell. toFeet and fromFeet convert.
// Angles are in radians, 0 pointing right (+x) and turning toward +y (down the screen). Only arithmetic, sqrt, and
// sin, cos and atan2 (fdlibm in both V8 and Java's StrictMath) are used, so both sides round alike.

/** A square's side or a hex's width across its flats, in feet (PHB p.192, DMG p.250). */
export const FEET_PER_CELL = 5;

const EPSILON = 1e-9;
/** How far a point may be from an outline and still touch it, in feet: far below any placement's own error. */
const TOUCH = 1e-6;
/** How much of a creature's space a Self template may cover and still count as not covering it, in square feet. */
const AREA_EPSILON = 1e-6;
/** How near two corners are taken to be the same point, in feet. */
const SAME_POINT = 1e-6;
const byRow = (a: Cell, b: Cell) => a.y - b.y || a.x - b.x;
const FEET_GEOMETRY_SQUARE: GridGeometry = { gridType: 'SQUARE', cellSize: FEET_PER_CELL, offsetX: 0, offsetY: 0 };
const FEET_GEOMETRY_POINTY: GridGeometry = { gridType: 'HEX_POINTY', cellSize: FEET_PER_CELL, offsetX: 0, offsetY: 0 };
const FEET_GEOMETRY_FLAT: GridGeometry = { gridType: 'HEX_FLAT', cellSize: FEET_PER_CELL, offsetX: 0, offsetY: 0 };
/** A 5-foot hex's corner-to-centre distance. */
const HEX_R = FEET_PER_CELL / SQRT3;

function feetGeometry(gridType: GridType): GridGeometry {
  return gridType === 'SQUARE' ? FEET_GEOMETRY_SQUARE : gridType === 'HEX_POINTY' ? FEET_GEOMETRY_POINTY : FEET_GEOMETRY_FLAT;
}

/** A point in the map's pixels as feet space. */
export function toFeet(geometry: GridGeometry, point: Point): Point {
  const scale = FEET_PER_CELL / geometry.cellSize;
  return { x: (point.x - geometry.offsetX) * scale, y: (point.y - geometry.offsetY) * scale };
}

/** A point in feet space as the map's pixels. */
export function fromFeet(geometry: GridGeometry, point: Point): Point {
  const scale = geometry.cellSize / FEET_PER_CELL;
  return { x: geometry.offsetX + point.x * scale, y: geometry.offsetY + point.y * scale };
}

/** A cell's centre in feet space. */
export function feetCentre(gridType: GridType, cell: Cell): Point {
  return cellCentre(feetGeometry(gridType), cell);
}

/** A key for a cell, for sets and maps. */
export function cellKey(cell: Cell): string {
  return `${cell.x},${cell.y}`;
}

function hexSteps(gridType: GridType, a: Cell, b: Cell): number {
  const [aq, ar] = toAxial(gridType, a.x, a.y);
  const [bq, br] = toAxial(gridType, b.x, b.y);
  const dq = aq - bq;
  const dr = ar - br;
  return (Math.abs(dq) + Math.abs(dr) + Math.abs(dq + dr)) / 2;
}

/**
 * Feet from a gap of dx columns and dy rows of squares under the Diagonal Rule: every diagonal 5 feet (PHB p.192), or
 * every second one 10 (DMG p.252), counted along the shortest route.
 */
function squareFeet(diagonalRule: DiagonalRule, dx: number, dy: number): number {
  const long = Math.max(dx, dy);
  const short = Math.min(dx, dy);
  return FEET_PER_CELL * (diagonalRule === 'FIVE_TEN_FIVE' ? long + Math.floor(short / 2) : long);
}

/** The distance between two cells in feet: squares under the Diagonal Rule, hexes 5 feet a step. */
export function cellDistanceFeet(gridType: GridType, diagonalRule: DiagonalRule, a: Cell, b: Cell): number {
  if (gridType === 'SQUARE') return squareFeet(diagonalRule, Math.abs(a.x - b.x), Math.abs(a.y - b.y));
  return FEET_PER_CELL * hexSteps(gridType, a, b);
}

/** A creature on the map: its size and the cell its token is anchored at. */
export interface Placed { size: CreatureSize; cell: Cell }

/**
 * The range between two creatures in feet (PHB p.192, "Playing on a Grid"): counted from a square next to one to the
 * other's space by the shortest route, which is the distance between their nearest cells. Creatures side by side are
 * 5 feet apart, whatever their size; creatures sharing a cell are 0. On hex grids it is hex steps × 5.
 */
export function rangeFeet(gridType: GridType, diagonalRule: DiagonalRule, a: Placed, b: Placed): number {
  if (gridType === 'SQUARE') {
    const aSide = SQUARE_SIDE[a.size];
    const bSide = SQUARE_SIDE[b.size];
    const dx = Math.max(0, b.cell.x - (a.cell.x + aSide - 1), a.cell.x - (b.cell.x + bSide - 1));
    const dy = Math.max(0, b.cell.y - (a.cell.y + aSide - 1), a.cell.y - (b.cell.y + bSide - 1));
    return squareFeet(diagonalRule, dx, dy);
  }
  const aCells = footprint(gridType, a.size, a.cell.x, a.cell.y);
  const bCells = footprint(gridType, b.size, b.cell.x, b.cell.y);
  let best = Infinity;
  for (const p of aCells) for (const q of bCells) best = Math.min(best, hexSteps(gridType, p, q));
  return FEET_PER_CELL * best;
}

/** An Area Template placed on the map, in feet space. */
export interface AreaTemplate {
  shape: 'CONE' | 'CUBE' | 'SPHERE' | 'CYLINDER' | 'LINE';
  /** A cone's length, a cube's side, a sphere's or cylinder's radius, or a line's length. */
  sizeFeet: number;
  /** A line's width; 5 when left out. */
  widthFeet?: number | null;
  /**
   * The point of origin: a sphere's or cylinder's centre, a cone's tip, the middle of a cube's near face, or the middle
   * of a line's start. For a Self area, selfOrigin gives the point on the creature's edge.
   */
  origin: Point;
  /** Which way a cone, cube or line points, in radians; ignored for spheres and cylinders. */
  direction?: number;
}

// Scratch buffers for clipping: a cell has at most 6 corners and each template edge adds at most one more
const BUFFER_A = new Float64Array(32);
const BUFFER_B = new Float64Array(32);
const TEMPLATE = new Float64Array(8);
const CELL = new Float64Array(12);

/** Writes a cell's corners into CELL, in feet space; returns how many. */
function cellCorners(gridType: GridType, x: number, y: number): number {
  if (gridType === 'SQUARE') {
    const left = x * FEET_PER_CELL;
    const top = y * FEET_PER_CELL;
    CELL[0] = left; CELL[1] = top;
    CELL[2] = left + FEET_PER_CELL; CELL[3] = top;
    CELL[4] = left + FEET_PER_CELL; CELL[5] = top + FEET_PER_CELL;
    CELL[6] = left; CELL[7] = top + FEET_PER_CELL;
    return 4;
  }
  const centre = feetCentre(gridType, { x, y });
  const half = FEET_PER_CELL / 2;
  const r2 = HEX_R / 2;
  // Corners clockwise on screen from the right; pointy top has a corner up, flat top a corner right
  const offsets = gridType === 'HEX_POINTY'
    ? [half, r2, 0, HEX_R, -half, r2, -half, -r2, 0, -HEX_R, half, -r2]
    : [HEX_R, 0, r2, half, -r2, half, -HEX_R, 0, -r2, -half, r2, -half];
  for (let i = 0; i < 12; i += 2) {
    CELL[i] = centre.x + offsets[i];
    CELL[i + 1] = centre.y + offsets[i + 1];
  }
  return 6;
}

/** The area of a polygon in a buffer, by the shoelace formula. */
function polygonArea(points: Float64Array, count: number): number {
  let twice = 0;
  for (let i = 0; i < count; i++) {
    const j = (i + 1) % count;
    twice += points[2 * i] * points[2 * j + 1] - points[2 * j] * points[2 * i + 1];
  }
  return Math.abs(twice) / 2;
}

/** 1 when the template polygon in TEMPLATE turns one way, -1 the other, by the sign of its shoelace sum. */
function orientation(corners: number): number {
  let twice = 0;
  for (let i = 0; i < corners; i++) {
    const j = (i + 1) % corners;
    twice += TEMPLATE[2 * i] * TEMPLATE[2 * j + 1] - TEMPLATE[2 * j] * TEMPLATE[2 * i + 1];
  }
  return twice >= 0 ? 1 : -1;
}

/** A cube's side or a line's width: the length of its near face. */
function faceWidth(template: AreaTemplate): number {
  return template.shape === 'LINE' ? template.widthFeet ?? FEET_PER_CELL : template.sizeFeet;
}

/**
 * Whether the segment from a to b meets the cell in CELL, its outline included, within TOUCH feet: the segment clipped
 * to each edge's inner side (Cyrus-Beck); a = b tests a point.
 */
function segmentMeetsCell(count: number, ax: number, ay: number, bx: number, by: number): boolean {
  let enter = 0;
  let leave = 1;
  const dx = bx - ax;
  const dy = by - ay;
  for (let i = 0; i < count; i++) {
    const j = (i + 1) % count;
    // The edge's outward normal for corners in screen-clockwise order
    const nx = CELL[2 * j + 1] - CELL[2 * i + 1];
    const ny = -(CELL[2 * j] - CELL[2 * i]);
    const slack = TOUCH * Math.sqrt(nx * nx + ny * ny) - (nx * (ax - CELL[2 * i]) + ny * (ay - CELL[2 * i + 1]));
    const along = nx * dx + ny * dy;
    if (Math.abs(along) < EPSILON) {
      if (slack < 0) return false;
    } else if (along > 0) {
      leave = Math.min(leave, slack / along);
    } else {
      enter = Math.max(enter, slack / along);
    }
    if (enter > leave) return false;
  }
  return true;
}

/**
 * The template's corners in feet space (a cone's triangle, a cube's square or a line's rectangle), as coverage takes
 * them, for drawing its outline; none for a sphere or cylinder.
 */
export function templateCorners(template: AreaTemplate): Point[] {
  if (template.shape === 'SPHERE' || template.shape === 'CYLINDER') return [];
  const count = templatePolygon(template);
  return Array.from({ length: count }, (_, i) => ({ x: TEMPLATE[2 * i], y: TEMPLATE[2 * i + 1] }));
}

/**
 * Writes the template's polygon (a cone's triangle, a cube's square or a line's rectangle) into TEMPLATE, turning
 * counter-clockwise in feet space; returns how many corners.
 */
function templatePolygon(template: AreaTemplate): number {
  const angle = template.direction ?? 0;
  const ux = Math.cos(angle);
  const uy = Math.sin(angle);
  // v is u turned a quarter toward +y
  const vx = -uy;
  const vy = ux;
  const { x: ox, y: oy } = template.origin;
  const length = template.sizeFeet;
  if (template.shape === 'CONE') {
    const half = length / 2;
    TEMPLATE[0] = ox; TEMPLATE[1] = oy;
    TEMPLATE[2] = ox + length * ux + half * vx; TEMPLATE[3] = oy + length * uy + half * vy;
    TEMPLATE[4] = ox + length * ux - half * vx; TEMPLATE[5] = oy + length * uy - half * vy;
    return 3;
  }
  const half = (template.shape === 'LINE' ? template.widthFeet ?? FEET_PER_CELL : length) / 2;
  TEMPLATE[0] = ox - half * vx; TEMPLATE[1] = oy - half * vy;
  TEMPLATE[2] = ox + half * vx; TEMPLATE[3] = oy + half * vy;
  TEMPLATE[4] = ox + length * ux + half * vx; TEMPLATE[5] = oy + length * uy + half * vy;
  TEMPLATE[6] = ox + length * ux - half * vx; TEMPLATE[7] = oy + length * uy - half * vy;
  return 4;
}

/** The area of the cell in CELL inside the convex template polygon, by clipping the cell to each template edge. */
function clippedArea(cellCount: number, templateCount: number, orientation: number): number {
  let input = BUFFER_A;
  let output = BUFFER_B;
  for (let i = 0; i < cellCount * 2; i++) input[i] = CELL[i];
  let count = cellCount;
  for (let e = 0; e < templateCount && count > 0; e++) {
    const ax = TEMPLATE[2 * e];
    const ay = TEMPLATE[2 * e + 1];
    const bx = TEMPLATE[(2 * e + 2) % (2 * templateCount)];
    const by = TEMPLATE[(2 * e + 3) % (2 * templateCount)];
    const ex = bx - ax;
    const ey = by - ay;
    let out = 0;
    for (let i = 0; i < count; i++) {
      const px = input[2 * i];
      const py = input[2 * i + 1];
      const j = (i + 1) % count;
      const qx = input[2 * j];
      const qy = input[2 * j + 1];
      const pSide = orientation * (ex * (py - ay) - ey * (px - ax));
      const qSide = orientation * (ex * (qy - ay) - ey * (qx - ax));
      if (pSide >= 0) {
        output[2 * out] = px; output[2 * out + 1] = py; out++;
      }
      if ((pSide >= 0) !== (qSide >= 0)) {
        const t = pSide / (pSide - qSide);
        output[2 * out] = px + t * (qx - px); output[2 * out + 1] = py + t * (qy - py); out++;
      }
    }
    const swap = input;
    input = output;
    output = swap;
    count = out;
  }
  return count < 3 ? 0 : polygonArea(input, count);
}

/** The signed area of the circle of radius r at the origin inside the triangle (origin, a, b). */
function circleTriangleArea(ax: number, ay: number, bx: number, by: number, r: number): number {
  const sector = (ux: number, uy: number, wx: number, wy: number) =>
    (r * r / 2) * Math.atan2(ux * wy - uy * wx, ux * wx + uy * wy);
  const rr = r * r;
  if (ax * ax + ay * ay <= rr && bx * bx + by * by <= rr) return (ax * by - ay * bx) / 2;
  const dx = bx - ax;
  const dy = by - ay;
  const a = dx * dx + dy * dy;
  if (a === 0) return 0;
  const b = ax * dx + ay * dy;
  const c = ax * ax + ay * ay - rr;
  const discriminant = b * b - a * c;
  if (discriminant <= 0) return sector(ax, ay, bx, by);
  const root = Math.sqrt(discriminant);
  const t1 = (-b - root) / a;
  const t2 = (-b + root) / a;
  if (t2 <= 0 || t1 >= 1) return sector(ax, ay, bx, by);
  const s1 = Math.max(t1, 0);
  const s2 = Math.min(t2, 1);
  const p1x = ax + s1 * dx;
  const p1y = ay + s1 * dy;
  const p2x = ax + s2 * dx;
  const p2y = ay + s2 * dy;
  return sector(ax, ay, p1x, p1y) + (p1x * p2y - p1y * p2x) / 2 + sector(p2x, p2y, bx, by);
}

/** The area of the cell in CELL inside a circle. */
function circleArea(cellCount: number, cx: number, cy: number, r: number): number {
  let total = 0;
  for (let i = 0; i < cellCount; i++) {
    const j = (i + 1) % cellCount;
    total += circleTriangleArea(CELL[2 * i] - cx, CELL[2 * i + 1] - cy, CELL[2 * j] - cx, CELL[2 * j + 1] - cy, r);
  }
  return Math.abs(total);
}

/** Whether a point lies in the convex template polygon, its edges included. */
function insidePolygon(px: number, py: number, templateCount: number, orientation: number): boolean {
  for (let e = 0; e < templateCount; e++) {
    const ax = TEMPLATE[2 * e];
    const ay = TEMPLATE[2 * e + 1];
    const bx = TEMPLATE[(2 * e + 2) % (2 * templateCount)];
    const by = TEMPLATE[(2 * e + 3) % (2 * templateCount)];
    const length = Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay));
    if (orientation * ((bx - ax) * (py - ay) - (by - ay) * (px - ax)) < -EPSILON * length) return false;
  }
  return true;
}

/** The cells to test: those whose centre lies within a cell's reach of the box. */
function candidateRange(gridType: GridType, minX: number, minY: number, maxX: number, maxY: number,
  width: number, height: number): [number, number, number, number] {
  let x0: number; let x1: number; let y0: number; let y1: number;
  if (gridType === 'SQUARE') {
    x0 = Math.floor(minX / FEET_PER_CELL); x1 = Math.floor(maxX / FEET_PER_CELL);
    y0 = Math.floor(minY / FEET_PER_CELL); y1 = Math.floor(maxY / FEET_PER_CELL);
  } else if (gridType === 'HEX_POINTY') {
    x0 = Math.floor(minX / FEET_PER_CELL) - 1; x1 = Math.ceil(maxX / FEET_PER_CELL);
    y0 = Math.floor((minY - 2 * HEX_R) / (1.5 * HEX_R)); y1 = Math.ceil(maxY / (1.5 * HEX_R));
  } else {
    x0 = Math.floor((minX - 2 * HEX_R) / (1.5 * HEX_R)); x1 = Math.ceil(maxX / (1.5 * HEX_R));
    y0 = Math.floor(minY / FEET_PER_CELL) - 1; y1 = Math.ceil(maxY / FEET_PER_CELL);
  }
  return [Math.max(0, x0), Math.max(0, y0), Math.min(width - 1, x1), Math.min(height - 1, y1)];
}

/**
 * The cells an Area Template covers on a map of width × height cells, under the map's Coverage Rule (D246): a cell
 * whose centre is inside (CENTRE, edges included), at least half of which is inside (HALF, DMG p.251, which words it
 * for circles; the map applies it to every shape), or any part of which is inside (ANY_PART, XGE p.86; touching an
 * edge isn't enough). Shapes follow the PHB (p.204-205): a cone is as wide as it is far from its tip, so a triangle; a
 * cube is a square with its origin in the middle of one side; a line is a rectangle of its width; a sphere or
 * cylinder is a circle of its radius, seen from above. Ordered by row, then column.
 */
export function coveredCells(gridType: GridType, coverageRule: CoverageRule, template: AreaTemplate, width: number,
  height: number): Cell[] {
  const round = template.shape === 'SPHERE' || template.shape === 'CYLINDER';
  const { x: cx, y: cy } = template.origin;
  const r = template.sizeFeet;
  let minX: number; let minY: number; let maxX: number; let maxY: number;
  let corners = 0;
  let turn = 1;
  if (round) {
    minX = cx - r; maxX = cx + r; minY = cy - r; maxY = cy + r;
  } else {
    corners = templatePolygon(template);
    minX = Infinity; minY = Infinity; maxX = -Infinity; maxY = -Infinity;
    for (let i = 0; i < corners; i++) {
      const x = TEMPLATE[2 * i];
      const y = TEMPLATE[2 * i + 1];
      minX = Math.min(minX, x); maxX = Math.max(maxX, x); minY = Math.min(minY, y); maxY = Math.max(maxY, y);
    }
    turn = orientation(corners);
  }
  const [x0, y0, x1, y1] = candidateRange(gridType, minX, minY, maxX, maxY, width, height);
  const cells: Cell[] = [];
  for (let y = y0; y <= y1; y++) {
    for (let x = x0; x <= x1; x++) {
      let covered: boolean;
      if (coverageRule === 'CENTRE') {
        const centre = feetCentre(gridType, { x, y });
        covered = round
          ? Math.sqrt((centre.x - cx) * (centre.x - cx) + (centre.y - cy) * (centre.y - cy)) <= r + EPSILON
          : insidePolygon(centre.x, centre.y, corners, turn);
      } else {
        const count = cellCorners(gridType, x, y);
        const inside = round ? circleArea(count, cx, cy, r) : clippedArea(count, corners, turn);
        covered = coverageRule === 'HALF'
          ? inside >= polygonArea(CELL, count) / 2 - EPSILON
          : inside > EPSILON;
      }
      if (covered) cells.push({ x, y });
    }
  }
  return cells;
}

/**
 * The cells within radiusFeet of a creature, its own included, on a map of width × height cells: a sphere or cylinder
 * centred on the creature itself (a Self area, as Spirit Guardians' 15 feet), counted as range is, from the
 * creature's space under the Diagonal Rule. The Coverage Rule plays no part: "within 15 feet of you" is counted in whole
 * squares or hexes. Ordered by row, then column.
 */
export function emanationCells(gridType: GridType, diagonalRule: DiagonalRule, creature: Placed, radiusFeet: number,
  width: number, height: number): Cell[] {
  return aroundCells(gridType, diagonalRule, footprint(gridType, creature.size, creature.cell.x, creature.cell.y),
    radiusFeet, width, height);
}

/**
 * The cells within radiusFeet of a space, the space's own included, on a map of width × height cells: the cells whose
 * distance to the nearest cell of the space is at most the radius, under the Diagonal Rule, as range is counted (PHB
 * p.192). A creature's space gives emanationCells; an object's, as Guardian of Faith's Large guardian (spaceAround),
 * the reach of "within 10 feet of the guardian" (PHB p.246). Ordered by row, then column.
 */
export function aroundCells(gridType: GridType, diagonalRule: DiagonalRule, space: readonly Cell[], radiusFeet: number,
  width: number, height: number): Cell[] {
  const reach = Math.floor(radiusFeet / FEET_PER_CELL);
  let minX = Infinity; let minY = Infinity; let maxX = -Infinity; let maxY = -Infinity;
  for (const c of space) {
    minX = Math.min(minX, c.x); maxX = Math.max(maxX, c.x); minY = Math.min(minY, c.y); maxY = Math.max(maxY, c.y);
  }
  const x0 = Math.max(0, minX - reach - 1);
  const x1 = Math.min(width - 1, maxX + reach + 1);
  const y0 = Math.max(0, minY - reach - 1);
  const y1 = Math.min(height - 1, maxY + reach + 1);
  const cells: Cell[] = [];
  for (let y = y0; y <= y1; y++) {
    for (let x = x0; x <= x1; x++) {
      if (space.some(own => cellDistanceFeet(gridType, diagonalRule, own, { x, y }) <= radiusFeet)) cells.push({ x, y });
    }
  }
  return cells;
}

/**
 * The space of an object of a size centred on a point, in feet space (D246), as Guardian of Faith's Large guardian on
 * the intersection it was placed at (PHB p.246). On squares, the block of the size's side whose middle is nearest the
 * point: a Large one's 2×2 round an intersection. On hexes, a Large one's 3 hexes are those meeting at the point when it
 * is a corner (DMG p.251); any other size takes its shape round the hex holding the point. Ordered by row, then column.
 */
export function spaceAround(gridType: GridType, size: CreatureSize, point: Point): Cell[] {
  let cells: Cell[];
  if (gridType === 'SQUARE') {
    const side = SQUARE_SIDE[size];
    cells = footprint(gridType, size, Math.round(point.x / FEET_PER_CELL - side / 2) + 0,
      Math.round(point.y / FEET_PER_CELL - side / 2) + 0);
  } else {
    const at = cellsAtPoint(gridType, point);
    cells = HEX_COUNT[size] === 3 && at.length === 3 ? at : footprint(gridType, size, at[0].x, at[0].y);
  }
  return [...cells].sort(byRow);
}

/** The middle of a creature's space in feet space: the mean of its cells' centres. */
export function spaceMiddle(gridType: GridType, creature: Placed): Point {
  const cells = footprint(gridType, creature.size, creature.cell.x, creature.cell.y);
  let sx = 0; let sy = 0;
  for (const c of cells) {
    const centre = feetCentre(gridType, c);
    sx += centre.x; sy += centre.y;
  }
  return { x: sx / cells.length, y: sy / cells.length };
}

/**
 * The points where grid lines meet on the outline of a creature's space (DMG p.251's intersections), in feet space: a
 * block of squares' corners and the points every 5 feet between them, or the corners of its hexes that lie on its
 * outline. Ordered by y, then x.
 */
export function outlineIntersections(gridType: GridType, creature: Placed): Point[] {
  const points: Point[] = [];
  if (gridType === 'SQUARE') {
    const side = SQUARE_SIDE[creature.size];
    const left = creature.cell.x * FEET_PER_CELL;
    const top = creature.cell.y * FEET_PER_CELL;
    for (let j = 0; j <= side; j++) {
      for (let i = 0; i <= side; i++) {
        if (i === 0 || j === 0 || i === side || j === side) {
          points.push({ x: left + i * FEET_PER_CELL, y: top + j * FEET_PER_CELL });
        }
      }
    }
    return points;
  }
  const space = footprint(gridType, creature.size, creature.cell.x, creature.cell.y).sort(byRow);
  const own = new Set(space.map(cellKey));
  for (const c of space) {
    const count = cellCorners(gridType, c.x, c.y);
    for (let i = 0; i < count; i++) {
      const corner = { x: CELL[2 * i], y: CELL[2 * i + 1] };
      if (points.some(p => Math.abs(p.x - corner.x) < SAME_POINT && Math.abs(p.y - corner.y) < SAME_POINT)) continue;
      // A corner inside the space is shared by three of its hexes
      const shared = cellsAtPoint(gridType, corner).filter(meeting => own.has(cellKey(meeting))).length;
      if (shared < 3) points.push(corner);
    }
  }
  return points.sort((a, b) => a.y - b.y || a.x - b.x);
}

/** Whether the template covers any of the creature's space, beyond touching its outline. */
function coversSpace(gridType: GridType, creature: Placed, template: AreaTemplate): boolean {
  const corners = templatePolygon(template);
  const turn = orientation(corners);
  for (const c of footprint(gridType, creature.size, creature.cell.x, creature.cell.y)) {
    if (clippedArea(cellCorners(gridType, c.x, c.y), corners, turn) > AREA_EPSILON) return true;
  }
  return false;
}

/**
 * Where a Self cone, cube or line may start on a creature (D246): its template extends out from the creature, touching
 * its space and covering none of it (XGE p.86: "extend out from the caster and be positioned however the caster likes
 * within the bounds of the rules"), from an intersection on the creature's outline (DMG p.251). A cone's tip is such an
 * intersection. A cube's or line's near face holds its point of origin (PHB p.204): pointing straight out of a side of a
 * block of squares, the face's ends lie on grid lines and some of it lies along that side, as a 10-foot cube fills four
 * squares; pointing any other way, or on hexes, it is centred on such an intersection. Returned as the template's
 * origin (a cone's tip, the middle of a cube's or line's near face), in the order of outlineIntersections, or along the
 * side; the template's own origin is ignored.
 */
export function selfOrigins(gridType: GridType, creature: Placed, template: AreaTemplate): Point[] {
  const direction = template.direction ?? 0;
  const ux = Math.cos(direction);
  const uy = Math.sin(direction);
  let candidates: Point[];
  if (template.shape !== 'CONE' && gridType === 'SQUARE' && (Math.abs(ux) < EPSILON || Math.abs(uy) < EPSILON)) {
    candidates = [];
    const width = faceWidth(template);
    const side = SQUARE_SIDE[creature.size];
    const left = creature.cell.x * FEET_PER_CELL;
    const top = creature.cell.y * FEET_PER_CELL;
    // Pointing across (along x), the face runs down the left or right side; pointing down or up, along the top or bottom
    const across = Math.abs(uy) < EPSILON;
    const from = across ? top : left;
    const to = from + side * FEET_PER_CELL;
    const line = across ? (ux > 0 ? left + side * FEET_PER_CELL : left) : (uy > 0 ? top + side * FEET_PER_CELL : top);
    const first = Math.floor((from - width) / FEET_PER_CELL) + 1;
    const last = Math.ceil(to / FEET_PER_CELL) - 1;
    for (let k = first; k <= last; k++) {
      const middle = k * FEET_PER_CELL + width / 2;
      candidates.push(across ? { x: line, y: middle } : { x: middle, y: line });
    }
  } else {
    candidates = outlineIntersections(gridType, creature);
  }
  return candidates.filter(candidate => !coversSpace(gridType, creature, { ...template, origin: candidate }));
}

/**
 * Whether a Self cone, cube or line may start where its template's origin is (D246): its cone's tip, or a point of its
 * cube's or line's near face, on the creature's space, and none of the space covered. Any such point is allowed, not
 * only the intersections selfOrigins offers.
 */
export function selfOriginAllowed(gridType: GridType, creature: Placed, template: AreaTemplate): boolean {
  const direction = template.direction ?? 0;
  const ux = Math.cos(direction);
  const uy = Math.sin(direction);
  const half = template.shape === 'CONE' ? 0 : faceWidth(template) / 2;
  const { x: ox, y: oy } = template.origin;
  let touches = false;
  for (const c of footprint(gridType, creature.size, creature.cell.x, creature.cell.y)) {
    const count = cellCorners(gridType, c.x, c.y);
    touches = segmentMeetsCell(count, ox + half * uy, oy - half * ux, ox - half * uy, oy + half * ux) || touches;
  }
  return touches && !coversSpace(gridType, creature, template);
}

/**
 * Where a Self cone, cube or line starts (D246): the origin its template was placed at when that is allowed
 * (selfOriginAllowed), else the default one (defaultSelfOrigin), as when the creature has moved since, or the
 * placement chose none.
 */
export function placeSelf(gridType: GridType, creature: Placed, template: AreaTemplate): Point {
  return selfOriginAllowed(gridType, creature, template) ? template.origin : defaultSelfOrigin(gridType, creature, template);
}

/**
 * Where a Self cone, cube or line starts unless its caster chooses (D246): of selfOrigins for its direction, the one
 * nearest selfOrigin's point, the first on a tie; that point itself if none is allowed. The template's own origin is
 * ignored.
 */
export function defaultSelfOrigin(gridType: GridType, creature: Placed, template: AreaTemplate): Point {
  const edge = selfOrigin(gridType, creature, template.direction ?? 0);
  let best = edge;
  let nearest = Infinity;
  for (const candidate of selfOrigins(gridType, creature, template)) {
    const dx = candidate.x - edge.x;
    const dy = candidate.y - edge.y;
    const distance = Math.sqrt(dx * dx + dy * dy);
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
 * starts by default at the allowed origin nearest it (defaultSelfOrigin).
 */
export function selfOrigin(gridType: GridType, creature: Placed, direction: number): Point {
  const ux = Math.cos(direction);
  const uy = Math.sin(direction);
  const cells = footprint(gridType, creature.size, creature.cell.x, creature.cell.y);
  const { x: ox, y: oy } = spaceMiddle(gridType, creature);
  if (gridType === 'SQUARE') {
    const half = (SQUARE_SIDE[creature.size] * FEET_PER_CELL) / 2;
    const tx = Math.abs(ux) < EPSILON ? Infinity : half / Math.abs(ux);
    const ty = Math.abs(uy) < EPSILON ? Infinity : half / Math.abs(uy);
    const t = Math.min(tx, ty);
    return { x: ox + t * ux, y: oy + t * uy };
  }
  // The ray's span inside each hex, joined from the start while they touch
  const spans: [number, number][] = [];
  for (const c of cells) {
    const count = cellCorners(gridType, c.x, c.y);
    let enter = -Infinity;
    let leave = Infinity;
    for (let i = 0; i < count && enter <= leave; i++) {
      const j = (i + 1) % count;
      // The edge's outward normal for corners in screen-clockwise order
      const nx = CELL[2 * j + 1] - CELL[2 * i + 1];
      const ny = -(CELL[2 * j] - CELL[2 * i]);
      const denominator = nx * ux + ny * uy;
      const distance = nx * (CELL[2 * i] - ox) + ny * (CELL[2 * i + 1] - oy);
      if (Math.abs(denominator) < EPSILON) {
        if (distance < -EPSILON) enter = Infinity;
      } else if (denominator > 0) {
        leave = Math.min(leave, distance / denominator);
      } else {
        enter = Math.max(enter, distance / denominator);
      }
    }
    if (enter <= leave + EPSILON) spans.push([enter, leave]);
  }
  spans.sort((a, b) => a[0] - b[0]);
  let reach = 0;
  for (const [enter, leave] of spans) if (enter <= reach + EPSILON) reach = Math.max(reach, leave);
  return { x: ox + reach * ux, y: oy + reach * uy };
}

/**
 * The cells whose outline holds a point in feet space, its edges included: one inside a cell, two on a side, and the
 * three or four that meet at a corner. Ordered by row, then column.
 */
export function cellsAtPoint(gridType: GridType, point: Point): Cell[] {
  const half = FEET_PER_CELL / 2;
  const { x: px, y: py } = point;
  let x0: number; let x1: number; let y0: number; let y1: number;
  if (gridType === 'SQUARE') {
    x0 = Math.floor(px / FEET_PER_CELL) - 1; x1 = x0 + 2;
    y0 = Math.floor(py / FEET_PER_CELL) - 1; y1 = y0 + 2;
  } else if (gridType === 'HEX_POINTY') {
    x0 = Math.floor(px / FEET_PER_CELL) - 1; x1 = Math.ceil(px / FEET_PER_CELL);
    y0 = Math.floor((py - 2 * HEX_R) / (1.5 * HEX_R)); y1 = Math.ceil(py / (1.5 * HEX_R));
  } else {
    x0 = Math.floor((px - 2 * HEX_R) / (1.5 * HEX_R)); x1 = Math.ceil(px / (1.5 * HEX_R));
    y0 = Math.floor(py / FEET_PER_CELL) - 1; y1 = Math.ceil(py / FEET_PER_CELL);
  }
  const limit = half + EPSILON;
  const cells: Cell[] = [];
  for (let y = y0; y <= y1; y++) {
    for (let x = x0; x <= x1; x++) {
      const centre = feetCentre(gridType, { x, y });
      const dx = px - centre.x;
      const dy = py - centre.y;
      // Inside when the point is within half a cell of the centre across each pair of opposite sides
      const inside = gridType === 'SQUARE'
        ? Math.abs(dx) <= limit && Math.abs(dy) <= limit
        : gridType === 'HEX_POINTY'
          ? Math.abs(dx) <= limit && Math.abs(dx / 2 + dy * SQRT3 / 2) <= limit && Math.abs(-dx / 2 + dy * SQRT3 / 2) <= limit
          : Math.abs(dy) <= limit && Math.abs(dx * SQRT3 / 2 + dy / 2) <= limit && Math.abs(-dx * SQRT3 / 2 + dy / 2) <= limit;
      if (inside) cells.push({ x, y });
    }
  }
  return cells;
}

/**
 * How far a point in feet space is from a creature, as the range to an area's point of origin (D246): the range to the
 * nearest cell holding the point, counted as range to a creature is (PHB p.192), so a point on a corner is as near as
 * the nearest square or hex that meets there.
 */
export function pointRangeFeet(gridType: GridType, diagonalRule: DiagonalRule, creature: Placed, point: Point): number {
  let best = Infinity;
  for (const cell of cellsAtPoint(gridType, point)) {
    best = Math.min(best, rangeFeet(gridType, diagonalRule, creature, { size: 'MEDIUM', cell }));
  }
  return best;
}
