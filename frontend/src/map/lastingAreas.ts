// Lasting areas on the Battle Map (D246 phase 5): the areas of Spell Effects that stay where they were put, as Moonbeam's
// beam, or move with their caster, as Spirit Guardians' spirits. Pure functions over the map's board and the encounter's
// participants; the map works the cells out once per change of either, not per frame. A hidden caster's areas never
// reach a player, since the Player View leaves the caster out altogether.
import type { AreaPlacement, Targeting } from '../types/combat';
import type { EncounterParticipant, LastingArea, SpellEffect } from '../types/encounter';
import { FEET_PER_CELL, type Cell, type Point } from './grid';
import { aroundOf, centredOf, templateCells, templateOutline, type AreaSpec, type TemplateOutline } from './areaTemplate';
import type { MapBoard } from './targetEligibility';

/** One lasting area as the map draws it: its cells, its outline and a label naming its spell and caster. */
export interface LastingAreaView {
  effectId: string;
  casterId: string;
  spell: string;
  /** "Moonbeam (Mira)". */
  label: string;
  cells: Cell[];
  outline: TemplateOutline;
  /**
   * Where the label hangs from, in feet: the middle of the outline's top edge, the label above it, so that it covers
   * neither the area's middle nor the token there, as Spirit Guardians' caster (review 25).
   */
  labelAt: Point;
}

/** The template spec of a lasting area: its shape and size, with no range, since its use moves it, not its caster. */
export function lastingSpec(area: LastingArea): AreaSpec {
  return {
    shape: area.shape,
    sizeFeet: area.sizeFeet,
    widthFeet: area.widthFeet ?? FEET_PER_CELL,
    self: area.origin === 'SELF',
    round: area.shape === 'SPHERE' || area.shape === 'CYLINDER',
    rangeFeet: null,
    affectsOnly: [],
    // Guardian of Faith's reach round its Large guardian (PHB p.246)
    around: aroundOf(area),
    // Cloud of Daggers' cube, centred on its point (PHB p.222)
    ...(centredOf(area) ? { centred: true } : {}),
  };
}

/** A Self sphere or cylinder needs no placement: it surrounds its caster wherever the caster goes. */
const AROUND_CASTER: AreaPlacement = { x: 0, y: 0, direction: 0 };

/** Where a lasting area sits now, or null when it can't be drawn: placed nowhere yet, or its caster off the map. */
export function placementOf(area: LastingArea): AreaPlacement | null {
  if (area.placement) return area.placement;
  return area.origin === 'SELF' && (area.shape === 'SPHERE' || area.shape === 'CYLINDER') ? AROUND_CASTER : null;
}

/** The middle of an outline's top edge: above a circle's centre, or the polygon's middle across at its highest point. */
function topOf(outline: TemplateOutline): Point {
  if (outline.kind === 'circle') return { x: outline.centre.x, y: outline.centre.y - outline.radius };
  const xs = outline.points.map(p => p.x);
  return { x: (Math.min(...xs) + Math.max(...xs)) / 2, y: Math.min(...outline.points.map(p => p.y)) };
}

/** One effect's area as drawn, or null when it has none on the map. */
export function lastingAreaView(board: MapBoard, caster: EncounterParticipant, effect: SpellEffect):
  LastingAreaView | null {
  const area = effect.area;
  if (!area) return null;
  const placement = placementOf(area);
  if (!placement) return null;
  const spec = lastingSpec(area);
  const cells = templateCells(board, spec, caster.id, placement);
  const outline = templateOutline(board, spec, caster.id, placement);
  if (!cells || !outline) return null;
  return {
    effectId: effect.id,
    casterId: caster.id,
    spell: effect.spell,
    label: `${effect.spell} (${caster.displayName})`,
    cells,
    outline,
    labelAt: topOf(outline),
  };
}

/** Every lasting area the participants' Spell Effects have on the map, in the encounter's order. */
export function lastingAreaViews(board: MapBoard | null, participants: readonly EncounterParticipant[]):
  LastingAreaView[] {
  if (!board) return [];
  const views: LastingAreaView[] = [];
  for (const caster of participants) {
    for (const effect of caster.activeEffects ?? []) {
      const view = lastingAreaView(board, caster, effect);
      if (view) views.push(view);
    }
  }
  return views;
}

// The areas that leave creatures alone by default, as the server's LastingAreas starts them: the caster and its allies
// (Spirit Guardians, PHB p.278; Guardian of Faith, PHB p.246), or the caster (Cordon of Arrows, PHB p.228)
const SPARING = new Set(['spirit guardians', 'guardian of faith', 'cordon of arrows']);

/**
 * Whether a spell's area always leaves its own caster alone, so the caster is no choice in who it spares (review 25
 * recheck L-N5): the same three, as the server's LastingAreas.sparesCaster keeps the caster spared whatever is sent.
 */
export function sparesCaster(spell: string): boolean {
  return SPARING.has(spell.toLowerCase());
}

/**
 * Whether a Spell Effect's area leaves chosen creatures alone, so who it spares can be changed (D246, phase 5): one of
 * the spells that do, or one that spares someone now. Not the current list's length alone, so the choice stays once the
 * list is emptied (review 25 M1).
 */
export function sparesCreatures(effect: SpellEffect): boolean {
  if (!effect.area) return false;
  return SPARING.has(effect.spell.toLowerCase()) || (effect.area.unaffectedIds ?? []).length > 0;
}

/** Whether a Spell Effect's area sits on a point the effect's own use moves, as Moonbeam's beam (PHB p.261). */
export function movableArea(effect: SpellEffect): boolean {
  return effect.area?.origin === 'POINT';
}

/**
 * A lasting area as targeting the template can aim, for moving it with its effect's use: its shape and size, and no
 * range measured from the caster, since the spell measures the move from where the area is (Moonbeam's 60 feet, PHB
 * p.261), which the DM judges on the map.
 */
export function lastingTargeting(area: LastingArea): Targeting {
  return {
    affectsOnly: [],
    noEffectOn: [],
    targetTypes: [],
    rangeType: 'SPECIAL',
    area: {
      shape: area.shape, origin: area.origin, sizeFeet: area.sizeFeet, widthFeet: area.widthFeet ?? null,
      ...(aroundOf(area) ? { around: aroundOf(area) } : {}),
      ...(centredOf(area) ? { centred: true } : {}),
    },
  };
}
