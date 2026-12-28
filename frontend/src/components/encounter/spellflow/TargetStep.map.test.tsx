import { describe, it, expect, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState, type ReactNode } from 'react';
import { makeMockParticipant } from '../../../test/mocks/handlers';
import { LiveEncounterContext, type LiveEncounter } from '../../../context/liveEncounter';
import { MapStore } from '../../../map/mapStore';
import type { BattleMapCanvasProps } from '../../map/BattleMapCanvas';
import type { Targeting } from '../../../types/combat';
import type { EncounterView } from '../../../types/encounter';
import type { BattleMap, MapToken } from '../../../types/map';
import type { SpellTargetingInfo } from '../../../types/reference';
import TargetStep from './TargetStep';

// Konva needs a real canvas, so the map is its tokens as buttons that tap them, with what the overlay draws
vi.mock('../../map/BattleMapCanvas', () => ({
  default: (props: BattleMapCanvasProps) => (
    <div data-testid="pick-map" data-range={props.overlay?.range?.normal.length ?? 0}>
      {props.map.tokens.map(token => (
        <button key={token.participantId} type="button" data-mark={props.overlay?.marks?.[token.participantId] ?? ''}
          onClick={() => props.onTokenTap?.(token.participantId)}>
          tap {token.participantId}
        </button>
      ))}
    </div>
  ),
}));

const wizard = makeMockParticipant('wizard', 'Elminster', 'PLAYER', { allegiance: 'party' });
const goblin = makeMockParticipant('goblin', 'Test Goblin', 'MONSTER', { allegiance: 'monsters', armourClass: 15 });
const orc = makeMockParticipant('orc', 'Orc', 'MONSTER', { allegiance: 'monsters', armourClass: 13 });
const participants = [wizard, goblin, orc];

const FIRE_BOLT: Targeting = { rangeType: 'DISTANCE', rangeFeet: 120, targetTypes: [], affectsOnly: [], noEffectOn: [] };
const ONE: SpellTargetingInfo = {
  maxTargets: 1, selfOnly: false, canTargetSelf: false, canTargetAllies: true, canTargetEnemies: true,
  targetType: 'SINGLE_TARGET', hasRepeatEffect: false,
};

const token = (participantId: string, x: number): MapToken => ({ participantId, x, y: 0, size: 'MEDIUM', version: 1 });

function storeWith(tokens: MapToken[]) {
  const store = new MapStore();
  const map: BattleMap = {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 10, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, version: 1, tokens,
  };
  store.load(map);
  return store;
}

// The target step as the spell flow drives it, its targets held in state
function Harness({ initial = [] as string[], targeting = FIRE_BOLT }: { initial?: string[]; targeting?: Targeting }) {
  const [selected, setSelected] = useState<string[]>(initial);
  return (
    <TargetStep spellName="Fire Bolt" caster={wizard} participants={participants} selectedTargets={selected}
      onToggle={id => setSelected(s => (s.includes(id) ? s.filter(t => t !== id) : [...s, id]))}
      targetingInfo={ONE} targetingLoading={false} onProceed={vi.fn()} targeting={targeting} />
  );
}

function renderStep(view: EncounterView, store: MapStore | null, targeting: Targeting = FIRE_BOLT) {
  const live = { view, mapStore: store ?? new MapStore() } as unknown as LiveEncounter;
  const wrap = (children: ReactNode) => <LiveEncounterContext.Provider value={live}>{children}</LiveEncounterContext.Provider>;
  render(wrap(<Harness targeting={targeting} />));
  return userEvent.setup();
}

const row = (name: RegExp) => screen.getByRole('button', { name });

describe('TargetStep on the Battle Map (D246)', () => {
  it("notes a ranged spell attack's disadvantage next to a hostile creature (PHB p.195; review 25)", async () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 1), token('orc', 6)]),
      { ...FIRE_BOLT, spellAttack: 'RANGED' } as Targeting);

    expect(await screen.findByTestId('pick-map')).toBeInTheDocument();
    expect(screen.getByText(/Test Goblin is within 5 ft of Elminster: Fire Bolt's ranged spell attack has disadvantage/))
      .toBeInTheDocument();
  });

  it('notes nothing for a spell that makes no ranged spell attack', async () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 1), token('orc', 6)]));

    expect(await screen.findByTestId('pick-map')).toBeInTheDocument();
    expect(screen.queryByText(/ranged spell attack has disadvantage/)).toBeNull();
  });

  it('shows each distance and greys a creature out of range, which a player can neither tap nor click', async () => {
    const user = renderStep('player', storeWith([token('wizard', 0), token('goblin', 6), token('orc', 25)]));

    expect(await screen.findByTestId('pick-map')).toBeInTheDocument();
    expect(row(/Test Goblin/)).toHaveTextContent('30 ft');
    expect(row(/Orc/)).toHaveTextContent('Out of range (125 ft)');
    expect(row(/Orc/)).toBeDisabled();
    expect(screen.getByRole('button', { name: 'tap orc' })).toHaveAttribute('data-mark', 'ineligible');
    // The spell's 120 ft shaded from the wizard's token
    expect(Number(screen.getByTestId('pick-map').dataset.range)).toBeGreaterThan(0);

    await user.click(screen.getByRole('button', { name: 'tap orc' }));
    expect(row(/Orc/)).toHaveAttribute('aria-pressed', 'false');
    await user.click(screen.getByRole('button', { name: 'tap goblin' }));
    expect(row(/Test Goblin/)).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: 'tap goblin' })).toHaveAttribute('data-mark', 'chosen');
  });

  it('lets the DM choose a creature out of range, marked as an override', async () => {
    const user = renderStep('dm', storeWith([token('wizard', 0), token('goblin', 6), token('orc', 25)]));

    await user.click(await screen.findByRole('button', { name: 'tap orc' }));

    expect(row(/Orc/)).toHaveAttribute('aria-pressed', 'true');
    expect(within(row(/Orc/)).getByText('DM override')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'tap orc' })).toHaveAttribute('data-mark', 'override');
  });

  it("gives no range verdict for a token that isn't on the map", async () => {
    renderStep('player', storeWith([token('wizard', 0)]));

    await screen.findByTestId('pick-map');
    expect(row(/Orc/)).toBeEnabled();
    expect(row(/Orc/)).not.toHaveTextContent(/ft/);
  });

  it('hides the map on request, and offers none without one', async () => {
    const user = renderStep('player', storeWith([token('wizard', 0)]));

    await user.click(await screen.findByRole('button', { name: /Hide the map/ }));

    expect(screen.queryByTestId('pick-map')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Pick on the map/ })).toBeInTheDocument();
  });

  it('offers no map when the encounter has none', () => {
    renderStep('player', null);
    expect(screen.queryByRole('button', { name: /Pick on the map|Hide the map/ })).not.toBeInTheDocument();
  });
});
