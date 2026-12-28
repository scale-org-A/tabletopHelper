// Area Templates on the Battle Map (D246, phase 4): where a spell's or action's area goes, which cells it covers under
// the map's Coverage Rule and whom it affects. Pure functions over the map's board; the target pickers and the canvas
// share them, and the server works the same cells out again with AreaCoverage before a player's cast is charged.
import type { AreaPlacement, Targeting, TargetingArea } from '../types/combat';
import type { EncounterParticipant } from '../types/encounter';
import type { CreatureSize, GridType } from '../types/map';
import {
  FEET_PER_CELL, aroundCells, cellAt, cellKey, cellCentre, coveredCells, defaultSelfOrigin, emanationCells, feetCentre,
  footprint, hexCorners, outlineIntersections, placeSelf, pointRangeFeet, selfOrigins, spaceAround,
  spaceMiddle, templateCorners, type AreaTemplate, type Cell, type GridGeometry, type Point,
} from './grid';
import { TOUCH_FEET, sideOf, type MapBoard } from './targetEligibility';

export type AreaShape = NonNullable<TargetingArea['shape']>;

/** An area as the template draws it: its shape and size from the server's data, where it starts and how far it may go. */
export interface AreaSpec {
  shape: AreaShape;
  sizeFeet: number;
  /** A line's width; 5 unless the data says otherwise. */
  widthFeet: number;
  /** Whether it starts at its user (Self) rather than at a point within range. */
  self: boolean;
  /** A sphere or cylinder, which doesn't turn. */
  round: boolean;
  /** How far from its user a point of origin may be, or null when that isn't measured (Self, Sight, Special...). */
  rangeFeet: number | null;
  /** The creature types it alone affects, others in it being unaffected (D246); empty for any. */
  affectsOnly: string[];
  /**
   * For a sphere on a point, the size of an object centred there whose space the radius counts from, as range is:
   * Guardian of Faith's Large guardian (PHB p.246); null for an area measured from the point itself.
   */
  around: CreatureSize | null;
  /**
   * A cube centred on its point (Cloud of Daggers' "centered on a point you choose within range", PHB p.222): its range
   * is measured to its middle, and moving it puts its middle where it is moved to. Left out for any other area.
   */
  centred?: boolean;
}

/**
 * Whose side an area is aimed for (D246): against the user's foes, as Fireball, or for its own side, as Mass Cure
 * Wounds, which decides where the template starts and, for a spell whose creatures are chosen, which it ticks.
 */
export type AreaSense = 'enemies' | 'allies';

/** An area's `around` (a Targeting area's or a lasting area's), which the API types carry once generated again (D246). */
export function aroundOf(area: object | null | undefined): CreatureSize | null {
  return (area as { around?: CreatureSize | null } | null | undefined)?.around ?? null;
}

/** Whether an area (a Targeting area or a lasting area) is a cube centred on its point, once the types carry it (D246). */
export function centredOf(area: object | null | undefined): boolean {
  return (area as { centred?: boolean | null } | null | undefined)?.centred === true;
}

/**
 * The area a chosen spell or action is aimed with, or null when it has none to place: no area, or an area that isn't
 * where the cast lands, as Dragon's Breath's later exhalation or Meteor Swarm's four spheres (areaOnCast false).
 */
export function areaSpec(targeting: Targeting | null | undefined): AreaSpec | null {
  const area = targeting?.area;
  if (!targeting || !area?.shape || !area.sizeFeet || targeting.areaOnCast === false) return null;
  const self = area.origin === 'SELF';
  const rangeFeet = self ? null
    : targeting.rangeType === 'DISTANCE' ? targeting.rangeFeet ?? null
      : targeting.rangeType === 'TOUCH' ? TOUCH_FEET : null;
  const round = area.shape === 'SPHERE' || area.shape === 'CYLINDER';
  return {
    shape: area.shape,
    sizeFeet: area.sizeFeet,
    widthFeet: area.widthFeet ?? FEET_PER_CELL,
    self,
    round,
    rangeFeet,
    affectsOnly: targeting.affectsOnly ?? [],
    around: round && !self ? aroundOf(area) : null,
    ...(!self && area.shape === 'CUBE' && centredOf(area) ? { centred: true } : {}),
  };
}

const FEET_GEOMETRY: Record<GridType, GridGeometry> = {
  SQUARE: { gridType: 'SQUARE', cellSize: FEET_PER_CELL, offsetX: 0, offsetY: 0 },
  HEX_POINTY: { gridType: 'HEX_POINTY', cellSize: FEET_PER_CELL, offsetX: 0, offsetY: 0 },
  HEX_FLAT: { gridType: 'HEX_FLAT', cellSize: FEET_PER_CELL, offsetX: 0, offsetY: 0 },
};

export const radians = (degrees: number) => degrees * Math.PI / 180;

/** Degrees turned into [0, 360), to a tenth of a degree. */
export function normalDegrees(degrees: number): number {
  const turned = ((degrees % 360) + 360) % 360;
  return Math.round(turned * 10) / 10 % 360;
}

const distanceBetween = (a: Point, b: Point) => Math.sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y));

/** The point of a list nearest another, the first on a tie; null for none. */
function nearestOf(points: readonly Point[], to: Point): Point | null {
  let best: Point | null = null;
  let nearest = Infinity;
  for (const point of points) {
    const distance = distanceBetween(point, to);
    if (distance < nearest - 1e-9) {
      best = point;
      nearest = distance;
    }
  }
  return best;
}

/** The grid intersection nearest a point in feet space: a square's corner, or a hex's (DMG p.251). */
export function nearestIntersection(gridType: GridType, point: Point): Point {
  if (gridType === 'SQUARE') {
    return {
      x: Math.round(point.x / FEET_PER_CELL) * FEET_PER_CELL + 0,
      y: Math.round(point.y / FEET_PER_CELL) * FEET_PER_CELL + 0,
    };
  }
  const geometry = FEET_GEOMETRY[gridType];
  let best = point;
  let distance = Infinity;
  for (const corner of hexCorners(geometry, cellAt(geometry, point))) {
    const d = Math.hypot(corner.x - point.x, corner.y - point.y);
    if (d < distance) {
      distance = d;
      best = corner;
    }
  }
  return best;
}

/**
 * Where a point of origin snaps (DMG p.251, "Areas of Effect": an intersection of squares or hexes). A cube or line on a
 * square grid pointing straight along it snaps so its sides lie on the grid lines, as a 5-foot cube fills one square.
 */
export function snapOrigin(gridType: GridType, spec: AreaSpec, direction: number, point: Point): Point {
  const straight = Math.abs(direction / 90 - Math.round(direction / 90)) < 1e-9;
  if (gridType !== 'SQUARE' || spec.round || spec.shape === 'CONE' || !straight) {
    return nearestIntersection(gridType, point);
  }
  // A side's corner on an intersection, the origin the middle of that side
  const half = (spec.shape === 'LINE' ? spec.widthFeet : spec.sizeFeet) / 2;
  const angle = radians(direction);
  const vx = -Math.round(Math.sin(angle));
  const vy = Math.round(Math.cos(angle));
  const corner = nearestIntersection(gridType, { x: point.x - half * vx, y: point.y - half * vy });
  return { x: corner.x + half * vx + 0, y: corner.y + half * vy + 0 };
}

/** The middle of a creature's space in feet. */
export function middleOf(board: MapBoard, participantId: string): Point | null {
  const placed = board.placed.get(participantId);
  return placed ? spaceMiddle(board.gridType, placed) : null;
}

/** The template in feet space at an origin and a direction in degrees. */
function templateAt(spec: AreaSpec, origin: Point, direction: number): AreaTemplate {
  return { shape: spec.shape, sizeFeet: spec.sizeFeet, widthFeet: spec.widthFeet, origin, direction: radians(direction) };
}

/**
 * The point of origin the template is drawn from, or null when a Self area's user isn't on the map: a Self cone's,
 * cube's or line's the point on its user's edge the placement chose, or the default one when that point isn't allowed
 * there (D246; the server's AreaCoverage.placeSelf).
 */
export function originOf(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement): Point | null {
  if (!spec.self) return { x: placement.x, y: placement.y };
  const actor = board.placed.get(actorId);
  if (!actor) return null;
  if (spec.round) return middleOf(board, actorId);
  return placeSelf(board.gridType, actor, templateAt(spec, { x: placement.x, y: placement.y }, placement.direction));
}

/**
 * The cells the placed template covers, as the server works them out (D246): a Self sphere or cylinder every cell
 * within its radius of its user's space; a Self cone, cube or line from the point on that space's edge its user chose;
 * a sphere round an object every cell within its radius of the object's space; any other from its point of origin,
 * under the map's Coverage Rule. Null when a Self area's user isn't on the map.
 */
export function templateCells(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement): Cell[] | null {
  const actor = board.placed.get(actorId);
  if (spec.self && spec.round) {
    return actor
      ? emanationCells(board.gridType, board.diagonalRule, actor, spec.sizeFeet, board.widthCells, board.heightCells)
      : null;
  }
  if (spec.around) {
    return aroundCells(board.gridType, board.diagonalRule, spaceAround(board.gridType, spec.around, placement),
      spec.sizeFeet, board.widthCells, board.heightCells);
  }
  const origin = originOf(board, spec, actorId, placement);
  if (!origin) return null;
  return coveredCells(board.gridType, board.coverageRule, templateAt(spec, origin, placement.direction),
    board.widthCells, board.heightCells);
}

/** The participants whose space the cells cover in part or whole: a creature is affected if any of its cells is. */
export function coveredParticipants(board: MapBoard, cells: readonly Cell[]): Set<string> {
  const keys = new Set(cells.map(cellKey));
  const covered = new Set<string>();
  for (const [id, placed] of board.placed) {
    if (footprint(board.gridType, placed.size, placed.cell.x, placed.cell.y).some(c => keys.has(cellKey(c)))) {
      covered.add(id);
    }
  }
  return covered;
}

/** The template's outline for drawing, in feet: a circle, or a cone's, cube's or line's corners. */
export type TemplateOutline = { kind: 'circle'; centre: Point; radius: number } | { kind: 'polygon'; points: Point[] };

export function templateOutline(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement):
  TemplateOutline | null {
  const origin = originOf(board, spec, actorId, placement);
  if (!origin) return null;
  if (spec.round) {
    // A Self sphere reaches its radius from the edge of its user's space, a sphere round an object from the object's
    const space = spec.self ? footprintOf(board, actorId)
      : spec.around ? spaceAround(board.gridType, spec.around, origin) : null;
    return { kind: 'circle', centre: origin, radius: spec.sizeFeet + (space ? spaceRadius(board.gridType, space, origin) : 0) };
  }
  return { kind: 'polygon', points: templateCorners(templateAt(spec, origin, placement.direction)) };
}

function footprintOf(board: MapBoard, participantId: string): Cell[] | null {
  const placed = board.placed.get(participantId);
  return placed ? footprint(board.gridType, placed.size, placed.cell.x, placed.cell.y) : null;
}

// Half a space's width in feet from its middle, for drawing a sphere round it
function spaceRadius(gridType: GridType, space: readonly Cell[], middle: Point): number {
  let reach = 0;
  for (const cell of space) {
    const centre = feetCentre(gridType, cell);
    reach = Math.max(reach, Math.hypot(centre.x - middle.x, centre.y - middle.y));
  }
  return reach + FEET_PER_CELL / 2;
}

/** How far a point of origin is from the area's user, or null when it isn't measured or the user isn't on the map. */
export function originDistance(board: MapBoard, spec: AreaSpec, actorId: string, point: Point, direction = 0):
  number | null {
  const actor = board.placed.get(actorId);
  if (spec.self || !actor) return null;
  return pointRangeFeet(board.gridType, board.diagonalRule, actor, rangePoint(spec, point, direction));
}

/** Whether a point of origin is beyond the area's range from its user (D246); never for Self or an unmeasured range. */
export function beyondRange(board: MapBoard, spec: AreaSpec, actorId: string, point: Point, direction = 0): boolean {
  if (spec.rangeFeet === null) return false;
  const distance = originDistance(board, spec, actorId, point, direction);
  return distance !== null && distance > spec.rangeFeet;
}

/**
 * The point an area's range is measured to (the server's Area.middle): a centred cube's middle, half its side on from
 * its point of origin the way it points; any other area's point of origin.
 */
export function rangePoint(spec: AreaSpec, origin: Point, direction: number): Point {
  if (!spec.centred) return origin;
  const half = spec.sizeFeet / 2;
  const angle = radians(direction);
  return { x: origin.x + half * Math.cos(angle), y: origin.y + half * Math.sin(angle) };
}

// The snapped point of origin that puts a cube's middle on a point, pointing a direction
function originForMiddle(gridType: GridType, spec: AreaSpec, direction: number, middle: Point): Point {
  const half = spec.sizeFeet / 2;
  const angle = radians(direction);
  return snapOrigin(gridType, spec, direction,
    { x: middle.x - half * Math.cos(angle), y: middle.y - half * Math.sin(angle) });
}

/** The direction in degrees from one point toward another, snapped to steps of `step` degrees. */
export function directionTo(from: Point, to: Point, step = 5): number {
  if (Math.abs(to.x - from.x) < 1e-9 && Math.abs(to.y - from.y) < 1e-9) return 0;
  const degrees = Math.atan2(to.y - from.y, to.x - from.x) * 180 / Math.PI;
  return normalDegrees(Math.round(degrees / step) * step);
}

// ── A Self cone, cube or line on its user's edge (D246) ──────────────────────────────────────────────────────────────
//
// Its origin is an intersection on its user's outline that the template extends away from (DMG p.251, XGE p.86); the
// user chooses which, and the server checks a player's choice (AreaCoverage.selfOriginAllowed).

/**
 * A Self cone, cube or line pointing a direction: its origin `near` a point when given (the allowed origin nearest it),
 * else the default one for that direction; a Self sphere's is its user's middle.
 */
function aimed(board: MapBoard, spec: AreaSpec, actorId: string, direction: number, near: Point | null = null):
  AreaPlacement {
  const placement = { x: 0, y: 0, direction: normalDegrees(direction) };
  const actor = board.placed.get(actorId);
  if (!actor) return placement;
  if (spec.round) return { ...placement, ...middleOf(board, actorId)! };
  const template = templateAt(spec, { x: 0, y: 0 }, placement.direction);
  const origin = (near ? nearestOf(selfOrigins(board.gridType, actor, template), near) : null)
    ?? defaultSelfOrigin(board.gridType, actor, template);
  return { ...placement, x: origin.x, y: origin.y };
}

/**
 * The same Self template turned to a direction, its origin kept when it is one offered for that direction, else the
 * offered one nearest it. The server would take any origin that touches its user's space (selfOriginAllowed), but a
 * cube or line turned straight along the grid from a corner then has its sides through the middles of squares, so a
 * 15-foot cube catches 12 squares rather than 9 (review 25 recheck N2): the client offers only selfOrigins.
 */
function turnedSelf(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement, direction: number):
  AreaPlacement {
  const actor = board.placed.get(actorId);
  if (!actor) return placement;
  return aimed(board, spec, actorId, direction, originOf(board, spec, actorId, placement));
}

/**
 * A Self cone, cube or line aimed straight at a point: of the allowed origins for the direction from its user's middle,
 * each turned to face the point from itself, the one nearest where the default would be, so its middle line passes
 * through the point, as a cone at a creature next to its user catches it.
 */
function aimedThrough(board: MapBoard, spec: AreaSpec, actorId: string, point: Point): AreaPlacement {
  const actor = board.placed.get(actorId);
  const from = middleOf(board, actorId);
  if (!actor || !from) return { x: 0, y: 0, direction: 0 };
  return throughOptions(board, spec, actor, from, point)[0] ?? aimed(board, spec, actorId, directionTo(from, point));
}

// The Self placements aimed through a point, the one nearest the default first
function throughOptions(board: MapBoard, spec: AreaSpec, actor: { size: CreatureSize; cell: Cell }, from: Point,
  point: Point): AreaPlacement[] {
  const base = directionTo(from, point);
  const anchor = defaultSelfOrigin(board.gridType, actor, templateAt(spec, { x: 0, y: 0 }, base));
  const options: { placement: AreaPlacement; distance: number }[] = [];
  for (const origin of selfOrigins(board.gridType, actor, templateAt(spec, { x: 0, y: 0 }, base))) {
    const direction = directionTo(origin, point);
    // Turned to face the point, the origin must still be one offered for the new direction, so a corner aimed straight
    // along the grid, whose sides would pass through the middles of squares, isn't taken (review 25 recheck N2)
    if (selfOrigins(board.gridType, actor, templateAt(spec, origin, direction))
      .some(offered => distanceBetween(offered, origin) < 1e-9)) {
      options.push({ placement: { x: origin.x, y: origin.y, direction }, distance: distanceBetween(origin, anchor) });
    }
  }
  return options.sort((a, b) => a.distance - b.distance).map(option => option.placement);
}

// ── Where the template starts (D246) ────────────────────────────────────────────────────────────────────────────────

/**
 * Where the template starts (D246). Against foes (the default), it starts where it catches the most of the user's foes
 * and none of its own side where it can: an area on a point is centred on or beside a foe within range, a cube over
 * the foe's space, so that the user is never in it unless every choice puts it there, then as few of its side as can
 * be, then the most foes, then the nearest; a Self cone, cube or line aims through a foe the same way. For its own
 * side, as Mass Cure Wounds, the template starts round the user and its allies, catching as few foes as it can. With
 * no one to aim at, an area on a point starts within range in the direction of the nearest one wanted, or beside its
 * user, never on it.
 */
export function defaultPlacement(board: MapBoard, spec: AreaSpec, actorId: string,
  others: readonly EncounterParticipant[], sense: AreaSense = 'enemies'): AreaPlacement {
  const actor = others.find(p => p.id === actorId) ?? null;
  const from = middleOf(board, actorId);
  const living = others.filter(p => p.lifeState !== 'DEAD' && board.placed.has(p.id));
  const friendly = (p: EncounterParticipant) => p.id === actorId || (actor !== null && sideOf(p) === sideOf(actor));
  const wanted = living.filter(p => (sense === 'allies') === friendly(p) && !(spec.self && p.id === actorId));
  const spared = living.filter(p => (sense === 'allies') !== friendly(p));
  const near = (p: EncounterParticipant) => {
    const point = middleOf(board, p.id)!;
    return from ? distanceBetween(point, from) : 0;
  };
  const byNearness = [...wanted].sort((a, b) => near(a) - near(b));

  // A choice's score, lower first: the user caught (against foes), those spared caught, foes or friends missed, distance
  const score = (placement: AreaPlacement, distance: number): number[] | null => {
    const cells = templateCells(board, spec, actorId, placement);
    if (!cells || cells.length === 0) return null;
    const covered = coveredParticipants(board, cells);
    const hit = wanted.filter(p => covered.has(p.id)).length;
    if (hit === 0) return null;
    return [sense === 'enemies' && covered.has(actorId) ? 1 : 0, spared.filter(p => covered.has(p.id)).length, -hit,
      distance];
  };
  const best = (choices: { placement: AreaPlacement; distance: number }[]): AreaPlacement | null => {
    let chosen: AreaPlacement | null = null;
    let lowest: number[] | null = null;
    for (const { placement, distance } of choices) {
      const s = score(placement, distance);
      if (s && (lowest === null || lower(s, lowest))) {
        chosen = placement;
        lowest = s;
      }
    }
    return chosen;
  };

  if (spec.self) {
    const placed = board.placed.get(actorId);
    if (spec.round || !placed || !from) return aimed(board, spec, actorId, 0);
    const choices = byNearness.slice(0, 5).flatMap(p => throughOptions(board, spec, placed, from, middleOf(board, p.id)!)
      .map(placement => ({ placement, distance: near(p) })));
    const fallback = living.filter(p => p.id !== actorId).sort((a, b) => near(a) - near(b))[0];
    return best(choices)
      ?? (fallback ? aimedThrough(board, spec, actorId, middleOf(board, fallback.id)!) : aimed(board, spec, actorId, 0));
  }

  const inRange = (point: Point) => !beyondRange(board, spec, actorId, point);
  const choices: { placement: AreaPlacement; distance: number }[] = [];
  for (const p of byNearness) {
    const placed = board.placed.get(p.id)!;
    const middle = middleOf(board, p.id)!;
    for (const point of [middle, ...outlineIntersections(board.gridType, placed)]) {
      const origin = startingAt(board.gridType, spec, point);
      if (inRange(origin)) choices.push({ placement: { x: origin.x, y: origin.y, direction: 0 }, distance: near(p) });
    }
  }
  const chosen = best(choices);
  if (chosen) return chosen;

  // No one wanted within range: toward the nearest, as far as the range goes, else beside the user
  const target = byNearness[0] ? middleOf(board, byNearness[0].id) : null;
  if (from && target) {
    const steps = Math.ceil(distanceBetween(from, target) / FEET_PER_CELL);
    for (let i = steps; i > 0; i--) {
      const t = i / steps;
      const origin = startingAt(board.gridType, spec,
        { x: from.x + (target.x - from.x) * t, y: from.y + (target.y - from.y) * t });
      if (inRange(origin) && (sense === 'allies' || !coveredByOrigin(board, spec, actorId, origin))) {
        return { x: origin.x, y: origin.y, direction: 0 };
      }
    }
  }
  if (from) {
    const reach = spec.sizeFeet + (spec.round ? 0 : spec.sizeFeet) + FEET_PER_CELL;
    const away = sense === 'allies' ? 0 : Math.min(reach, spec.rangeFeet ?? reach);
    const origin = startingAt(board.gridType, spec, { x: from.x + away, y: from.y });
    return { x: origin.x, y: origin.y, direction: 0 };
  }
  const anchor = target ?? cellCentre(FEET_GEOMETRY[board.gridType],
    { x: Math.floor(board.widthCells / 2), y: Math.floor(board.heightCells / 2) });
  const origin = startingAt(board.gridType, spec, anchor);
  return { x: origin.x, y: origin.y, direction: 0 };
}

// Whether one score comes before another: the first place they differ is lower
function lower(a: readonly number[], b: readonly number[]): boolean {
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return a[i] < b[i];
  return false;
}

// Whether the user is in the template at an origin pointing right
function coveredByOrigin(board: MapBoard, spec: AreaSpec, actorId: string, origin: Point): boolean {
  const cells = templateCells(board, spec, actorId, { x: origin.x, y: origin.y, direction: 0 });
  return !!cells && coveredParticipants(board, cells).has(actorId);
}

/**
 * The snapped origin of an area on a point meant to be centred on a point, pointing right: a sphere's centre on the
 * nearest intersection, a cube's near face half its side back so the cube sits over the point, as Cloud of Daggers'
 * 5-foot cube fills the square of the creature it is put on.
 */
function startingAt(gridType: GridType, spec: AreaSpec, point: Point): Point {
  if (spec.shape === 'CUBE') return originForMiddle(gridType, spec, 0, point);
  return snapOrigin(gridType, spec, 0, point);
}

// ── Moving and turning (D246) ───────────────────────────────────────────────────────────────────────────────────────

/**
 * The placement after the template is moved to a point (a drag, a tap or an arrow key): an area on a point snaps
 * there, a centred cube its middle, unless that is beyond its range and `limitRange` holds, when it stays (null). A Self cone, cube or line slides
 * its origin to the allowed one nearest the point when the point is within a cell of one, and otherwise turns to aim
 * through the point. A Self sphere or cylinder doesn't move.
 */
export function moveTo(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement, point: Point,
  limitRange: boolean): AreaPlacement | null {
  if (spec.self) {
    if (spec.round) return null;
    const actor = board.placed.get(actorId);
    if (!actor) return null;
    const slid = nearestOf(selfOrigins(board.gridType, actor, templateAt(spec, point, placement.direction)), point);
    if (slid && distanceBetween(slid, point) <= FEET_PER_CELL) {
      return slid.x === placement.x && slid.y === placement.y ? placement : { ...placement, x: slid.x, y: slid.y };
    }
    return aimedThrough(board, spec, actorId, point);
  }
  const origin = spec.centred ? originForMiddle(board.gridType, spec, placement.direction, point)
    : snapOrigin(board.gridType, spec, placement.direction, point);
  if (limitRange && beyondRange(board, spec, actorId, origin, placement.direction)) return null;
  if (origin.x === placement.x && origin.y === placement.y) return placement;
  return { ...placement, x: origin.x, y: origin.y };
}

/**
 * Where a drag of the template's body to a point would put its origin, or null to stay: an area on a point as moveTo
 * snaps it; a Self cone, cube or line at the allowed origin on its user's edge nearest the point, never off it.
 */
export function dragTo(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement, point: Point,
  limitRange: boolean): Point | null {
  if (spec.self) {
    const actor = board.placed.get(actorId);
    if (spec.round || !actor) return null;
    return nearestOf(selfOrigins(board.gridType, actor, templateAt(spec, point, placement.direction)), point);
  }
  // The body is dragged by its point of origin; a centred cube moves by its middle
  const next = moveTo(board, spec, actorId, placement, rangePoint(spec, point, placement.direction), limitRange);
  return next ? { x: next.x, y: next.y } : null;
}

/**
 * The placement turned to face a point (a rotation handle's drag): from its own origin, which a Self one keeps while
 * it is one offered for the new direction and otherwise moves to the offered origin nearest it; spheres don't turn.
 */
export function aimAt(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement, point: Point):
  AreaPlacement {
  if (spec.round) return placement;
  if (spec.self) {
    const origin = originOf(board, spec, actorId, placement);
    return origin ? turnedSelf(board, spec, actorId, placement, directionTo(origin, point)) : placement;
  }
  return turned(board, spec, placement,
    directionTo(rangePoint(spec, { x: placement.x, y: placement.y }, placement.direction), point));
}

/** The placement turned by some degrees: a Self one stays on its user's edge, a point one is snapped again. */
export function rotateBy(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement, degrees: number):
  AreaPlacement {
  if (spec.round) return placement;
  const direction = normalDegrees(placement.direction + degrees);
  return spec.self ? turnedSelf(board, spec, actorId, placement, direction) : turned(board, spec, placement, direction);
}

// A point template turned, its origin snapped for the new direction (a cube's side back on the grid lines); a centred
// cube turns about its middle
function turned(board: MapBoard, spec: AreaSpec, placement: AreaPlacement, direction: number): AreaPlacement {
  const from = { x: placement.x, y: placement.y };
  const origin = spec.centred
    ? originForMiddle(board.gridType, spec, direction, rangePoint(spec, from, placement.direction))
    : snapOrigin(board.gridType, spec, direction, from);
  return { x: origin.x, y: origin.y, direction };
}

/**
 * The keys that move and turn a template: arrows move it a cell, Q and E turn it. A Self cone's, cube's or line's arrow
 * slides its origin along its user's edge that way, or, with no room to slide, points it that way.
 */
export function keyPlacement(board: MapBoard, spec: AreaSpec, actorId: string, placement: AreaPlacement, key: string,
  limitRange: boolean): AreaPlacement | null {
  const turns: Record<string, number> = { q: -15, Q: -15, e: 15, E: 15, '[': -15, ']': 15 };
  if (key in turns) return spec.round ? null : rotateBy(board, spec, actorId, placement, turns[key]);
  const steps: Record<string, [number, number]> = {
    ArrowRight: [1, 0], ArrowLeft: [-1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1],
  };
  const step = steps[key];
  if (!step) return null;
  if (spec.self) {
    const actor = board.placed.get(actorId);
    const origin = originOf(board, spec, actorId, placement);
    if (spec.round || !actor || !origin) return null;
    const slid = nearestOf(selfOrigins(board.gridType, actor, templateAt(spec, origin, placement.direction)),
      { x: origin.x + step[0] * FEET_PER_CELL, y: origin.y + step[1] * FEET_PER_CELL });
    if (slid && (slid.x !== origin.x || slid.y !== origin.y)) return { ...placement, x: slid.x, y: slid.y };
    return turnedSelf(board, spec, actorId, placement, directionTo({ x: 0, y: 0 }, { x: step[0], y: step[1] }));
  }
  const from = rangePoint(spec, { x: placement.x, y: placement.y }, placement.direction);
  return moveTo(board, spec, actorId, placement,
    { x: from.x + step[0] * FEET_PER_CELL, y: from.y + step[1] * FEET_PER_CELL }, limitRange);
}

/**
 * Whether an area that affects only some creature types affects this creature (D246): one of no known type always
 * counts, as the server never refuses it.
 */
export function affectedType(p: EncounterParticipant, affectsOnly: readonly string[]): boolean {
  const type = p.creatureType?.toLowerCase();
  if (!type || affectsOnly.length === 0) return true;
  return affectsOnly.some(t => type.includes(t.toLowerCase()));
}

/** A short description of the template, for a caption or a screen reader: "20-ft sphere", "15-ft cone pointing 90°". */
export function describeArea(spec: AreaSpec, placement: AreaPlacement | null): string {
  const shape = spec.shape.toLowerCase();
  const size = spec.shape === 'LINE' ? `${spec.sizeFeet}-ft line, ${spec.widthFeet} ft wide` : `${spec.sizeFeet}-ft ${shape}`;
  return spec.round || !placement ? size : `${size} pointing ${Math.round(placement.direction)}°`;
}
