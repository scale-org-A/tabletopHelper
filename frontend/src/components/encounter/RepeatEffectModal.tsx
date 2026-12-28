import { useEffect, useMemo, useState } from 'react';
import { Move, RotateCw } from 'lucide-react';
import { useEncounterAction } from '../../queries/encounters';
import type { EncounterParticipant, SpellEffect, SpellTrigger } from '../../types/encounter';
import type { AreaPlacement } from '../../types/combat';
import { useLiveEncounter } from '../../context/liveEncounter';
import { useMapOnly } from '../../map/mapStore';
import { mapBoard, type TargetVerdict } from '../../map/targetEligibility';
import { useAreaTargets } from '../../map/useAreaTargets';
import { lastingTargeting, movableArea } from '../../map/lastingAreas';
import PickMap from '../map/PickMap';
import Button from '../ui/Button';
import Modal from '../ui/Modal';
import useSpellFlow from './spellflow/useSpellFlow';
import TargetStep from './spellflow/TargetStep';
import ConfirmStep from './spellflow/ConfirmStep';
import ResultView from './spellflow/ResultView';
import { chargeBlock, costPhrase } from '../../utils/turnEconomy';
import { FIELD_INPUT, FIELD_LABEL } from './formStyles';

interface Props {
  /**
   * Who uses the effect: its caster, or the creature a spell touched that uses its caster's effect with its own action,
   * as Dragon's Breath's (D199, D200), whose player sends its use as that creature.
   */
  caster: EncounterParticipant;
  /** The caster's Spell Effect to use (M15). */
  effect: SpellEffect;
  participants: EncounterParticipant[];
  /**
   * The DM applying what the effect's area does by itself at this moment of a turn, such as Moonbeam's damage to a
   * creature starting its turn in the beam: any creature may be chosen, and it costs nothing. Left out for the
   * caster's own use.
   */
  trigger?: SpellTrigger;
  /** The targets chosen when it opens, such as the creature whose turn it is. */
  initialTargets?: string[];
  onClose: () => void;
  /** Offers a spell attack bonus and save DC typed by hand: always for the DM, for players while the campaign allows it (D164). */
  allowManualModifiers?: boolean;
  /** The DM uses it: the server never refuses the DM over the action economy (D174). */
  asDm?: boolean;
  /** The Battle Map prompt this answers, which the server drops once it is applied (D246, phase 5). */
  promptId?: string;
  /** The 5-foot moves a repeatable trigger counts to begin with, as a prompt measured them (D246, phase 5). */
  initialMoves?: number;
}

const NO_VERDICTS: ReadonlyMap<string, TargetVerdict> = new Map();
const NOBODY: readonly string[] = [];
const IGNORE = () => {};

const MOMENTS: Record<SpellTrigger, string> = {
  ENTER: 'enters it for the first time on a turn',
  START_OF_TURN: 'starts its turn in it',
  END_OF_TURN: 'ends its turn in it',
};

/**
 * Uses one of a caster's Spell Effects in the live encounter of the surrounding EncounterProvider, whose state the
 * result updates (M15). It goes through the steps every spell pop-up shares; no slot is chosen, since it spends none.
 * The caster's own use says what it costs from their turn, as the server reports it, and why the turn can't pay where
 * the page can tell, the server staying the authority (D174); an effect with uses, such as Melf's Minute Meteors,
 * asks how many to spend. A trigger is the DM's: what the area does to the creatures it reaches, at no cost; one that
 * counts several moves at once, as Spike Growth's 2d4 for each 5 feet moved (PHB p.277), asks how many 5-foot moves
 * (D200). An effect the creature a spell touched uses, as Dragon's Breath's exhalation (XGE p.154), reaches any creature
 * the user chooses, its area having no map, and is paid for from that creature's turn (D199, D200). An effect whose area
 * sits on a point of the Battle Map, as Moonbeam's beam, is moved there with its template, and the server keeps the new
 * place (D246, phase 5): an effect whose use only moves it shows the map alone, one whose use resolves offers the map.
 */
export default function RepeatEffectModal({
  caster, effect, participants, trigger, initialTargets = [], onClose, allowManualModifiers = false, asDm = false,
  promptId, initialMoves,
}: Props) {
  const actions = useEncounterAction();
  const flow = useSpellFlow('target', { allowManualModifiers });
  const slotLevel = effect.slotLevel ?? 0;
  const { lookUpTargeting, chooseFreely } = flow;
  const [uses, setUses] = useState(1);
  // The 5-foot moves a repeatable trigger counts, 1 to 10, as the server takes them (D199, D200)
  const repeatable = !!trigger && (effect.repeatableTriggers ?? []).includes(trigger);
  const [moves, setMoves] = useState(String(initialMoves ?? 1));
  const movesCount = Math.min(10, Math.max(1, Math.floor(Number(moves)) || 1));
  // An effect the creature it touched uses, with its own action: the caster's use is that creature's, so its turn pays
  // and its area reaches whoever the user picks (D199, D200)
  const usableBy = effect.usableByIds ?? [];
  const usedByTarget = usableBy.length > 0;
  const payer = usedByTarget && !usableBy.includes(caster.id)
    ? participants.find(p => p.id === usableBy[0]) ?? caster : caster;
  // Eyebite chooses its effect again for each new creature (PHB p.238, D188)
  const useOptions = trigger ? [] : (effect.useOptions ?? []);
  const [option, setOption] = useState(useOptions[0] ?? '');
  const mostUses = trigger || effect.usesLeft == null ? 1
    : Math.max(1, Math.min(effect.maxUsesEachTurn ?? 1, effect.usesLeft));
  const cost = trigger ? null : (effect.directedCost ?? 'ACTION');
  const blocked = cost === null ? null
    : cost === 'NONE'
      ? (!asDm && !payer.isCurrentTurn ? 'Only on your turn' : null)
      : chargeBlock(payer, { cost });
  const economyWarning = blocked && asDm ? `Over the action economy: ${blocked}` : blocked;
  const initialKey = initialTargets.join(',');

  // Moving the effect's area on the Battle Map with its template (D246, phase 5)
  const { mapStore } = useLiveEncounter();
  const map = useMapOnly(mapStore);
  const board = useMemo(() => mapBoard(map), [map]);
  const movable = !trigger && movableArea(effect) && board !== null;
  const moveOnly = movable && !effect.directedResolves;
  // An effect whose use only moves its area always shows the map, once the map has loaded; one that resolves on asking
  const [moveAsked, setMoveAsked] = useState(false);
  const showMove = moveOnly || moveAsked;
  const [placement, setPlacement] = useState<AreaPlacement | null>(effect.area?.placement ?? null);
  const moveTargeting = useMemo(() => (effect.area ? lastingTargeting(effect.area) : null), [effect.area]);
  const moveArea = useAreaTargets({
    actor: caster, participants, targeting: moveTargeting, board, isDm: asDm, enabled: movable && showMove,
    placement, onPlacement: setPlacement, onTargets: IGNORE,
  });
  const area = movable && showMove && placement ? { area: placement } : {};

  useEffect(() => {
    if (moveOnly) return;
    if (trigger || usedByTarget) {
      chooseFreely(initialKey ? initialKey.split(',') : []);
    } else {
      void lookUpTargeting(effect.spell, slotLevel);
    }
  }, [moveOnly, trigger, usedByTarget, chooseFreely, lookUpTargeting, effect.spell, slotLevel, initialKey]);

  function moveEffect() {
    flow.submit(() => actions.repeatSpellEffect({ targetIds: [], effectId: effect.id, ...area }, caster.id));
  }

  function applyEffect() {
    flow.submit(() => actions.repeatSpellEffect({
      targetIds: flow.selectedTargets,
      advantage: flow.advantage,
      effectId: effect.id,
      ...(trigger ? { trigger } : {}),
      ...(uses > 1 ? { uses } : {}),
      ...(repeatable ? { uses: movesCount } : {}),
      ...(useOptions.length > 0 && option ? { option } : {}),
      ...(promptId ? { promptId } : {}),
      ...area,
      ...flow.overrides(),
    }, caster.id));
  }

  return (
    <Modal
      title={<><RotateCw className="w-5 h-5 text-cls-warlock" />{effect.spell} — {trigger ? 'Apply Effect' : 'Repeat Effect'}</>}
      subtitle={(
        <>
          {caster.displayName}
          {slotLevel > 0 && <span className="text-cls-warlock ml-1">(slot level {slotLevel})</span>}
        </>
      )}
      size="lg"
      onClose={onClose}
    >
      <div className="space-y-3">
        <div className="flex items-center gap-2 bg-page-alt border border-cls-warlock/30 px-3 py-2">
          <RotateCw className="w-3.5 h-3.5 text-cls-warlock shrink-0" />
          <p className="font-body text-[13px] font-semibold text-cls-warlock">
            {trigger
              ? `Applies to each creature that ${MOMENTS[trigger]}; it costs ${caster.displayName} nothing`
              : 'No spell slot consumed — using the spell\'s lasting effect'}
          </p>
        </div>

        {cost && (
          <p className="font-body text-[15px] font-semibold text-muted">
            {payer !== caster ? `${payer.displayName}'s use of it costs` : 'Repeating it costs'} {costPhrase(cost)}
          </p>
        )}

        {repeatable && !flow.result && (
          <div>
            <label htmlFor="effect-moves" className={FIELD_LABEL}>5-ft moves (feet moved ÷ 5)</label>
            <input id="effect-moves" type="number" min={1} max={10} step={1} className={FIELD_INPUT} value={moves}
              onChange={e => setMoves(e.target.value)} />
            <p className="font-body text-[13px] font-semibold text-faint mt-0.5">
              {`${movesCount * 5} feet: it applies ${movesCount} ${movesCount === 1 ? 'time' : 'times'} in one roll`}
            </p>
          </div>
        )}

        {mostUses > 1 && !flow.result && (
          <div>
            <label htmlFor="effect-uses" className={FIELD_LABEL}>How many to spend ({effect.usesLeft} left)</label>
            <select id="effect-uses" className={FIELD_INPUT} value={uses} onChange={e => setUses(Number(e.target.value))}>
              {Array.from({ length: mostUses }, (_, i) => i + 1).map(n => <option key={n} value={n}>{n}</option>)}
            </select>
          </div>
        )}

        {useOptions.length > 0 && !flow.result && (
          <div>
            <label htmlFor="effect-option" className={FIELD_LABEL}>Effect on this creature</label>
            <select id="effect-option" className={FIELD_INPUT} value={option} onChange={e => setOption(e.target.value)}>
              {useOptions.map(o => <option key={o} value={o}>{o.charAt(0).toUpperCase() + o.slice(1)}</option>)}
            </select>
          </div>
        )}

        {flow.error && (
          <div role="alert" className="bg-debuff/10 border border-debuff text-debuff p-3 font-body text-[15px] font-semibold">{flow.error}</div>
        )}

        {movable && !flow.result && !moveOnly && (
          <Button variant="secondary" onClick={() => setMoveAsked(asked => !asked)} aria-pressed={showMove}>
            <Move className="w-4 h-4" aria-hidden="true" />
            {showMove ? `Leave ${effect.spell} where it is` : `Move ${effect.spell} on the map`}
          </Button>
        )}
        {movable && showMove && !flow.result && (
          <PickMap actorId={caster.id} targeting={moveTargeting} participants={participants} verdicts={NO_VERDICTS}
            selected={NOBODY} onTap={IGNORE} area={moveArea} isDm={asDm} movingEffectId={effect.id} />
        )}

        {flow.result ? (
          <ResultView result={flow.result} onClose={onClose} />
        ) : moveOnly ? (
          <div className="flex justify-end">
            <Button onClick={moveEffect} disabled={flow.submitting || !placement}>
              <Move className="w-4 h-4" aria-hidden="true" />
              {flow.submitting ? 'Moving...' : `Move ${effect.spell}`}
            </Button>
          </div>
        ) : flow.step === 'target' ? (
          <TargetStep
            spellName={effect.spell}
            caster={caster}
            participants={participants}
            selectedTargets={flow.selectedTargets}
            onToggle={flow.toggleTarget}
            targetingInfo={flow.targetingInfo}
            targetingLoading={flow.targetingLoading}
            onProceed={() => flow.setStep('confirm')}
            mapStarts={showMove ? 'none' : 'closed'}
          />
        ) : (
          <ConfirmStep
            spellName={effect.spell}
            caster={caster}
            targets={participants.filter(p => flow.selectedTargets.includes(p.id))}
            economyWarning={economyWarning}
            advantage={flow.advantage}
            onAdvantageChange={flow.setAdvantage}
            allowManualModifiers={allowManualModifiers}
            overrideAttackBonus={flow.overrideAttackBonus}
            overrideSaveDC={flow.overrideSaveDC}
            onOverrideAttackBonus={flow.setOverrideAttackBonus}
            onOverrideSaveDC={flow.setOverrideSaveDC}
            submitLabel={trigger ? 'Apply Effect' : 'Repeat Effect'}
            busyLabel={trigger ? 'Applying...' : 'Repeating...'}
            submitIcon={RotateCw}
            submitting={flow.submitting}
            onSubmit={applyEffect}
            onBack={flow.takesNoTargets ? undefined : () => flow.setStep('target')}
          />
        )}
      </div>
    </Modal>
  );
}
