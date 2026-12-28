import { lazy, Suspense, useMemo, useState } from 'react';
import { Map as MapIcon, Minus, Plus, Target } from 'lucide-react';
import type { EncounterParticipant } from '../../../types/encounter';
import type { AreaPlacement, Targeting } from '../../../types/combat';
import type { SpellTargetingInfo } from '../../../types/reference';
import { healthLabel } from '../../../utils/healthStatus';
import { burstAround, burstsOverEvery, canPick, closeFoe, listed, targetVerdicts, type TargetRules } from '../../../map/targetEligibility';
import { useEncounterMap } from '../../../map/useEncounterMap';
import { areaTargetsOf, useAreaTargets } from '../../../map/useAreaTargets';
import { addDart, dartCounts, makeMain, pickedHint, removeDart, roleLabel, type TargetRoleMode } from '../../../utils/targetRoles';
import Button from '../../ui/Button';
import IconButton from '../../ui/IconButton';
import Spinner from '../../ui/Spinner';

const PickMap = lazy(() => import('../../map/PickMap'));
const NO_PLACEMENT = () => {};
const NO_TARGETS = () => {};

/** Spells whose picked creatures are each measured from the one before, as Chaos Bolt leaps (XGE p.151). */
const CHAIN_SPELLS = new Set(['chaos bolt']);

interface Props {
  spellName: string;
  caster: EncounterParticipant;
  /** Everyone in the encounter; the step offers those the spell can reach. */
  participants: EncounterParticipant[];
  selectedTargets: string[];
  onToggle: (id: string) => void;
  /** Who the spell can target, or null when that is unknown, which leaves the targets unrestricted. */
  targetingInfo: SpellTargetingInfo | null;
  targetingLoading: boolean;
  onProceed: () => void;
  /** Back to the step before; without it there is no Back button. */
  onBack?: () => void;
  /**
   * What each chosen target is to the spell (D200): the main target and the creatures picked near it, as Ice Knife's,
   * or the darts shared out, as Magic Missile's. Left out for a spell whose targets are all alike.
   */
  roles?: TargetRoleMode | null;
  /** Sets the targets in order, with repeats for darts; needed with `roles`. */
  onChangeTargets?: (ids: string[]) => void;
  /** The spell's range and creature types, for the range check and the map (D246); null leaves them unchecked. */
  targeting?: Targeting | null;
  /** Where the spell's Area Template sits on the map (D246, phase 4); with `onAreaPlacement`, an area is aimed with it. */
  areaPlacement?: AreaPlacement | null;
  onAreaPlacement?: (placement: AreaPlacement | null) => void;
  /**
   * The map above the list: open at first (the default), closed until asked for, or not offered, as where the pop-up
   * shows a map of its own (review 25 M6).
   */
  mapStarts?: 'open' | 'closed' | 'none';
}

/**
 * Chooses a spell's targets: the caster and those the spell can reach, up to its limit. Every creature is listed, one
 * the spell can't target greyed with the reason, by the shared rule (D246): dead, banished or out of reach, the wrong
 * side by the server's allegiance, the wrong creature type, out of range on the Battle Map, or past the target limit. A
 * player can't choose a greyed one; the DM can, and it is marked as an override. With a map, each shows its distance,
 * and the map can be opened above the list in pick mode, the spell's range shaded, to tap tokens instead. With `roles`, a spell whose
 * first targets are its own and the rest creatures the caster picks labels each chosen one, the first chosen being the
 * main target, and a picked one can be made the main target; a spell of darts gives each creature a dart counter whose
 * darts must add up to the cast's, each dart sent as one entry of the targets (D199, D200). A spell with an area to
 * place is aimed with its Area Template on the map instead (D246, phase 4): those it covers are chosen, and may be left
 * out; a player can't add one outside it, while the DM can, marked as an override.
 */
export default function TargetStep({
  spellName, caster, participants, selectedTargets, onToggle, targetingInfo, targetingLoading, onProceed, onBack,
  roles = null, onChangeTargets, targeting = null, areaPlacement = null, onAreaPlacement, mapStarts = 'open',
}: Props) {
  const maxTargets = targetingInfo?.maxTargets ?? -1;
  const darts = roles?.kind === 'darts' ? roles : null;
  const split = roles?.kind === 'split' ? roles : null;
  const { map, board, isDm } = useEncounterMap();
  const [showMap, setShowMap] = useState(mapStarts === 'open');

  // The dead are out of reach, but the dying and stable can still be healed or harmed (D161); nor can a banished
  // creature be reached, or one across Otiluke's Resilient Sphere (D185)
  const rules = useMemo<TargetRules>(() => ({
    selfOnly: targetingInfo?.selfOnly ?? false,
    self: targetingInfo?.canTargetSelf ?? true,
    allies: targetingInfo?.canTargetAllies ?? true,
    enemies: targetingInfo?.canTargetEnemies ?? true,
    maxTargets: darts ? 0 : maxTargets,
    targeting,
    split: split ? { ...split, chain: CHAIN_SPELLS.has(spellName.toLowerCase()), every: burstsOverEvery(targeting) } : null,
  }), [targetingInfo, darts, maxTargets, targeting, split, spellName]);
  // A burst over every creature near the main target, as Ice Knife's, reaches those the map puts there, the server
  // counting them as it resolves (D246, phase 5); with no main target, as Hail of Thorns', it waits for the attack
  const burst = split && rules.split?.every && split.pickedWithin != null && board ? split : null;
  const mainIds = useMemo(() => (burst ? selectedTargets.slice(0, burst.main) : []), [burst, selectedTargets]);
  const caught = useMemo(() => (burst && burst.main > 0 && burst.pickedWithin != null
    ? burstAround(board, participants, mainIds, burst.pickedWithin) : []), [burst, board, participants, mainIds]);
  const caughtIds = useMemo(() => new Set(caught.map(p => p.id)), [caught]);
  // A ranged spell attack's foe beside the caster (the server's Targeting.spellAttack, read until the types carry it)
  const rangedSpellAttack = (targeting as { spellAttack?: string | null } | null)?.spellAttack === 'RANGED';
  const closeCombat = useMemo(() => (rangedSpellAttack ? closeFoe(board, caster, participants) : null),
    [rangedSpellAttack, board, caster, participants]);
  const verdicts = useMemo(() => targetVerdicts(caster, participants, selectedTargets, rules, board),
    [caster, participants, selectedTargets, rules, board]);
  // An area spell is aimed with its template on the map, which chooses its targets (D246, phase 4); not one whose
  // targets have roles, as Ice Knife's, nor one that targets only its caster
  const area = useAreaTargets({
    actor: caster, participants, targeting, board, isDm,
    enabled: !!onAreaPlacement && !!onChangeTargets && !targetingLoading && !roles && !rules.selfOnly,
    maxTargets: darts ? 0 : maxTargets,
    placement: areaPlacement, onPlacement: onAreaPlacement ?? NO_PLACEMENT, onTargets: onChangeTargets ?? NO_TARGETS,
  });
  const aiming = area.active;
  // A cast that affects nobody, its area or effect acting only later on a creature that enters it or starts or ends its
  // turn there, as Cloud of Daggers' (PHB p.222) or Flaming Sphere's (PHB p.242): no targets are asked for, and the
  // template is still placed on the map (D246)
  const nobody = !targetingLoading && areaTargetsOf(targeting) === 'NONE';
  const eligible = useMemo(() => (aiming ? [caster, ...participants.filter(p => p.id !== caster.id)]
    : listed(caster, participants, rules)), [aiming, caster, participants, rules]);
  const pick = (id: string) => {
    if (aiming) {
      area.toggle(id);
      return;
    }
    const chosen = selectedTargets.includes(id);
    if (!canPick(verdicts.get(id), isDm, chosen)) return;
    if (darts) {
      if (selectedTargets.length < darts.count) onChangeTargets?.(addDart(selectedTargets, id, darts.count));
      return;
    }
    if (!chosen && maxTargets > 0 && selectedTargets.length >= maxTargets) return;
    onToggle(id);
  };
  // What each row says after its name: how far, and why it can't be chosen
  const note = (p: EncounterParticipant) => {
    const verdict = (aiming ? area.verdicts : verdicts).get(p.id);
    const distance = verdict?.distance != null && p.id !== caster.id ? `${verdict.distance} ft` : null;
    return { distance, reason: verdict?.reason ?? null };
  };

  const atLimit = maxTargets > 0 && selectedTargets.length >= maxTargets;
  const counts = darts ? dartCounts(selectedTargets) : null;

  const targetLabel = nobody
    ? (aiming ? 'Place its area' : 'No targets')
    : darts
    ? `Assign darts (${selectedTargets.length}/${darts.count})`
    : maxTargets > 0
      ? `Select targets (${selectedTargets.length}/${maxTargets})`
      : `Select target${selectedTargets.length > 0 ? `s (${selectedTargets.length})` : '(s)'}`;
  // Every dart goes somewhere before the spell is cast; an area may go off with nobody in it
  const ready = nobody || (darts ? selectedTargets.length === darts.count : aiming || selectedTargets.length > 0);
  const change = (ids: string[]) => onChangeTargets?.(ids);

  return (
    <>
      <div className="flex items-center gap-2 mb-2">
        {onBack && <Button variant="ghost" size="sm" onClick={onBack}>&larr; Back</Button>}
        <span className="font-heading text-[16px] font-semibold text-ink">{spellName}</span>
        <span className="font-body text-[13px] font-semibold text-faint">— {targetingLoading ? 'Loading...' : targetLabel}</span>
      </div>

      {!targetingLoading && map && mapStarts !== 'none' && (
        <div className="mb-2">
          <Button variant="ghost" size="sm" onClick={() => setShowMap(open => !open)} aria-expanded={showMap}>
            <MapIcon className="w-3.5 h-3.5 mr-1 inline" />{showMap ? 'Hide the map' : 'Pick on the map'}
          </Button>
          {showMap && (
            <Suspense fallback={<div className="py-6"><Spinner label="Loading the map" /></div>}>
              <PickMap actorId={caster.id} targeting={targeting} participants={participants}
                verdicts={aiming ? area.verdicts : verdicts} selected={selectedTargets} onTap={pick}
                area={aiming ? area : null} isDm={isDm} />
            </Suspense>
          )}
        </div>
      )}

      {/* The map's own caption says so while it is shown with the area on it */}
      {nobody && !(aiming && showMap && map && mapStarts !== 'none') && (
        <p role="note" aria-label="No one is affected when cast"
          className="font-body text-[13px] font-semibold text-muted mb-1">
          {aiming
            ? 'No one is affected when cast; creatures entering or starting their turn here get a prompt.'
            : 'No one is affected when cast; the DM applies it later to a creature that enters its area or starts or ends its turn there.'}
        </p>
      )}
      {!targetingLoading && split && (
        <p className="font-body text-[13px] font-semibold text-muted mb-1">{pickedHint(split)}</p>
      )}
      {!targetingLoading && burst && (
        <p role="note" aria-label="Reached on the map" className="font-body text-[13px] font-semibold text-muted mb-1">
          {burst.main === 0
            ? `On the map, the creatures within ${burst.pickedWithin} ft of the creature the attack reaches are found when it does; pick only creatures off the map.`
            : mainIds.length === 0
              ? `Choose the main target; on the map, the creatures within ${burst.pickedWithin} ft of it are found for you.`
            : mainIds.some(id => board?.placed.has(id))
              ? `On the map, the burst also reaches ${caught.length > 0 ? caught.map(p => p.displayName).join(', ') : 'no one else'}; pick only creatures off the map${isDm ? ', or any as the DM' : ''}.`
              : `The main target isn't on the map, so pick the creatures within ${burst.pickedWithin} ft of it.`}
        </p>
      )}
      {/* A ranged spell attack made next to a hostile creature has disadvantage, as the server rolls it (PHB p.195, D246) */}
      {!targetingLoading && closeCombat && (
        <p role="note" className="font-body text-[13px] font-semibold text-cls-fighter mb-1">
          {`${closeCombat.displayName} is within 5 ft of ${caster.displayName}: ${spellName}'s ranged spell attack has disadvantage, unless ${caster.displayName} has Crossbow Expert (PHB p.195).`}
        </p>
      )}
      {!targetingLoading && darts && (
        <p className="font-body text-[13px] font-semibold text-muted mb-1">
          {`Share ${darts.count} darts among the targets: one creature may take several.`}
        </p>
      )}

      {targetingLoading ? (
        <p className="font-body text-[15px] font-semibold text-faint text-center py-4">Loading targeting info...</p>
      ) : nobody ? null : darts && counts ? (
        <div className="space-y-1">
          {eligible.map(p => {
            const taken = counts.get(p.id) ?? 0;
            const { distance, reason } = note(p);
            const blocked = reason !== null && !isDm;
            return (
              <div key={p.id} role="group" aria-label={`Darts at ${p.displayName}`}
                className={`w-full flex items-center justify-between px-3 py-2 ${taken > 0 ? 'bg-page-alt border-2 border-ink' : 'bg-page-alt border border-rule'}`}>
                <div className="flex items-center gap-2">
                  <Target className={`w-3.5 h-3.5 ${taken > 0 ? 'text-ink' : 'text-faint'}`} />
                  <span className={`font-body text-[15px] font-semibold ${taken > 0 ? 'text-ink' : 'text-muted'}`}>{p.displayName}</span>
                  {p.id === caster.id && <span className="font-body text-[13px] font-semibold text-faint">(self)</span>}
                  {p.armourClass != null && <span className="font-body text-[13px] font-semibold text-faint">AC {p.armourClass}</span>}
                  {distance && <span className="font-body text-[13px] font-semibold text-faint">{distance}</span>}
                  {reason && <span className="font-body text-[13px] font-semibold text-debuff">{reason}</span>}
                  {reason && taken > 0 && <OverrideBadge />}
                </div>
                <div className="flex items-center gap-1">
                  <IconButton label={`One dart fewer at ${p.displayName}`} disabled={taken === 0}
                    onClick={() => change(removeDart(selectedTargets, p.id))}
                    className="p-1 border border-rule text-ink hover:bg-rule disabled:opacity-40">
                    <Minus className="w-3.5 h-3.5" />
                  </IconButton>
                  <span className="w-8 text-center font-heading text-[15px] font-semibold text-ink">{taken}</span>
                  <IconButton label={`One more dart at ${p.displayName}`}
                    disabled={selectedTargets.length >= darts.count || (blocked && taken === 0)}
                    onClick={() => pick(p.id)}
                    className="p-1 border border-rule text-ink hover:bg-rule disabled:opacity-40">
                    <Plus className="w-3.5 h-3.5" />
                  </IconButton>
                </div>
              </div>
            );
          })}
        </div>
      ) : (
        <div className="space-y-1">
          {eligible.map(p => {
            const isSelected = selectedTargets.includes(p.id);
            const { distance, reason } = note(p);
            const disabled = aiming ? !area.canToggle(p.id)
              : !isSelected && (atLimit || !canPick(verdicts.get(p.id), isDm, false));
            const greyed = !isSelected && reason !== null;
            const place = selectedTargets.indexOf(p.id);
            const role = split && isSelected ? roleLabel(split, place) : null;
            const row = (
              <button
                key={p.id}
                type="button"
                onClick={() => !disabled && pick(p.id)}
                disabled={disabled}
                aria-pressed={isSelected}
                title={reason ?? undefined}
                className={`w-full flex items-center justify-between px-3 py-2 text-left transition-colors
                  ${isSelected ? `bg-page-alt border-2 ${reason ? 'border-debuff border-dashed' : 'border-ink'}` :
                    disabled ? 'bg-page-alt/50 border border-rule opacity-50 cursor-not-allowed' :
                    greyed ? 'bg-page-alt/50 border border-rule opacity-60 hover:bg-rule' :
                    'bg-page-alt border border-rule hover:bg-rule'}
                `}
              >
                <div className="flex items-center gap-2">
                  <Target className={`w-3.5 h-3.5 ${isSelected ? 'text-ink' : 'text-faint'}`} />
                  <span className={`font-body text-[15px] font-semibold ${isSelected ? 'text-ink' : 'text-muted'}`}>{p.displayName}</span>
                  {p.id === caster.id && <span className="font-body text-[13px] font-semibold text-faint">(self)</span>}
                  {role && (
                    <span className={`px-1.5 py-0.5 font-heading text-[11px] font-semibold tracking-[0.02em] ${
                      place < (split?.main ?? 0) ? 'bg-ink text-card' : 'bg-rule text-ink'}`}>{role}</span>
                  )}
                  {isSelected && reason && <OverrideBadge />}
                  {caughtIds.has(p.id) && (
                    <span className="px-1.5 py-0.5 font-heading text-[11px] font-semibold tracking-[0.02em] border border-rule text-muted">
                      In the burst
                    </span>
                  )}
                </div>
                <div className="flex flex-wrap items-center justify-end gap-x-2 font-body text-[13px] font-semibold text-faint">
                  {reason && <span className="text-debuff">{reason}</span>}
                  {distance && <span>{distance}</span>}
                  {/* The Player View sends no AC for a monster (D235) */}
                  {p.armourClass != null && <span>AC {p.armourClass}</span>}
                  {healthLabel(p) && <span>{healthLabel(p)}</span>}
                </div>
              </button>
            );
            if (!split) return row;
            // A picked creature can be made the main target instead (D200)
            const canBeMain = split.main > 0 && isSelected && place >= split.main;
            return (
              <div key={p.id} className="flex items-stretch gap-1">
                <div className="flex-1 min-w-0">{row}</div>
                {canBeMain && (
                  <Button variant="ghost" size="sm" onClick={() => change(makeMain(selectedTargets, p.id))}
                    aria-label={`Make ${p.displayName} the main target`}>
                    Make main
                  </Button>
                )}
              </div>
            );
          })}
        </div>
      )}

      <Button size="lg" className="w-full mt-2" onClick={onProceed} disabled={!ready}>
        Continue
      </Button>
    </>
  );
}

/** Marks a creature the DM chose although the rules say it can't be (D246). */
function OverrideBadge() {
  return (
    <span className="px-1.5 py-0.5 font-heading text-[11px] font-semibold tracking-[0.02em] border border-debuff text-debuff">
      DM override
    </span>
  );
}
