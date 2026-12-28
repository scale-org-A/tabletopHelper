import type { EncounterParticipant, SpellEffect } from '../../types/encounter';
import { summonedCreatures } from '../../utils/summons';
import { sparesCaster } from '../../map/lastingAreas';
import SpellEffectCard from './SpellEffectCard';
import SummonGroupCard from './SummonGroupCard';

/**
 * The spell a participant is concentrating on, and a card for each of its Spell Effects, such as Spiritual Weapon or
 * Moonbeam, indented beneath it (M15). `onUse` adds the caster's button to direct an effect, greyed with
 * `blockedBy`'s reason where the turn can't pay for it; `onEnd` adds the button that ends one by hand. A summoning's
 * effect has its creatures beneath it, found among `participants` (D182), where its End button goes, with the DM's
 * `onReplaceSummon`, `onDismissSummon`, `onDismissAllSummons` and `onCommandSummons`. `onMove` moves Hunter's Mark or
 * Hex to another living creature (D184). `onSpare` changes the creatures a lasting area leaves alone (D246, phase 5),
 * its caster always among them for Spirit Guardians, Guardian of Faith and Cordon of Arrows.
 */
export default function ActiveSpells({
  participant: p, roundNumber, onUse, blockedBy, onEnd, participants = [], onReplaceSummon, onDismissSummon,
  onDismissAllSummons, onCommandSummons, onMove, onSpare, onPlaceArea,
}: {
  participant: EncounterParticipant;
  roundNumber: number;
  onUse?: (effect: SpellEffect) => void;
  blockedBy?: (effect: SpellEffect) => string | null;
  onEnd?: (effect: SpellEffect) => void;
  participants?: EncounterParticipant[];
  onReplaceSummon?: (effect: SpellEffect) => void;
  onDismissSummon?: (creature: EncounterParticipant) => void;
  onDismissAllSummons?: (creatures: EncounterParticipant[]) => void;
  onCommandSummons?: (creatures: EncounterParticipant[]) => void;
  onMove?: (effect: SpellEffect, targetId: string) => void;
  onSpare?: (effect: SpellEffect, unaffectedIds: string[]) => void;
  /** The DM's placement of a lasting area on the Battle Map (D246, phase 5). */
  onPlaceArea?: (effect: SpellEffect) => void;
}) {
  return (
    <>
      {p.concentrationSpell && (
        <p className="text-cls-warlock font-body text-[15px] font-semibold mt-0.5">Concentrating: {p.concentrationSpell}</p>
      )}
      {p.activeEffects.map(effect => effect.summon ? (
        <div key={effect.id}>
          <SpellEffectCard effect={effect} roundNumber={roundNumber} />
          <SummonGroupCard
            effect={effect}
            creatures={summonedCreatures(effect, participants)}
            onEnd={onEnd ? () => onEnd(effect) : undefined}
            onReplace={onReplaceSummon ? () => onReplaceSummon(effect) : undefined}
            onDismiss={onDismissSummon}
            onDismissAll={onDismissAllSummons}
            onCommand={onCommandSummons}
          />
        </div>
      ) : (
        <SpellEffectCard
          key={effect.id}
          effect={effect}
          roundNumber={roundNumber}
          onUse={onUse ? () => onUse(effect) : undefined}
          blockedReason={blockedBy?.(effect) ?? null}
          onEnd={onEnd ? () => onEnd(effect) : undefined}
          moveTargets={participants
            .filter(other => other.lifeState !== 'DEAD' && !(effect.affectedIds ?? []).includes(other.id))
            .map(other => ({ id: other.id, name: other.displayName }))}
          onMove={onMove ? targetId => onMove(effect, targetId) : undefined}
          // The caster is never a choice for an area that always leaves it alone (review 25 recheck L-N5)
          spareChoices={participants
            .filter(other => other.lifeState !== 'DEAD' && !(other.id === p.id && sparesCaster(effect.spell)))
            .map(other => ({ id: other.id, name: other.displayName }))}
          onSpare={onSpare ? ids => onSpare(effect, ids) : undefined}
          onPlaceArea={onPlaceArea ? () => onPlaceArea(effect) : undefined}
          nameOf={id => participants.find(other => other.id === id)?.displayName}
          affectedNames={(effect.affectedIds ?? [])
            .map(id => participants.find(other => other.id === id)?.displayName)
            .filter((name): name is string => !!name)}
        />
      ))}
    </>
  );
}
