// The cells a chosen action reaches from its user's token, as the Battle Map shades them (D246)
import type { Targeting } from '../types/combat';
import { FEET_PER_CELL, footprint, rangeFeet, type Cell, type Placed } from './grid';
import { TOUCH_FEET, type MapBoard } from './targetEligibility';

/** What the overlay shades: the cells within normal range or reach, and those past it within long range. */
export interface RangeBands {
  normal: Cell[];
  long: Cell[];
  /** The feet each band reaches to, for the overlay's caption. */
  normalFeet: number;
  longFeet: number | null;
}

/**
 * The normal and long reach of an action, or null when it has none to draw: a distance's range and long range, a melee
 * attack's reach (or, thrown, its range and long range past it), a touch's 5 feet. Self, Sight, Unlimited, Special and
 * a spell's area have nothing to draw here (areas are phase 4).
 */
export function reachOf(targeting: Targeting | null | undefined): { normal: number; long: number | null } | null {
  if (!targeting) return null;
  const long = targeting.longRangeFeet ?? null;
  switch (targeting.rangeType) {
    case 'DISTANCE':
      if (targeting.area?.origin === 'SELF' || targeting.rangeFeet == null) return null;
      return { normal: targeting.rangeFeet, long: long != null && long > targeting.rangeFeet ? long : null };
    case 'REACH': {
      const normal = Math.max(targeting.reachFeet ?? 5, targeting.rangeFeet ?? 0);
      return { normal, long: long != null && long > normal ? long : null };
    }
    case 'TOUCH':
      return { normal: TOUCH_FEET, long: null };
    default:
      return null;
  }
}

/**
 * The cells an action reaches from the actor's token, in one pass over the box round it clipped to the map, counted as
 * range is (PHB p.192): from the actor's space to a Medium creature in the cell, under the map's Diagonal Rule. The
 * actor's own cells are left out. Null when the actor isn't on the map or the action reaches nothing to draw.
 */
export function rangeBands(board: MapBoard | null, actorId: string, targeting: Targeting | null | undefined):
  RangeBands | null {
  const reach = reachOf(targeting);
  const actor = board?.placed.get(actorId);
  if (!board || !reach || !actor) return null;
  const furthest = reach.long ?? reach.normal;
  const steps = Math.ceil(furthest / FEET_PER_CELL) + 1;
  const own = footprint(board.gridType, actor.size, actor.cell.x, actor.cell.y);
  const ownKeys = new Set(own.map(c => `${c.x},${c.y}`));
  let minX = Infinity; let minY = Infinity; let maxX = -Infinity; let maxY = -Infinity;
  for (const c of own) {
    minX = Math.min(minX, c.x); maxX = Math.max(maxX, c.x); minY = Math.min(minY, c.y); maxY = Math.max(maxY, c.y);
  }
  const normal: Cell[] = [];
  const long: Cell[] = [];
  for (let y = Math.max(0, minY - steps); y <= Math.min(board.heightCells - 1, maxY + steps); y++) {
    for (let x = Math.max(0, minX - steps); x <= Math.min(board.widthCells - 1, maxX + steps); x++) {
      if (ownKeys.has(`${x},${y}`)) continue;
      const feet = rangeFeet(board.gridType, board.diagonalRule, actor, { size: 'MEDIUM', cell: { x, y } } as Placed);
      if (feet <= reach.normal) normal.push({ x, y });
      else if (reach.long !== null && feet <= reach.long) long.push({ x, y });
    }
  }
  return { normal, long, normalFeet: reach.normal, longFeet: reach.long };
}

/** Where a weapon attack's target is: within reach or normal range, at long range, or beyond (PHB p.195). */
export type RangeBand = 'normal' | 'long' | 'beyond';

/** The band a target `feet` away is in for this action, or null when it isn't measured. */
export function bandAt(targeting: Targeting | null | undefined, feet: number | null): RangeBand | null {
  const reach = reachOf(targeting);
  if (!reach || feet === null) return null;
  if (feet <= reach.normal) return 'normal';
  return reach.long !== null && feet <= reach.long ? 'long' : 'beyond';
}
