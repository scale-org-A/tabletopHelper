import { lazy, Suspense, useMemo, useState } from 'react';
import { isAxiosError } from 'axios';
import { Castle, Map as MapIcon } from 'lucide-react';
import { apiErrorMessage } from '../../api/errors';
import { useCombatLog, useEncounterAction, useMonsterActionTemplates } from '../../queries/encounters';
import type {
  AreaPlacement, MonsterAction, MonsterActionRequest, MonsterActionResponse, MonsterActionTemplate, Targeting,
} from '../../types/combat';
import type { EncounterParticipant } from '../../types/encounter';
import AttackRollSources from './AttackRollSources';
import MultiattackPicker from './MultiattackPicker';
import { Select } from '../ui/Input';
import { chargeBlock, type EconomyCost } from '../../utils/turnEconomy';
import { isAttackAction } from '../../utils/summons';
import { damageBreakdown } from '../../utils/damageParts';
import { USUAL_FORM, actionForms, chargeLabel, formLabel, hasCharge, immuneAfterSave, oneHandedDamage, twoHandedDamage } from '../../utils/monsterChoices';
import { canPick, chosenWithin, closeFoe, distanceBetween, rangedAt, targetVerdicts } from '../../map/targetEligibility';
import { bandAt } from '../../map/rangeOverlay';
import { useEncounterMap } from '../../map/useEncounterMap';
import { useAreaTargets } from '../../map/useAreaTargets';
import Spinner from '../ui/Spinner';

const PickMap = lazy(() => import('../map/PickMap'));
type ActionSource = MonsterActionRequest['actionSource'];
type ActionTargets = Pick<MonsterActionRequest, 'targetParticipantIds' | 'componentTargetIds' | 'componentDamageTypes'
  | 'componentCharged' | 'componentTwoHanded' | 'componentForms'>;
/**
 * What the DM chose for the selected action (D207, D241): its damage type, a charge, a grip and a form; and where its
 * area was placed on the Battle Map (D246).
 */
type ActionChoices = Pick<MonsterActionRequest, 'damageType' | 'charged' | 'twoHanded' | 'attackerForm' | 'area'>;

/**
 * A monster action's targeting as an area aims it (D246): the creature types its stat block names, as a Gorgon's
 * Petrifying Breath doesn't, are those its area affects, the others in it being unaffected rather than refused, as
 * the server takes them.
 */
function areaTargeting(targeting: Targeting | null): Targeting | null {
  if (!targeting?.area || targeting.targetTypes.length === 0) return targeting;
  return { ...targeting, affectsOnly: targeting.targetTypes, targetTypes: [] };
}

/** Whether an action is aimed with its Area Template, choosing its own targets (D246, phase 4). */
function aimsArea(action: MonsterAction | null): boolean {
  return !!action?.targeting?.area && !action.isMultiattack && !isAttackAction(action);
}

/**
 * What the last monster action came to: the server's result, with the combat log entries there were before it ran,
 * or why it refused.
 */
type InlineResult = { response: MonsterActionResponse; logBefore: ReadonlySet<string> } | { error: string };

/**
 * What the templates endpoint answers: the template, with the monster's resource pools (legendary action uses,
 * recharges and limited uses), or an error for a monster without templates. The generated template type leaves the last two out.
 */
type TemplatesAnswer = MonsterActionTemplate & {
  resourcePools?: Record<string, { currentUses: number }>;
  error?: string;
};

export type MonsterActionTab = 'actions' | 'bonus' | 'reactions' | 'legendary' | 'lair' | 'traits';

type Tab = MonsterActionTab;

/** The action source each tab sends (D138, D163, D174, D243). */
const TAB_SOURCE: Record<Tab, ActionSource> = {
  actions: 'ACTION', bonus: 'BONUS', reactions: 'REACTION', legendary: 'LEGENDARY', lair: 'LAIR', traits: 'TRAIT',
};

/**
 * What each tab's actions cost from the monster's turn; legendary and lair actions are outside it (D163), and a trait
 * the DM uses, as a giff's Headfirst Charge, comes with the monster's movement (D243).
 */
const TAB_COST: Record<Tab, EconomyCost> = {
  actions: 'ACTION', bonus: 'BONUS_ACTION', reactions: 'REACTION', legendary: 'NONE', lair: 'NONE', traits: 'NONE',
};

/** The server's own words for a refused monster action, where it gave any. */
function monsterActionError(err: unknown): string {
  if (!isAxiosError(err)) return err instanceof Error ? err.message : apiErrorMessage(err);
  const data: unknown = err.response?.data;
  if (typeof data === 'string' && data) return data;
  if (data && typeof data === 'object') {
    const { message, error } = data as { message?: unknown; error?: unknown };
    if (typeof message === 'string' && message) return message;
    if (typeof error === 'string' && error) return error;
  }
  return err.message;
}

function damageEffect(action: MonsterAction) {
  return action.effects?.find(e => e.effectType === 'DAMAGE' && e.damageDice);
}

function isAutomatable(action: MonsterAction) {
  return !(action.automatable === false || (!action.deliveryMethod && !action.effects));
}

function formatActionLabel(a: MonsterAction) {
  const parts = [a.name];
  if (a.attackBonus != null) parts.push(`+${a.attackBonus}`);
  if (a.saveDC) parts.push(`DC${a.saveDC}`);
  const dmg = damageEffect(a);
  if (dmg?.damageDice) parts.push(dmg.damageDice);
  return parts.join(' · ');
}

/**
 * A monster's actions, bonus actions, reactions, legendary actions and lair actions for the DM to take, with the
 * targets they go at and the result of the last one (M12). DM only: the Player View carries no action templates
 * (D157). Bonus actions cost the monster's bonus action and reactions its reaction, on any turn, the reactions'
 * notes saying what the DM applies by hand (D174); where its turn economy can't pay, the tab warns, but the DM is
 * never refused. Legendary actions are used on other creatures' turns, the Lair's included, never on the monster's
 * own; lair actions only on the Lair's turn, by a monster fighting in its lair (D163). The server refuses the rest.
 * `initialTab` opens it on a tab, such as Reactions from the DM's Reaction menu. `noAttacks` leaves out the attacks,
 * for a player's familiar, which can't attack (PHB p.240, D182).
 */
export default function InlineMonsterActions({
  participant, participants, isLairTurn, inLair, initialTab = 'actions', noAttacks = false,
}: {
  participant: EncounterParticipant;
  participants: EncounterParticipant[];
  isLairTurn: boolean;
  inLair: boolean;
  initialTab?: MonsterActionTab;
  noAttacks?: boolean;
}) {
  const encounterActions = useEncounterAction();
  const log = useCombatLog();
  const templatesQuery = useMonsterActionTemplates(participant.id);
  const [tab, setTab] = useState<Tab>(initialTab);
  const [selectedAction, setSelectedAction] = useState<MonsterAction | null>(null);
  // The damage type the DM chooses for the selected action, when its stat block lets the monster choose (D207)
  const [damageType, setDamageType] = useState('');
  // Whether the monster charged first, held a versatile weapon in two hands, and the form its damage depends on
  // ('' for the server to tell), for the selected attack (D241)
  const [charged, setCharged] = useState(false);
  const [twoHanded, setTwoHanded] = useState(false);
  const [form, setForm] = useState('');
  // The multiattack whose target per attack the DM is choosing (D165)
  const [multiattackName, setMultiattackName] = useState<string | null>(null);
  const [chosenTargets, setChosenTargets] = useState<string[]>([]);
  const [result, setResult] = useState<InlineResult | null>(null);
  const [executing, setExecuting] = useState(false);
  // A participant removed from the encounter is no longer a target
  const targets = chosenTargets.filter(id => participants.some(p => p.id === id));
  // Who the selected action can reach, by the rule every picker shares (D246): the DM may still choose the rest
  const { map, board, isDm } = useEncounterMap();
  const [showMap, setShowMap] = useState(false);
  const targeting = selectedAction?.targeting ?? null;
  const pointVerdicts = useMemo(() => targetVerdicts(participant, participants, chosenTargets,
    { self: false, targeting }, board), [participant, participants, chosenTargets, targeting, board]);
  // An action with an area is aimed with its Area Template on the map, which chooses its targets (D246, phase 4); not an
  // attack, whose area is round its target, nor a multiattack, which has its own picker
  const [placement, setPlacement] = useState<AreaPlacement | null>(null);
  const aimedTargeting = useMemo(() => areaTargeting(targeting), [targeting]);
  const area = useAreaTargets({
    actor: participant, participants, targeting: aimedTargeting, board, isDm,
    enabled: aimsArea(selectedAction),
    placement, onPlacement: setPlacement, onTargets: setChosenTargets,
  });
  const verdicts = area.active ? area.verdicts : pointVerdicts;
  // A hostile creature next to the monster, which gives its ranged attacks disadvantage, as the server counts it (D246)
  const foe = useMemo(() => closeFoe(board, participant, participants), [board, participant, participants]);
  function pickTarget(targetId: string) {
    if (area.active) area.toggle(targetId);
    else if (canPick(verdicts.get(targetId), isDm, chosenTargets.includes(targetId))) toggleTarget(targetId);
  }

  function selectAction(action: MonsterAction | null) {
    // The targets an area chose are its own: they don't carry over to the next action, nor others' to an area's
    if (aimsArea(selectedAction) || aimsArea(action)) setChosenTargets([]);
    setSelectedAction(action);
    setPlacement(null);
    // An area is aimed on the map, so it opens
    if (action?.targeting?.area && map && !isAttackAction(action)) setShowMap(true);
    // "Each creature of its choice within 120 feet", as Frightful Presence (MM p.98): on the map, the hostile creatures
    // that near and not immune after an earlier save are chosen first, for the DM to change (D246, phase 5)
    const within = action?.choiceWithinFeet;
    if (action && within && board?.placed.has(participant.id) && !action.targeting?.area) {
      setChosenTargets(chosenWithin(participant, participants, board, within,
        creature => immuneAfterSave(participant, action.name, creature)));
    }
    setDamageType('');
    setCharged(false);
    setTwoHanded(false);
    setForm('');
  }

  function toggleTarget(targetId: string) {
    setChosenTargets(prev => prev.includes(targetId) ? prev.filter(t => t !== targetId) : [...prev, targetId]);
  }

  // The targets chosen in the selector, unless the action brings its own, as a multiattack does (D165), and the
  // damage type, charge, grip and form chosen for the action (D207, D241)
  async function execute(actionName: string, source: ActionSource, own?: ActionTargets, chosen?: ActionChoices) {
    if (!own && targets.length === 0) return;
    setExecuting(true);
    const logBefore = new Set(log.map(entry => entry.id));
    try {
      const response = await encounterActions.monsterAction({
        monsterParticipantId: participant.id,
        actionName,
        actionSource: source,
        targetParticipantIds: own?.targetParticipantIds ?? targets,
        ...(own?.componentTargetIds ? { componentTargetIds: own.componentTargetIds } : {}),
        ...(own?.componentDamageTypes ? { componentDamageTypes: own.componentDamageTypes } : {}),
        ...(own?.componentCharged ? { componentCharged: own.componentCharged } : {}),
        ...(own?.componentTwoHanded ? { componentTwoHanded: own.componentTwoHanded } : {}),
        ...(own?.componentForms ? { componentForms: own.componentForms } : {}),
        ...(chosen ?? {}),
      });
      setResult({ response, logBefore });
    } catch (err: unknown) {
      setResult({ error: monsterActionError(err) });
    } finally {
      setExecuting(false);
    }
  }

  // The result's action taken back since, by an undo or a reaction such as Shield (D216): its command is the one
  // behind the monster's first new log entry
  const resultCommand = result && 'response' in result
    ? log.find(entry => !result.logBefore.has(entry.id) && entry.actorId === participant.id)?.commandId : undefined;
  const takenBack = resultCommand != null
    && log.some(entry => entry.commandId === resultCommand && entry.undone);

  if (templatesQuery.isPending) return <div className="px-4 py-2 font-body text-[15px] font-semibold text-muted">Loading actions...</div>;
  if (templatesQuery.isError) return <div className="px-4 py-2 font-body text-[15px] font-semibold text-debuff">{apiErrorMessage(templatesQuery.error)}</div>;
  const templates = templatesQuery.data as TemplatesAnswer | undefined;
  if (!templates || templates.error) return <div className="px-4 py-2 font-body text-[15px] font-semibold text-debuff">{templates?.error || 'No data'}</div>;

  const actions = (templates.actions || []).filter(a => !noAttacks || !isAttackAction(a));
  const bonusActions = (templates.bonusActions || []).filter(a => !noAttacks || !isAttackAction(a));
  const reactions = (templates.reactions || []).filter(a => !noAttacks || !isAttackAction(a));
  const legendary = templates.legendaryActions || [];
  const lair = templates.lairActions || [];
  // The traits the DM uses as an action, those with a delivery method, as a giff's Headfirst Charge (D243)
  const traitActions: MonsterAction[] = (templates.traits || []).filter(t => !!t.deliveryMethod);
  const pools = templates.resourcePools || {};
  const hasLegendary = legendary.length > 0;
  const hasLair = lair.length > 0;
  const legendaryRemaining = pools['monster:legendary-actions']?.currentUses ?? templates.legendaryActionCount ?? 0;
  const ownTurn = participant.isCurrentTurn;
  const lairReady = isLairTurn && inLair;
  const lairReason = !inLair ? `${participant.displayName} isn't fighting in its lair` : 'Lair actions wait for the Lair\'s turn, on initiative 20';

  const currentActions = tab === 'legendary' ? legendary : tab === 'lair' ? lair
    : tab === 'bonus' ? bonusActions : tab === 'reactions' ? reactions : tab === 'traits' ? traitActions : actions;
  // The DM goes over the monster's turn economy rather than being refused (D174)
  const overBudget = chargeBlock(participant, { cost: TAB_COST[tab] });

  const isRecharged = (action: MonsterAction) => {
    if (!action.recharge) return true;
    // Actions sharing a recharge, as a metallic dragon's two breath weapons, share its pool (D227)
    const kebab = (action.rechargeGroup || action.name).trim().toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/-+/g, '-').replace(/^-|-$/g, '');
    const pool = pools[`monster:recharge:${kebab}`];
    return !pool || pool.currentUses > 0;
  };

  // The uses left of an action limited to so many a day or to one until a rest; a monster that hasn't used it yet
  // has no pool for it, so it has them all (MM p.11)
  const usesLeft = (action: MonsterAction) => {
    if (!action.limitedUses) return undefined;
    return pools[action.limitedUses.poolId]?.currentUses ?? action.limitedUses.maxUses;
  };

  // A multiattack's attack, labelled with the numbers of the action it makes
  const describeAction = (name: string) => {
    const action = actions.find(a => a.name?.toLowerCase() === name.toLowerCase());
    if (!action) return undefined;
    return formatActionLabel(action).split(' · ').slice(1).join(' · ') || undefined;
  };

  const needsType = (selectedAction?.damageOptions?.length ?? 0) > 0;
  // The charge, grip and form the selected attack offers (D241)
  const canCharge = selectedAction ? hasCharge(selectedAction) : false;
  const twoHands = selectedAction ? twoHandedDamage(selectedAction) : undefined;
  const forms = selectedAction ? actionForms(selectedAction) : [];

  // The choices the selected action sends: only those it offers and the DM made
  function choices(): ActionChoices {
    return {
      ...(needsType ? { damageType } : {}),
      ...(canCharge && charged ? { charged: true } : {}),
      ...(twoHands && twoHanded ? { twoHanded: true } : {}),
      ...(forms.length > 0 && form ? { attackerForm: form } : {}),
      ...(area.active && placement ? { area: placement } : {}),
    };
  }

  function switchTab(next: Tab) {
    setTab(next);
    selectAction(null);
    setMultiattackName(null);
  }

  return (
    <div className="px-4 py-2 border-t border-rule-light bg-page">
      {(hasLegendary || hasLair || bonusActions.length > 0 || reactions.length > 0 || traitActions.length > 0) && (
        <div className="flex flex-wrap gap-2 mb-2">
          <TabBtn active={tab === 'actions'} onClick={() => switchTab('actions')} label={`Actions (${actions.length})`} />
          {bonusActions.length > 0 && <TabBtn active={tab === 'bonus'} onClick={() => switchTab('bonus')} label={`Bonus actions (${bonusActions.length})`} />}
          {reactions.length > 0 && <TabBtn active={tab === 'reactions'} onClick={() => switchTab('reactions')} label={`Reactions (${reactions.length})`} />}
          {hasLegendary && <TabBtn active={tab === 'legendary'} onClick={() => switchTab('legendary')} label={`Legendary (${legendaryRemaining})`} />}
          {hasLair && <TabBtn active={tab === 'lair'} onClick={() => switchTab('lair')} label={`Lair (${lair.length})`} />}
          {traitActions.length > 0 && <TabBtn active={tab === 'traits'} onClick={() => switchTab('traits')} label={`Traits (${traitActions.length})`} />}
        </div>
      )}

      {tab === 'legendary' && ownTurn && (
        <p role="note" className="mb-2 font-body text-[13px] font-semibold text-faint">
          Legendary actions are used on other creatures' turns, not {participant.displayName}'s own.
        </p>
      )}
      {tab === 'traits' && (
        <p role="note" className="mb-2 font-body text-[13px] font-semibold text-faint">
          Traits are used when they trigger, as a charge after {participant.displayName} moves, and cost no action.
        </p>
      )}
      {overBudget && (
        <p className="mb-2 font-body text-[13px] font-semibold text-cls-fighter">Over the action economy: {overBudget}</p>
      )}
      {tab === 'lair' && !lairReady && (
        <p role="note" className="mb-2 font-body text-[13px] font-semibold text-faint">{lairReason}.</p>
      )}

      {/* Lair actions get full cards, the others compact buttons */}
      {tab === 'lair' ? (
        <div className="space-y-2 mb-2">
          {currentActions.map(a => {
            const manual = !isAutomatable(a);
            const dmg = damageEffect(a);
            return (
              <button
                type="button"
                key={a.name}
                disabled={!lairReady || (manual && executing)}
                aria-pressed={manual ? undefined : selectedAction?.name === a.name}
                title={lairReady ? undefined : lairReason}
                className={`block w-full text-left border p-3 transition-colors ${
                  !lairReady ? 'opacity-40 cursor-not-allowed border-rule-light bg-card' :
                  selectedAction?.name === a.name
                    ? 'border-ink bg-page-alt cursor-pointer'
                    : 'border-rule-light bg-card hover:bg-page-alt cursor-pointer'
                }`}
                onClick={() => {
                  if (!lairReady) return;
                  if (manual) {
                    // One lair action at a time, as the other execute buttons
                    if (!executing) void execute(a.name, 'LAIR', { targetParticipantIds: targets });
                  } else {
                    selectAction(selectedAction?.name === a.name ? null : a);
                  }
                }}
              >
                <span className="flex items-center gap-2 mb-1">
                  <Castle className="w-4 h-4 text-cls-warlock flex-shrink-0" />
                  <span className="font-heading text-[15px] font-semibold tracking-[0.01em] text-ink">{a.name}</span>
                  {a.saveDC && <span className="font-heading text-[11px] font-semibold tracking-[0.02em] text-muted">DC {a.saveDC} {a.saveAbility?.toUpperCase()}</span>}
                  {dmg && (
                    <span className="font-heading text-[11px] font-semibold tracking-[0.02em] text-muted">
                      {dmg.damageDice} {dmg.damageType === 'option' ? a.damageOptions?.join('/') : dmg.damageType}
                    </span>
                  )}
                  {manual && (
                    <span className="font-heading text-[11px] font-semibold tracking-[0.02em] px-1.5 py-0.5 bg-cls-monk-bg text-cls-monk border border-cls-monk/30 ml-auto">Manual</span>
                  )}
                  {!manual && selectedAction?.name === a.name && (
                    <span className="font-heading text-[11px] font-semibold tracking-[0.02em] px-1.5 py-0.5 bg-ink text-card ml-auto">Selected</span>
                  )}
                </span>
                <span className="block font-body text-[15px] font-semibold text-muted leading-snug">{a.description}</span>
              </button>
            );
          })}
        </div>
      ) : (
        <div className="flex flex-wrap gap-1 mb-2">
          {currentActions.filter(a => !a.isMultiattack).map(a => {
            const left = usesLeft(a);
            const spent = left === 0;
            const recharged = isRecharged(a) && !spent;
            const manual = !isAutomatable(a);
            const isLegendary = tab === 'legendary';
            const actionCost = a.cost || 1;
            const legendaryDepleted = isLegendary && legendaryRemaining < actionCost;
            const legendaryOnOwnTurn = isLegendary && ownTurn;
            return (
              <button
                key={a.name}
                disabled={!recharged || executing || legendaryDepleted || legendaryOnOwnTurn}
                onClick={() => {
                  if (legendaryDepleted || legendaryOnOwnTurn || !recharged) return;
                  setMultiattackName(null);
                  if (manual) {
                    // The DM resolves it: the server logs it with the targets chosen, or none
                    void execute(a.name, TAB_SOURCE[tab], { targetParticipantIds: targets });
                  } else {
                    selectAction(selectedAction?.name === a.name ? null : a);
                  }
                }}
                className={`px-2 py-1 font-heading text-[12px] font-semibold tracking-[0.02em] border transition-colors
                  ${!recharged || legendaryDepleted || legendaryOnOwnTurn ? 'opacity-40 cursor-not-allowed border-rule-light bg-card text-muted' :
                    manual ? 'border-cls-monk bg-cls-monk-bg text-cls-monk hover:bg-cls-monk/20' :
                    selectedAction?.name === a.name ? 'border-ink bg-ink text-card' :
                    'border-monster bg-monster-bg text-monster hover:bg-monster/20'}`}
                title={legendaryOnOwnTurn ? `Not on ${participant.displayName}'s own turn`
                  : spent ? `No uses left: ${participant.displayName} has used all ${a.limitedUses?.maxUses}, and rests don't happen during an encounter`
                  : legendaryDepleted ? `Not enough legendary actions (need ${actionCost}, have ${legendaryRemaining})`
                  : [a.description || formatActionLabel(a), a.dmNote && `DM: ${a.dmNote}`].filter(Boolean).join(' — ')}
              >
                {a.name}
                {(a.cost ?? 0) > 0 && <span className="ml-1 text-[11px] opacity-70">({a.cost})</span>}
                {/* Words, not a tick, which read as "selected" (review 25) */}
                {a.recharge && !a.limitedUses && !recharged && <span className="ml-1 text-[11px]">↻ recharging</span>}
                {a.recharge && !a.limitedUses && recharged && <span className="ml-1 text-[11px] font-normal">ready</span>}
                {a.limitedUses && (
                  <span className="ml-1 text-[11px] opacity-70">[{left}/{a.limitedUses.maxUses} left]</span>
                )}
                {legendaryDepleted && <span className="ml-1 text-[11px]">✗</span>}
              </button>
            );
          })}
        </div>
      )}

      {/* Multiattack buttons: each opens a target picker per attack (D165) */}
      {tab === 'actions' && actions.filter(a => a.isMultiattack).map(a => (
        <button
          key={a.name}
          disabled={executing}
          aria-pressed={multiattackName === a.name}
          onClick={() => { selectAction(null); setMultiattackName(multiattackName === a.name ? null : a.name); }}
          className={`px-2 py-1 font-heading text-[12px] font-semibold tracking-[0.02em] border mr-1 mb-1 ${
            multiattackName === a.name ? 'border-ink bg-ink text-card' : 'border-cls-monk bg-cls-monk-bg text-cls-monk hover:bg-cls-monk/20'}`}
        >
          ⚔ {a.name}
        </button>
      ))}

      {tab === 'actions' && multiattackName && (
        <MultiattackPicker
          key={multiattackName}
          monster={participant}
          participants={participants}
          actionName={multiattackName}
          describe={describeAction}
          executing={executing}
          onExecute={(componentTargetIds, componentDamageTypes, componentChoices) => {
            void execute(multiattackName, 'ACTION', componentTargetIds
              ? { targetParticipantIds: [], componentTargetIds, ...(componentDamageTypes ? { componentDamageTypes } : {}),
                ...(componentChoices ?? {}) }
              : { targetParticipantIds: [] });
            setMultiattackName(null);
          }}
        />
      )}

      {/* Target selector for automatable actions; a multiattack has its own per attack */}
      {!(tab === 'actions' && multiattackName) && map && (
        <div className="mt-2">
          <button type="button" aria-expanded={showMap} onClick={() => setShowMap(open => !open)}
            className="inline-flex items-center gap-1 font-body text-[13px] font-semibold text-muted underline hover:text-ink">
            <MapIcon className="w-3.5 h-3.5" />{showMap ? 'Hide the map' : 'Pick on the map'}
          </button>
          {showMap && (
            <Suspense fallback={<div className="py-6"><Spinner label="Loading the map" /></div>}>
              <PickMap actorId={participant.id} targeting={aimedTargeting} participants={participants}
                verdicts={verdicts} selected={targets} onTap={pickTarget} area={area.active ? area : null} isDm={isDm} />
            </Suspense>
          )}
        </div>
      )}
      {!(tab === 'actions' && multiattackName) && <div className="flex flex-wrap gap-1 mt-2">
        {participants.filter(t => t.id !== participant.id).map(t => {
          const verdict = verdicts.get(t.id);
          const on = targets.includes(t.id);
          const reason = verdict?.reason ?? null;
          return (
            <TargetChip key={t.id} name={t.displayName} on={on} reason={reason} distance={verdict?.distance ?? null}
              disabled={area.active ? !area.canToggle(t.id) : !canPick(verdict, isDm, on)}
              onClick={() => pickTarget(t.id)} />
          );
        })}
      </div>}

      {/* Execute button for the selected automatable action, with what the DM applies by hand (D174) */}
      {selectedAction && (
        <div className="mt-2">
          {selectedAction.dmNote && (
            <p className="mb-1 font-body text-[13px] font-semibold text-muted">DM: {selectedAction.dmNote}</p>
          )}
          {/* What the map chose for "each creature of its choice" (D246, phase 5) */}
          {selectedAction.choiceWithinFeet && board?.placed.has(participant.id) && !area.active && (
            <p role="note" className="mb-1 font-body text-[13px] font-semibold text-muted">
              Chosen from the map: the hostile creatures within {selectedAction.choiceWithinFeet} ft
              of {participant.displayName}, leaving out those immune after a save. Add or remove any: whom it
              chooses, and who is aware of it, are yours.
            </p>
          )}
          {/* The damage type the monster chooses, as a dracohydra's Bite (FTD, D207) */}
          {needsType && (
            <Select label="Damage type" className="mb-2 max-w-xs" value={damageType} onChange={e => setDamageType(e.target.value)}>
              <option value="">Choose a damage type</option>
              {selectedAction.damageOptions?.map(type => <option key={type} value={type}>{type}</option>)}
            </Select>
          )}
          {/* A versatile weapon's grip, one hand unless the DM says two (D241) */}
          {twoHands && (
            <Select label="Grip" className="mb-2 max-w-xs" value={twoHanded ? 'two' : 'one'}
              onChange={e => setTwoHanded(e.target.value === 'two')}>
              <option value="one">One-handed ({oneHandedDamage(selectedAction)})</option>
              <option value="two">Two-handed ({twoHands})</option>
            </Select>
          )}
          {/* The form the attack's damage depends on, as a wereraven's beak in raven form (D241) */}
          {forms.length > 0 && (
            <Select label="Form" className="mb-2 max-w-xs" value={form} onChange={e => setForm(e.target.value)}>
              <option value="">As the app sees it</option>
              <option value={USUAL_FORM}>Usual damage ({oneHandedDamage(selectedAction)})</option>
              {forms.map(f => <option key={f} value={f}>{formLabel(selectedAction, f)}</option>)}
            </Select>
          )}
          {/* A charge's extra damage and save come only when the monster charged (D241) */}
          {canCharge && (
            <label className="flex items-start gap-2 mb-2 cursor-pointer">
              <input type="checkbox" checked={charged} onChange={e => setCharged(e.target.checked)}
                className="mt-1 accent-ink" />
              <span className="font-body text-[13px] font-semibold text-ink">
                {chargeLabel(selectedAction.charge?.feet)}
                {selectedAction.charge?.note && (
                  <span className="block text-faint">{selectedAction.charge.trait ?? 'Charge'}: {selectedAction.charge.note}</span>
                )}
              </span>
            </label>
          )}
          {/* What each target's and the monster's conditions add to an attack roll; a ranged attack is made from
              beyond 5 feet, as the server takes it (D161) */}
          {isAttackAction(selectedAction) && participants.filter(p => targets.includes(p.id)).map(t => {
            const feet = distanceBetween(board, participant.id, t.id);
            const ranged = feet !== null && rangedAt(targeting, feet);
            return (
              <div key={t.id}>
                <AttackRollSources attacker={participant} target={t} named
                  withinFiveFeet={feet !== null ? feet <= 5 : !(selectedAction.attackType ?? '').toUpperCase().startsWith('RANGED')} />
                {/* The server gives a ranged attack its disadvantage at long range and next to a hostile creature (D246) */}
                {ranged && bandAt(targeting, feet) === 'long' && (
                  <p role="note" className="font-body text-[13px] font-semibold text-cls-fighter">
                    {t.displayName} is {feet} ft away, at long range: the roll has disadvantage (PHB p.147).
                  </p>
                )}
                {ranged && foe && (
                  <p role="note" className="font-body text-[13px] font-semibold text-cls-fighter">
                    {foe.displayName} is within 5 ft of {participant.displayName}: its ranged attack
                    on {t.displayName} has disadvantage (PHB p.195).
                  </p>
                )}
              </div>
            );
          })}
          {targets.length === 0 && (
            <p role="note" className="mb-1 font-body text-[13px] font-semibold text-faint">Choose a target first.</p>
          )}
          <button
            disabled={targets.length === 0 || executing || (needsType && !damageType)
              || (tab === 'legendary' && (ownTurn || legendaryRemaining < (selectedAction.cost || 1)))
              || (tab === 'lair' && !lairReady)}
            onClick={() => {
              if (tab === 'legendary' && (ownTurn || legendaryRemaining < (selectedAction.cost || 1))) return;
              if (tab === 'lair' && !lairReady) return;
              if (needsType && !damageType) return;
              void execute(selectedAction.name, TAB_SOURCE[tab], undefined, choices());
              selectAction(null);
            }}
            className="px-3 py-1 bg-ink hover:bg-ink/90 disabled:bg-page-alt disabled:text-faint text-card font-heading text-[12px] font-semibold tracking-[0.02em]"
          >
            {executing ? 'Executing...' : `Execute ${selectedAction.name}${targets.length > 0 ? ` (${targets.length} target${targets.length !== 1 ? 's' : ''})` : ''}`}
          </button>
        </div>
      )}

      {result && (
        <div className={`mt-2 p-3 border font-body text-[15px] font-semibold ${'error' in result ? 'bg-debuff-bg border-debuff text-debuff' : 'bg-buff-bg border-buff text-buff'}`}>
          {'error' in result ? result.error : (
            <>
              {takenBack && <div className="text-muted">Taken back: undone since</div>}
              <div className={takenBack ? 'line-through text-muted' : undefined}>
              {result.response.description}
              {result.response.targetResults?.map((tr, i) => (
                <div key={`${tr.targetId}-${i}`}>{tr.targetName}: {tr.attackOutcome}{tr.damage > 0 ? ` — ${damageBreakdown(tr.damage, tr.damageParts) ?? `${tr.damage} ${tr.damageType}`}` : ''}{(tr.conditionsApplied?.length ?? 0) > 0 ? ` — ${tr.conditionsApplied.join(', ')}` : ''}</div>
              ))}
              </div>
            </>
          )}
          <button className="mt-1 font-body text-[15px] font-semibold text-muted underline hover:text-ink" onClick={() => setResult(null)}>Clear</button>
        </div>
      )}
    </div>
  );
}

/**
 * A creature an action can be aimed at (D246): its name and, on the map, how far it is; greyed with the reason when the
 * action can't reach it, and dashed when the DM chose it anyway.
 */
export function TargetChip({ name, on, reason, distance, disabled, onClick, label }: {
  name: string; on: boolean; reason: string | null; distance: number | null; disabled: boolean; onClick: () => void;
  label?: string;
}) {
  return (
    <button type="button" onClick={onClick} disabled={disabled} aria-pressed={on} aria-label={label}
      title={reason ? (on ? `DM override: ${reason}` : reason) : undefined}
      className={`px-2 py-0.5 pointer-coarse:min-h-11 font-heading text-[11px] font-semibold tracking-[0.02em] border transition-colors
        ${on ? (reason ? 'bg-monster text-card border-debuff border-dashed' : 'bg-monster text-card border-monster')
          : reason ? 'bg-card border-rule-light text-faint opacity-60 disabled:cursor-not-allowed hover:bg-monster-bg'
            : 'bg-card border-rule-light hover:bg-monster-bg'}`}
    >
      {name}
      {distance !== null && <span className="ml-1 opacity-70">{distance} ft</span>}
      {reason && <span className="ml-1 opacity-80">· {on ? 'override' : reason}</span>}
    </button>
  );
}

function TabBtn({ active, onClick, label }: { active: boolean; onClick: () => void; label: string }) {
  return (
    <button
      onClick={onClick}
      className={`px-2 py-0.5 font-heading text-[11px] font-semibold tracking-[0.02em] transition-colors
        ${active ? 'bg-monster text-card' : 'bg-card border border-rule-light text-muted hover:text-ink'}`}
    >
      {label}
    </button>
  );
}
