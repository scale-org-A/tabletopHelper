import { useMemo, useState } from 'react';
import { apiErrorMessage } from '../../api/errors';
import { useMultiattackOptions } from '../../queries/encounters';
import { Select } from '../ui/Input';
import type { EncounterParticipant } from '../../types/encounter';
import type { MonsterActionRequest } from '../../types/combat';
import { USUAL_FORM, chargeLabel } from '../../utils/monsterChoices';
import { canPick, targetVerdicts, type TargetVerdict } from '../../map/targetEligibility';
import { useEncounterMap } from '../../map/useEncounterMap';
import { TargetChip } from './InlineMonsterActions';

/** The charge, grip and form chosen for each attack, aligned with them, as the request takes them (D241). */
export type ComponentChoices = Pick<MonsterActionRequest, 'componentCharged' | 'componentTwoHanded' | 'componentForms'>;

const NO_VERDICTS: ReadonlyMap<string, TargetVerdict> = new Map();

/**
 * The DM's target for each attack of a monster's multiattack (D165): the bite at one creature and each claw at
 * another, as the stat block allows. The attacks are the ones the server reads from the monster's action data, in
 * order; one with no target is skipped, and one the DM resolves by hand takes none. When the server can't read the
 * attacks, the multiattack is the DM's: its stat block wording shows, and the monster's actions are used one at a
 * time. An attack whose damage type the monster chooses, as each of a dracohydra's Bites (FTD), takes a damage type
 * too, and the multiattack waits until every such attack with a target has one (D207).
 *
 * @param describe the numbers of one of the monster's actions, such as "+14 · 2d10+8", for each attack's label
 * An attack a charge adds to takes a Charged box, a versatile weapon's a Two-handed box, and one whose damage depends
 * on a form a Form select, each off unless the DM says (D241). Each attack's targets are greyed with the reason by the
 * rule every picker shares, its own reach or range measured on the Battle Map (D246); the DM may still choose them.
 *
 * @param onExecute sends the targets of each attack in order, or null to log a multiattack the DM resolves, the
 *                  damage type of each attack in order ("" for none) when any attack has damage options, and the
 *                  charges, grips and forms when any attack offers them
 */
export default function MultiattackPicker({ monster, participants, actionName, describe, executing, onExecute }: {
  monster: EncounterParticipant;
  participants: EncounterParticipant[];
  actionName: string;
  describe: (actionName: string) => string | undefined;
  executing: boolean;
  onExecute: (componentTargetIds: string[][] | null, componentDamageTypes?: string[],
    componentChoices?: ComponentChoices) => void;
}) {
  const optionsQuery = useMultiattackOptions(monster.id);
  const [chosen, setChosen] = useState<string[][] | null>(null);
  const [types, setTypes] = useState<Record<number, string>>({});
  const [charged, setCharged] = useState<Record<number, boolean>>({});
  const [twoHanded, setTwoHanded] = useState<Record<number, boolean>>({});
  const [forms, setForms] = useState<Record<number, string>>({});
  const { board, isDm } = useEncounterMap();
  const options = optionsQuery.data;
  const components = options?.find(o => o.name === actionName)?.components;
  const current = useMemo(() => (chosen && components && chosen.length === components.length
    ? chosen : (components ?? []).map(() => [] as string[])), [chosen, components]);
  // Each attack's verdicts, by its own reach or range and target limit (D246); an attack at one target swaps it, so
  // has no limit to reach
  const verdicts = useMemo(() => (components ?? []).map((component, i) => targetVerdicts(monster, participants,
    current[i] ?? [], { self: false, targeting: component.targeting,
      maxTargets: component.maxTargets === 1 ? 0 : component.maxTargets ?? 0 }, board)),
  [components, current, monster, participants, board]);
  // Who any attack could go at, for "same target for every attack": the reach and range are each attack's own
  const anyAttack = useMemo(() => targetVerdicts(monster, participants, [], { self: false }, board),
    [monster, participants, board]);

  if (optionsQuery.isPending) {
    return <p className="mt-2 font-body text-[15px] font-semibold text-muted">Loading attacks...</p>;
  }
  if (optionsQuery.isError) {
    return <p role="alert" className="mt-2 font-body text-[15px] font-semibold text-debuff">{apiErrorMessage(optionsQuery.error)}</p>;
  }
  const option = optionsQuery.data.find(o => o.name === actionName);
  if (!option || !components) {
    return <p role="alert" className="mt-2 font-body text-[15px] font-semibold text-debuff">{actionName} isn't one of {monster.displayName}'s multiattacks</p>;
  }

  // The dead can't be attacked (D161), and are listed greyed
  const candidates = participants.filter(p => p.id !== monster.id);

  if (components.length === 0) {
    return (
      <section aria-label={`${actionName} attacks`} className="mt-2 p-3 border border-cls-monk/40 bg-card space-y-2">
        {option.description && <p className="font-body text-[15px] font-semibold text-muted leading-snug">{option.description}</p>}
        <p role="note" className="font-body text-[13px] font-semibold text-cls-monk">
          {option.manualReason}: resolve it by hand, or use {monster.displayName}'s actions one at a time.
        </p>
        <button type="button" disabled={executing} onClick={() => onExecute(null)}
          className="px-3 py-1 bg-ink hover:bg-ink/90 disabled:bg-page-alt disabled:text-faint text-card font-heading text-[12px] font-semibold tracking-[0.02em]">
          {executing ? 'Executing...' : `Log ${actionName} for the DM to resolve`}
        </button>
      </section>
    );
  }

  // Choices made for a different list of attacks, such as another multiattack's, are dropped rather than read by index,
  // as `current` above does
  // One target replaces another for an attack that takes one; otherwise up to the attack's limit, if it has one
  function toggle(index: number, targetId: string) {
    const component = components![index];
    const targets = current[index];
    if (!canPick((verdicts[index] ?? NO_VERDICTS).get(targetId), isDm, targets.includes(targetId))) return;
    let next: string[];
    if (targets.includes(targetId)) {
      next = targets.filter(id => id !== targetId);
    } else if (component.maxTargets === 1) {
      next = [targetId];
    } else if (component.maxTargets != null && targets.length >= component.maxTargets) {
      return;
    } else {
      next = [...targets, targetId];
    }
    setChosen(current.map((ids, i) => (i === index ? next : ids)));
  }

  // Each attack that can reach the creature goes at it; the DM's go at it whatever their reach
  function sameTargetForAll(targetId: string) {
    setChosen(components!.map(component => (component.automated
      && canPick(targetVerdicts(monster, participants, [], { self: false, targeting: component.targeting }, board)
        .get(targetId), isDm, false) ? [targetId] : [])));
  }

  const attacks = current.filter((ids, i) => components[i].automated && ids.length > 0).length;
  const hasOptions = (i: number) => components[i].automated && (components[i].damageOptions?.length ?? 0) > 0;
  // An attack made with damage options needs its type first (D207)
  const untyped = current.filter((ids, i) => hasOptions(i) && ids.length > 0 && !types[i]).length;
  const damageTypes = components.some((_, i) => hasOptions(i))
    ? current.map((ids, i) => (hasOptions(i) && ids.length > 0 ? types[i] ?? '' : ''))
    : undefined;
  // The charge, grip and form of each attack made, sent only for a multiattack that offers any (D241)
  const made = (i: number) => components[i].automated && current[i].length > 0;
  const canCharge = (i: number) => components[i].automated && components[i].charge;
  const canGrip = (i: number) => components[i].automated && !!components[i].twoHandedDamage;
  const formsOf = (i: number) => (components[i].automated ? components[i].forms ?? [] : []);
  const componentChoices: ComponentChoices = {
    ...(components.some((_, i) => canCharge(i))
      ? { componentCharged: components.map((_, i) => canCharge(i) && made(i) && !!charged[i]) } : {}),
    ...(components.some((_, i) => canGrip(i))
      ? { componentTwoHanded: components.map((_, i) => canGrip(i) && made(i) && !!twoHanded[i]) } : {}),
    ...(components.some((_, i) => formsOf(i).length > 0)
      ? { componentForms: components.map((_, i) => (formsOf(i).length > 0 && made(i) ? forms[i] ?? '' : '')) } : {}),
  };

  return (
    <section aria-label={`${actionName} attacks`} className="mt-2 p-3 border border-cls-monk/40 bg-card space-y-2">
      <p className="font-heading text-[13px] font-semibold tracking-[0.01em] text-ink">Choose a target for each attack; one without a target is skipped</p>
      {option.description && <p className="font-body text-[15px] font-semibold text-muted leading-snug">{option.description}</p>}

      <div className="flex flex-wrap items-center gap-1">
        <span className="w-44 font-body text-[12.5px] font-semibold text-faint">Same target for every attack</span>
        <div role="group" aria-label="Same target for every attack" className="flex flex-wrap gap-1">
          {candidates.map(target => {
            const verdict = anyAttack.get(target.id);
            return (
              <TargetChip key={target.id} name={target.displayName} on={false} reason={verdict?.reason ?? null}
                distance={verdict?.distance ?? null} disabled={!canPick(verdict, isDm, false)}
                onClick={() => sameTargetForAll(target.id)} />
            );
          })}
        </div>
      </div>

      {components.map((component, i) => {
        const label = `${i + 1}. ${component.name}`;
        const numbers = describe(component.name);
        return (
          <div key={i} className="flex flex-wrap items-center gap-1">
            <span className="w-44 font-body text-[12.5px] font-semibold text-ink">
              {label}{numbers ? <span className="text-faint"> {numbers}</span> : null}
              {component.automated && component.maxTargets == null && <span className="text-faint"> (any number)</span>}
            </span>
            {hasOptions(i) && (
              <Select label={`Damage type for ${label}`} hideLabel className="w-40" value={types[i] ?? ''}
                onChange={e => setTypes(prev => ({ ...prev, [i]: e.target.value }))}>
                <option value="">Damage type</option>
                {component.damageOptions.map(type => <option key={type} value={type}>{type}</option>)}
              </Select>
            )}
            {canGrip(i) && (
              <label className="flex items-center gap-1 font-body text-[12.5px] font-semibold text-ink cursor-pointer"
                title={`Two-handed: ${component.twoHandedDamage}`}>
                <input type="checkbox" className="accent-ink" checked={!!twoHanded[i]}
                  aria-label={`Two-handed for ${label}`}
                  onChange={e => setTwoHanded(prev => ({ ...prev, [i]: e.target.checked }))} />
                Two-handed ({component.twoHandedDamage})
              </label>
            )}
            {formsOf(i).length > 0 && (
              <Select label={`Form for ${label}`} hideLabel className="w-40" value={forms[i] ?? ''}
                onChange={e => setForms(prev => ({ ...prev, [i]: e.target.value }))}>
                <option value="">Form: as the app sees it</option>
                <option value={USUAL_FORM}>Usual damage</option>
                {formsOf(i).map(f => <option key={f} value={f}>{f}</option>)}
              </Select>
            )}
            {canCharge(i) && (
              <label className="flex items-center gap-1 font-body text-[12.5px] font-semibold text-ink cursor-pointer">
                <input type="checkbox" className="accent-ink" checked={!!charged[i]}
                  aria-label={`Charged for ${label}`}
                  onChange={e => setCharged(prev => ({ ...prev, [i]: e.target.checked }))} />
                {chargeLabel(component.chargeFeet)}
              </label>
            )}
            {component.automated ? (
              <div role="group" aria-label={`Targets for ${label}`} className="flex flex-wrap gap-1">
                {candidates.map(target => {
                  const on = current[i].includes(target.id);
                  const verdict = verdicts[i]?.get(target.id);
                  return (
                    <TargetChip key={target.id} name={target.displayName} on={on} reason={verdict?.reason ?? null}
                      distance={verdict?.distance ?? null} disabled={!canPick(verdict, isDm, on)}
                      onClick={() => toggle(i, target.id)} />
                  );
                })}
              </div>
            ) : (
              <span className="font-body text-[12.5px] font-semibold text-cls-monk">The DM resolves this: {component.manualReason}</span>
            )}
          </div>
        );
      })}

      {untyped > 0 && (
        <p role="note" className="font-body text-[12.5px] font-semibold text-faint">
          Choose a damage type for each attack that has a target.
        </p>
      )}
      <button type="button" disabled={attacks === 0 || untyped > 0 || executing}
        onClick={() => onExecute(current.map((ids, i) => (components[i].automated ? ids : [])), damageTypes,
          Object.keys(componentChoices).length > 0 ? componentChoices : undefined)}
        className="px-3 py-1 bg-ink hover:bg-ink/90 disabled:bg-page-alt disabled:text-faint text-card font-heading text-[12px] font-semibold tracking-[0.02em]">
        {executing ? 'Executing...' : `Execute ${actionName} (${attacks} attack${attacks !== 1 ? 's' : ''})`}
      </button>
    </section>
  );
}
