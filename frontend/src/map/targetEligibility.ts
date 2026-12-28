// Who an action may target (D246): one rule for the spell target step, the monster action chips, the multiattack
// picker and the Battle Map's pick mode, so they never disagree. Each participant is either eligible or ineligible for a
// short reason; a player can't pick an ineligible one, the DM can, as an override the UI marks.
import type { EncounterParticipant } from '../types/encounter';
import type { Targeting } from '../types/combat';
import type { BattleMap } from '../types/map';
import { BANISHED, PLANE_SHIFTED, hasCondition, reachable } from '../utils/spellEffects';
import { incapacitatingCondition } from '../utils/turnEconomy';
import { rangeFeet, type Placed } from './grid';

/** The map's grid and where each token is, for measuring; built once per map change. */
export interface MapBoard {
  gridType: BattleMap['gridType'];
  diagonalRule: BattleMap['diagonalRule'];
  /** Which cells an Area Template covers (D246). */
  coverageRule: BattleMap['coverageRule'];
  widthCells: number;
  heightCells: number;
  placed: ReadonlyMap<string, Placed>;
}

/** The board of a map, or null when the encounter has none. */
export function mapBoard(map: BattleMap | null | undefined): MapBoard | null {
  if (!map) return null;
  const placed = new Map<string, Placed>();
  for (const token of map.tokens) placed.set(token.participantId, { size: token.size, cell: { x: token.x, y: token.y } });
  return {
    gridType: map.gridType, diagonalRule: map.diagonalRule, coverageRule: map.coverageRule, widthCells: map.widthCells,
    heightCells: map.heightCells, placed,
  };
}

/** The range in feet between two participants' tokens, or null when either isn't on the map (D246). */
export function distanceBetween(board: MapBoard | null, a: string, b: string): number | null {
  const from = board?.placed.get(a);
  const to = board?.placed.get(b);
  if (!board || !from || !to) return null;
  return rangeFeet(board.gridType, board.diagonalRule, from, to);
}

/** A touch reaches a creature within 5 feet, as the server counts it. */
export const TOUCH_FEET = 5;

/**
 * The furthest an action reaches a creature in feet, or null when it isn't measured: a weapon's or ranged attack's
 * long range (or its normal one, with none), a melee attack's reach or, if it can also be thrown, its long range; a
 * touch's 5 feet. Self, Sight, Unlimited and Special aren't measured, nor an area's creatures (D246, phase 4).
 */
export function furthestFeet(targeting: Targeting | null | undefined): number | null {
  if (!targeting) return null;
  const far = targeting.longRangeFeet ?? targeting.rangeFeet ?? null;
  switch (targeting.rangeType) {
    case 'DISTANCE': return far;
    case 'REACH': return Math.max(targeting.reachFeet ?? 5, far ?? 0);
    case 'TOUCH': return TOUCH_FEET;
    default: return null;
  }
}

/** Two participants are on the same side when the server's allegiance says so (D246). */
export function sideOf(p: EncounterParticipant): string {
  return p.allegiance ?? (p.participantType === 'MONSTER' ? 'monsters' : 'party');
}

/**
 * Whether an attack with this targeting is a ranged attack at this distance, as the server's RangeChecks.rangedAction
 * takes a monster's (D246): one that reaches by distance, or a thrown melee attack (one with a range) at a creature
 * beyond its reach (PHB p.147, p.195). A melee attack within reach, 5 ft when none is given, is a melee one.
 */
export function rangedAt(targeting: Targeting | null | undefined, feet: number): boolean {
  if (!targeting) return false;
  if (targeting.rangeType === 'DISTANCE') return true;
  return targeting.rangeType === 'REACH' && targeting.rangeFeet != null && feet > (targeting.reachFeet ?? 5);
}

/**
 * The hostile creature within 5 ft of the attacker that gives its ranged attacks disadvantage, if any (PHB p.195,
 * "Ranged Attacks in Close Combat"), as the server's RangeChecks.hostileWithinFive counts it (D246): another side's, on
 * the map, alive, not banished or plane-shifted away, not incapacitated, and not hidden from players. Null when the
 * attacker is off the map.
 */
export function closeFoe(board: MapBoard | null, attacker: EncounterParticipant,
  participants: readonly EncounterParticipant[]): EncounterParticipant | null {
  if (!board?.placed.has(attacker.id)) return null;
  const side = sideOf(attacker);
  return participants.find(p => p.id !== attacker.id && p.lifeState !== 'DEAD' && sideOf(p) !== side
    && p.isVisibleToPlayers !== false && !hasCondition(p, BANISHED) && !hasCondition(p, PLANE_SHIFTED)
    && incapacitatingCondition(p) === null
    && (distanceBetween(board, attacker.id, p.id) ?? Infinity) <= 5) ?? null;
}

/** Whom an action may target. Everything left out is unrestricted. */
export interface TargetRules {
  /** A spell with a range of Self: only the actor. */
  selfOnly?: boolean;
  /** Whether the actor may target itself; true when left out. A monster action's never may (it attacks others). */
  self?: boolean;
  allies?: boolean;
  enemies?: boolean;
  /** The most targets; zero or less for any number. */
  maxTargets?: number;
  /** Its range, reach and creature types. */
  targeting?: Targeting | null;
  /**
   * A spell whose first `main` targets are its own and the rest creatures picked within `pickedWithin` feet of them
   * (D200). `chain` measures each picked creature from the one before it, as Chaos Bolt leaps (XGE p.151). `every`
   * marks a burst over every creature that near, with no choice, as Ice Knife's, Hail of Thorns' and Lightning Arrow's
   * (D246, phase 5): the server finds those on the map itself, so with no main target, as Hail of Thorns', a creature
   * on the map isn't picked at the cast.
   */
  split?: { main: number; pickedWithin: number | null; chain?: boolean; every?: boolean } | null;
}

export interface TargetVerdict {
  eligible: boolean;
  /** Why not, in a few words, such as "Dead" or "Out of range (65 ft)"; null when eligible. */
  reason: string | null;
  /** Feet from the actor's token, or null when either isn't on the map. */
  distance: number | null;
}

const ELIGIBLE_SELF: TargetVerdict = { eligible: true, reason: null, distance: 0 };

function typeVerdict(p: EncounterParticipant, targeting: Targeting | null | undefined): string | null {
  // A creature whose type the data doesn't name is never refused (D246)
  const type = p.creatureType?.toLowerCase();
  if (!type || !targeting) return null;
  const base = type.split('(')[0].trim();
  if (targeting.targetTypes.length > 0 && !targeting.targetTypes.some(t => type.includes(t.toLowerCase()))) {
    return `Only ${targeting.targetTypes.map(t => t.toLowerCase()).join(' or ')}`;
  }
  if (targeting.noEffectOn.some(t => type.includes(t.toLowerCase()))) return `No effect on ${base}`;
  return null;
}

/**
 * Each participant's verdict for an action by `actor` with these rules, by ID, in one pass over the participants
 * (D246). Its reasons, in the order checked: dead; banished or out of reach; the wrong side, or anyone but the actor
 * for a Self spell; the wrong creature type; out of range, only when both tokens are on the map; and the target limit,
 * for one not chosen yet. A creature picked near a spell's main target is measured from that target, or, with
 * `split.chain`, from the creature chosen before it.
 */
export function targetVerdicts(actor: EncounterParticipant, participants: readonly EncounterParticipant[],
  selected: readonly string[], rules: TargetRules, board: MapBoard | null): Map<string, TargetVerdict> {
  const verdicts = new Map<string, TargetVerdict>();
  const order = new Map<string, number>();
  selected.forEach((id, i) => { if (!order.has(id)) order.set(id, i); });
  const split = rules.split ?? null;
  const mains = split ? selected.slice(0, split.main) : [];
  const actorSide = sideOf(actor);
  const furthest = furthestFeet(rules.targeting);
  // An area's creatures are phase 4's; a split spell's targets are still measured, its area centred on its main one
  const measured = furthest !== null && (!rules.targeting?.area || split !== null);
  const atLimit = (rules.maxTargets ?? 0) > 0 && order.size >= (rules.maxTargets ?? 0);
  const actorPlaced = board?.placed.has(actor.id) ?? false;

  for (const p of participants) {
    const distance = actorPlaced ? distanceBetween(board, actor.id, p.id) : null;
    const isActor = p.id === actor.id;
    const chosenAt = order.get(p.id);
    const verdict = (reason: string | null): TargetVerdict => ({ eligible: reason === null, reason, distance });
    let reason: string | null = null;

    if (isActor) {
      if (!rules.selfOnly && rules.self === false) reason = 'Not yourself';
      verdicts.set(p.id, reason ? verdict(reason) : { ...ELIGIBLE_SELF, distance: actorPlaced ? 0 : null });
      continue;
    }
    if (p.lifeState === 'DEAD') reason = 'Dead';
    else if (hasCondition(p, BANISHED) || hasCondition(p, PLANE_SHIFTED)) reason = 'Banished';
    else if (!reachable(actor, p)) reason = 'Out of reach';
    else if (rules.selfOnly) reason = 'Self only';
    else {
      const ally = sideOf(p) === actorSide;
      if (ally && rules.allies === false) reason = 'An ally';
      else if (!ally && rules.enemies === false) reason = 'Not an ally';
    }
    reason ??= typeVerdict(p, rules.targeting);

    if (reason === null && board) {
      const place = chosenAt ?? order.size;
      const picked = split !== null && place >= split.main;
      if (picked && split?.every && split.main === 0 && board.placed.has(p.id)) {
        // Hail of Thorns' and Lightning Arrow's burst is found on the map when the attack lands (D246, phase 5)
        reason = ON_THE_MAP;
      } else if (picked && split) {
        reason = pickedRange(board, split, selected, mains, place, p.id);
      } else if (measured && distance !== null && furthest !== null && distance > furthest) {
        reason = `Out of range (${distance} ft)`;
      }
    }
    if (reason === null && chosenAt === undefined && atLimit) reason = 'Target limit reached';
    verdicts.set(p.id, verdict(reason));
  }
  return verdicts;
}

// A picked creature's verdict: within pickedWithin feet of the nearest main target, or of the creature before it in
// a chain; unmeasured with no main target placed, as Hail of Thorns' (its attack's target isn't chosen here)
function pickedRange(board: MapBoard, split: NonNullable<TargetRules['split']>, selected: readonly string[],
  mains: readonly string[], place: number, id: string): string | null {
  if (split.pickedWithin == null || split.main === 0) return null;
  const before = selected[Math.min(place, selected.length) - 1];
  const from = split.chain ? (before ? [before] : []) : mains;
  let nearest: { id: string; feet: number } | null = null;
  for (const other of from) {
    if (other === id) continue;
    const feet = distanceBetween(board, other, id);
    if (feet !== null && (nearest === null || feet < nearest.feet)) nearest = { id: other, feet };
  }
  if (nearest === null || nearest.feet <= split.pickedWithin) return null;
  return `${nearest.feet} ft from the ${split.chain ? 'last target' : 'main target'} (${split.pickedWithin} ft)`;
}

/** Why a creature on the map isn't picked for a burst the map finds when its attack lands (D246, phase 5). */
export const ON_THE_MAP = 'Found on the map when it hits';

/** Whether a spell's picked creatures are a burst over every creature near its target: one with an area (D246). */
export function burstsOverEvery(targeting: Targeting | null | undefined): boolean {
  return !!targeting?.area;
}

/**
 * The creatures on the map within `feet` of any of the `from` creatures, those left out, in the encounter's order (D246,
 * phase 5): as Ice Knife's burst over "the target and each creature within 5 feet of it" (XGE p.157), the caster too
 * when it is that near, as the server counts them. The dead and the banished are left out; an origin off the map
 * reaches no one.
 */
export function burstAround(board: MapBoard | null, participants: readonly EncounterParticipant[],
  from: readonly string[], feet: number): EncounterParticipant[] {
  if (!board) return [];
  const origins = from.filter(id => board.placed.has(id));
  if (origins.length === 0) return [];
  return participants.filter(p => !origins.includes(p.id) && p.lifeState !== 'DEAD'
    && !hasCondition(p, BANISHED) && !hasCondition(p, PLANE_SHIFTED)
    && origins.some(origin => {
      const distance = distanceBetween(board, origin, p.id);
      return distance !== null && distance <= feet;
    }));
}

/**
 * The one-shot ranged-weapon riders whose burst reaches every creature near the creature the attack reaches, by spell:
 * Hail of Thorns' 5 feet, on a hit (PHB p.249), and Lightning Arrow's 10, hit or miss (PHB p.255), as the templates'
 * pickedWithin gives them (D200).
 */
const RIDER_BURSTS: Record<string, { feet: number; onHit: boolean }> = {
  'hail of thorns': { feet: 5, onHit: true },
  'lightning arrow': { feet: 10, onHit: false },
};

/**
 * The burst the attacker's next ranged weapon attack carries, when it has cast Hail of Thorns or Lightning Arrow and the
 * spell waits for that attack: its spell, its distance and whether it needs a hit; null otherwise (D246, phase 5).
 */
export function riderBurst(attacker: EncounterParticipant): { spell: string; feet: number; onHit: boolean } | null {
  for (const effect of attacker.activeEffects ?? []) {
    const burst = RIDER_BURSTS[effect.spell.toLowerCase()];
    if (burst) return { spell: effect.spell, ...burst };
  }
  return null;
}

/**
 * The creatures a monster's "each creature of its choice within N feet" picks first on the map (D246, phase 5), as a
 * dragon's Frightful Presence (MM p.98): those of another side, alive, not banished, on the map within `feet` of the
 * monster, and not `immune`. Empty with no map or the monster off it, which leaves the choice to the DM as before; the
 * DM may still add or remove any, as the choice and who is aware of the monster are theirs.
 */
export function chosenWithin(monster: EncounterParticipant, participants: readonly EncounterParticipant[],
  board: MapBoard | null, feet: number, immune: (p: EncounterParticipant) => boolean = () => false): string[] {
  if (!board?.placed.has(monster.id)) return [];
  const side = sideOf(monster);
  return participants
    .filter(p => p.id !== monster.id && sideOf(p) !== side && p.lifeState !== 'DEAD'
      && !hasCondition(p, BANISHED) && !hasCondition(p, PLANE_SHIFTED) && !immune(p))
    .filter(p => {
      const distance = distanceBetween(board, monster.id, p.id);
      return distance !== null && distance <= feet;
    })
    .map(p => p.id);
}

/**
 * The participants a picker lists, in the encounter's order: everyone but the actor, with the actor first when it may
 * target itself, or for a Self spell only the actor. Ineligible ones stay listed, greyed with their reason.
 */
export function listed(actor: EncounterParticipant, participants: readonly EncounterParticipant[],
  rules: TargetRules): EncounterParticipant[] {
  if (rules.selfOnly) return [actor];
  const others = participants.filter(p => p.id !== actor.id);
  return rules.self === false ? others : [actor, ...others];
}

/**
 * Whether a tap or click chooses or unchooses a participant: always for one already chosen, so it can be taken off;
 * otherwise when it is eligible, or for the DM, whose choice of an ineligible one is an override (D246).
 */
export function canPick(verdict: TargetVerdict | undefined, isDm: boolean, chosen: boolean): boolean {
  return chosen || isDm || verdict?.eligible !== false;
}
