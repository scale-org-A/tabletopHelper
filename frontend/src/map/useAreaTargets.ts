import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { AreaPlacement, Targeting } from '../types/combat';
import type { EncounterParticipant } from '../types/encounter';
import type { Cell, Point } from './grid';
import {
  affectedType, aimAt, areaSpec, beyondRange, coveredParticipants, defaultPlacement, dragTo, keyPlacement, moveTo,
  originDistance, originOf, rotateBy, templateCells, templateOutline, type AreaSense, type AreaSpec, type TemplateOutline,
} from './areaTemplate';
import { sideOf, targetVerdicts, type MapBoard, type TargetVerdict } from './targetEligibility';

/** What the canvas draws for a template and how it answers the user (D246); every point is in feet. */
export interface AreaTemplateView {
  cells: Cell[];
  outline: TemplateOutline;
  /** The point of origin, where the template is dragged from. */
  origin: Point;
  /**
   * How it moves: dragged to a point (a Self cone, cube or line along its user's edge), or not at all (a Self sphere).
   * 'aim', a drag that only turns it, is no longer given.
   */
  mode: 'move' | 'aim' | 'fixed';
  /** Whether it turns, so a handle at its far end turns it. */
  turns: boolean;
  /** The middle of its far end, where the turning handle sits; null for a sphere or cylinder. */
  handle: Point | null;
  /** Its far end's two corners, along which the handle may move aside to clear a token; null without a handle. */
  farEdge?: readonly [Point, Point] | null;
  /** Beyond its range, which only the DM may leave it at. */
  outOfRange: boolean;
  /**
   * Where a drag to this point would put the origin, or null to stay: snapped, held within range for a player, and for
   * a Self cone, cube or line the allowed point on its user's edge nearest it.
   */
  place: (point: Point) => Point | null;
  /** The template moved (dragged or tapped) toward a point. */
  moveTo: (point: Point) => void;
  /** The template turned to face a point. */
  aimAt: (point: Point) => void;
}

interface Options {
  actor: EncounterParticipant;
  participants: readonly EncounterParticipant[];
  targeting: Targeting | null | undefined;
  board: MapBoard | null;
  isDm: boolean;
  /** Whether the picker may aim with a template at all, as a spell whose targets have roles may not. */
  enabled: boolean;
  /** Its target limit; zero or less for any number. */
  maxTargets?: number;
  placement: AreaPlacement | null;
  onPlacement: (placement: AreaPlacement | null) => void;
  /** The targets the template chose, in the encounter's order, whenever they change. */
  onTargets: (ids: string[]) => void;
}

export interface AreaTargets {
  /** Whether the picker aims with a template: the action has an area to place and the map can place it. */
  active: boolean;
  spec: AreaSpec | null;
  view: AreaTemplateView | null;
  /** Each participant's verdict in the area: outside it, or unaffected by its type, are reasons not to choose them. */
  verdicts: Map<string, TargetVerdict>;
  /** Those the area covers. */
  covered: ReadonlySet<string>;
  /** The targets chosen: those it affects, less those unticked, plus those the DM added. */
  selected: string[];
  /** Ticks or unticks one: a player only one inside the area. */
  toggle: (id: string) => void;
  /** Whether a player may tick or untick one now. */
  canToggle: (id: string) => boolean;
  /** Turns the template by some degrees, for buttons. */
  rotate: (degrees: number) => void;
  /** Handles a key on the map: arrows move, Q and E turn; true when it used the key. */
  key: (key: string) => boolean;
  /** How far the point of origin is from the user, when measured. */
  originFeet: number | null;
  /** Where the template is now. */
  placement: AreaPlacement | null;
  /**
   * Whether the cast affects nobody in the area (the server's areaTargets NONE), its area acting only later on a creature
   * that enters it or starts or ends its turn there, as Cloud of Daggers' (PHB p.222): nobody is ticked or can be.
   */
  none: boolean;
}

const NO_VERDICTS = new Map<string, TargetVerdict>();
const NOBODY: ReadonlySet<string> = new Set();

/** Which creatures in its area a cast affects (the server's Targeting.areaTargets): chosen, none, or its own side's. */
export type AreaTargetsKind = 'CHOSEN' | 'NONE' | 'ALLIES';

/** Which creatures in its area a spell's cast affects (the server's Targeting.areaTargets), once the types carry it. */
export function areaTargetsOf(targeting: Targeting | null | undefined): AreaTargetsKind | null {
  const value = (targeting as { areaTargets?: string | null } | null | undefined)?.areaTargets;
  return value === 'CHOSEN' || value === 'NONE' || value === 'ALLIES' ? value : null;
}

/**
 * Whom an area is aimed for and whether its creatures are chosen (D246), from the server's areaTargets, which it works
 * out from what the spell does, and the target limit. The canTarget flags aren't read: they say whom a cast's listed
 * targets may be, and an area reaches whoever is in it, so Cloud of Daggers' and Spike Growth's once said "allies"
 * (review 25 recheck N1). Most areas affect everyone in them, so all those covered are ticked, and the template starts
 * on the user's foes, never on the user. ALLIES is a boon for the user's side (Mass Cure Wounds' "up to six creatures",
 * Circle of Power's "each friendly creature", Healing Spirit): the template starts round the user and its allies and
 * only they are ticked. CHOSEN (Destructive Wave's "each creature you choose", PHB p.231) and a target limit (Slow's
 * "up to six creatures") tick only foes; NONE (a cast that affects nobody, as Guardian of Faith's, PHB p.246, Spike
 * Growth's, PHB p.277, or Cloud of Daggers', PHB p.222) ticks nobody, and nobody can be added. The user adds or drops any
 * of the others.
 */
export function areaSense(maxTargets: number, areaTargets: AreaTargetsKind | null = null):
  { sense: AreaSense; chooses: boolean; none?: true } {
  if (areaTargets === 'NONE') return { sense: 'enemies', chooses: true, none: true };
  if (areaTargets === 'ALLIES') return { sense: 'allies', chooses: true };
  return { sense: 'enemies', chooses: areaTargets === 'CHOSEN' || maxTargets > 0 };
}

/**
 * Aiming an area with its template on the Battle Map (D246, phase 4). The template starts at the right origin and the
 * creatures it covers under the map's Coverage Rule become the targets, worked out once per move of the template, not
 * per frame. The user may untick one it covers (Sculpt Spells, Careful Spell, a Self area's choice of creatures, or the
 * DM's judgement); a player can't tick one outside it, the DM can, as an override. What the user unticked stays out and
 * what the DM added stays in as the template moves. A creature of a type the area doesn't affect is left out but never
 * refused; one of no known type counts as affected. A spell whose creatures are chosen ticks only those of the side it
 * is cast for (areaSense). A placement the caller gave is kept: going inactive puts back the one given, so a template
 * shown again starts where it was.
 */
export function useAreaTargets(options: Options): AreaTargets {
  const { actor, participants, targeting, board, isDm, enabled, placement, onPlacement, onTargets } = options;
  const maxTargets = options.maxTargets ?? 0;
  const { sense, chooses, none } = areaSense(maxTargets, areaTargetsOf(targeting));
  const spec = useMemo(() => (enabled ? areaSpec(targeting) : null), [enabled, targeting]);
  const actorPlaced = board?.placed.has(actor.id) ?? false;
  // A Self area needs its user on the map; an area on a point can still be placed by a user who isn't
  const active = !!spec && !!board && (!spec.self || actorPlaced);
  const latest = useRef({ board, spec, placement, isDm, actorId: actor.id });
  latest.current = { board, spec, placement, isDm, actorId: actor.id };

  // The template starts somewhere sensible as soon as it can be drawn; when it can't, the placement given goes back
  // (undefined while inactive: none recorded)
  const given = useRef<AreaPlacement | null | undefined>(undefined);
  useEffect(() => {
    if (active && board && spec) {
      if (given.current === undefined) given.current = placement;
      if (!placement) onPlacement(defaultPlacement(board, spec, actor.id, participants, sense));
    } else if (!active && given.current !== undefined) {
      const restore = given.current;
      given.current = undefined;
      if (placement !== restore) onPlacement(restore);
    }
  }, [active, board, spec, placement, actor.id, participants, onPlacement, sense]);

  // The covered cells and creatures, once per placement or map change
  const cells = useMemo(() => (active && board && spec && placement
    ? templateCells(board, spec, actor.id, placement) ?? [] : []), [active, board, spec, placement, actor.id]);
  const covered = useMemo(() => (board && cells.length > 0 ? coveredParticipants(board, cells) : NOBODY),
    [board, cells]);

  // Who may be chosen at all, by the shared rule less sides and range: an area affects whoever is in it
  const base = useMemo(() => (active
    ? targetVerdicts(actor, participants, [], { targeting }, board)
    : NO_VERDICTS), [active, actor, participants, targeting, board]);
  const verdicts = useMemo(() => {
    if (!active || !spec) return NO_VERDICTS;
    const result = new Map<string, TargetVerdict>();
    for (const p of participants) {
      const verdict = base.get(p.id);
      if (!verdict) continue;
      let reason = verdict.reason;
      // One not on the map isn't measured, as the server skips it
      if (reason === null && !covered.has(p.id) && board?.placed.has(p.id)) reason = 'Outside the area';
      else if (reason === null && covered.has(p.id) && !affectedType(p, spec.affectsOnly)) {
        reason = `Unaffected (only ${spec.affectsOnly.map(t => t.toLowerCase()).join(' or ')})`;
      }
      result.set(p.id, { eligible: reason === null, reason, distance: verdict.distance });
    }
    return result;
  }, [active, spec, participants, base, covered, board]);

  // Those the area ticks unless unticked: in it and eligible, but not a Self area's own user, and for a spell whose
  // creatures are chosen only those of the side it is cast for
  const affects = useCallback((p: EncounterParticipant) => {
    if (!spec || !covered.has(p.id) || verdicts.get(p.id)?.eligible !== true) return false;
    if (spec.self && p.id === actor.id) return false;
    if (none) return false;
    if (!chooses) return true;
    const friendly = p.id === actor.id || sideOf(p) === sideOf(actor);
    return (sense === 'allies') === friendly;
  }, [spec, covered, verdicts, actor, chooses, sense, none]);

  // What the user unticked (out while covered) and what was added beyond the area's own (the DM's overrides, or a
  // player's tick on one the area doesn't tick itself), both kept as the template moves
  const [excluded, setExcluded] = useState<ReadonlySet<string>>(NOBODY);
  const [added, setAdded] = useState<ReadonlySet<string>>(NOBODY);
  const sent = useRef<string | null>(null);
  useEffect(() => {
    setExcluded(NOBODY);
    setAdded(NOBODY);
    sent.current = null;
  }, [spec]);

  const selected = useMemo(() => {
    if (!active) return [];
    const ids = participants
      .filter(p => (affects(p) && !excluded.has(p.id))
        || (added.has(p.id) && (covered.has(p.id) || isDm || !board?.placed.has(p.id))))
      .map(p => p.id);
    return maxTargets > 0 ? ids.slice(0, maxTargets) : ids;
  }, [active, participants, affects, excluded, added, covered, isDm, board, maxTargets]);

  useEffect(() => {
    if (!active) {
      sent.current = null;
      return;
    }
    const key = selected.join(',');
    if (sent.current === key) return;
    sent.current = key;
    onTargets(selected);
  }, [active, selected, onTargets]);

  const canToggle = useCallback((id: string) => {
    // A cast that affects nobody takes no targets, which the server would ignore (D246)
    if (none) return false;
    if (selected.includes(id)) return true;
    if (maxTargets > 0 && selected.length >= maxTargets) return false;
    return isDm || verdicts.get(id)?.eligible === true;
  }, [none, selected, maxTargets, isDm, verdicts]);

  const toggle = useCallback((id: string) => {
    if (!canToggle(id)) return;
    const participant = participants.find(p => p.id === id);
    const byDefault = !!participant && affects(participant);
    const without = (set: ReadonlySet<string>) => {
      const next = new Set(set);
      next.delete(id);
      return next;
    };
    const withIt = (set: ReadonlySet<string>) => new Set(set).add(id);
    if (selected.includes(id)) {
      setAdded(without);
      if (byDefault) setExcluded(withIt);
    } else {
      setExcluded(without);
      if (!byDefault) setAdded(withIt);
    }
  }, [canToggle, participants, affects, selected]);

  const update = useCallback((next: AreaPlacement | null) => {
    const current = latest.current.placement;
    if (next && (!current || next.x !== current.x || next.y !== current.y || next.direction !== current.direction)) {
      onPlacement(next);
    }
  }, [onPlacement]);

  const view = useMemo<AreaTemplateView | null>(() => {
    if (!active || !board || !spec || !placement) return null;
    const outline = templateOutline(board, spec, actor.id, placement);
    const origin = originOf(board, spec, actor.id, placement);
    if (!outline || !origin) return null;
    const farEdge: readonly [Point, Point] | null = !spec.round && outline.kind === 'polygon'
      ? spec.shape === 'CONE' ? [outline.points[1], outline.points[2]] : [outline.points[2], outline.points[3]]
      : null;
    const far = farEdge ? { x: (farEdge[0].x + farEdge[1].x) / 2, y: (farEdge[0].y + farEdge[1].y) / 2 } : null;
    return {
      cells, outline, origin,
      mode: spec.self && spec.round ? 'fixed' : 'move',
      turns: !spec.round,
      handle: far,
      farEdge,
      outOfRange: beyondRange(board, spec, actor.id, origin, placement.direction),
      place: point => {
        const { board: b, spec: s, placement: p, isDm: dm, actorId } = latest.current;
        return b && s && p ? dragTo(b, s, actorId, p, point, !dm) : null;
      },
      moveTo: point => {
        const { board: b, spec: s, placement: p, isDm: dm, actorId } = latest.current;
        if (b && s && p) update(moveTo(b, s, actorId, p, point, !dm));
      },
      aimAt: point => {
        const { board: b, spec: s, placement: p, actorId } = latest.current;
        if (b && s && p) update(aimAt(b, s, actorId, p, point));
      },
    };
  }, [active, board, spec, placement, actor.id, cells, update]);

  const rotate = useCallback((degrees: number) => {
    const { board: b, spec: s, placement: p, actorId } = latest.current;
    if (b && s && p) update(rotateBy(b, s, actorId, p, degrees));
  }, [update]);

  const key = useCallback((pressed: string) => {
    const { board: b, spec: s, placement: p, isDm: dm, actorId } = latest.current;
    if (!b || !s || !p) return false;
    const next = keyPlacement(b, s, actorId, p, pressed, !dm);
    if (next === null) return ['ArrowRight', 'ArrowLeft', 'ArrowUp', 'ArrowDown'].includes(pressed) && !s.self;
    update(next);
    return true;
  }, [update]);

  const originFeet = active && board && spec && placement ? originDistance(board, spec, actor.id, placement, placement.direction) : null;

  return {
    active, spec, view, verdicts, covered, selected, toggle, canToggle, rotate, key, originFeet,
    placement: active ? placement : null, none: !!none,
  };
}
