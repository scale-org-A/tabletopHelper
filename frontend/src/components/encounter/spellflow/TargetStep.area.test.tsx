import { describe, it, expect, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState, type ReactNode } from 'react';
import { makeMockParticipant } from '../../../test/mocks/handlers';
import { LiveEncounterContext, type LiveEncounter } from '../../../context/liveEncounter';
import { MapStore } from '../../../map/mapStore';
import type { BattleMapCanvasProps } from '../../map/BattleMapCanvas';
import type { AreaPlacement, Targeting } from '../../../types/combat';
import type { EncounterParticipant, EncounterView } from '../../../types/encounter';
import type { BattleMap, MapToken } from '../../../types/map';
import type { SpellTargetingInfo } from '../../../types/reference';
import TargetStep from './TargetStep';

// Konva needs a real canvas, so the map is its tokens as buttons, and the template's origin with buttons that drag it
// to a point or turn it to face one, as the canvas would
vi.mock('../../map/BattleMapCanvas', () => ({
  default: (props: BattleMapCanvasProps) => {
    const template = props.overlay?.template;
    return (
      <div data-testid="pick-map">
        {props.map.tokens.map(token => (
          <button key={token.participantId} type="button" data-mark={props.overlay?.marks?.[token.participantId] ?? ''}
            onClick={() => props.onTokenTap?.(token.participantId)}>
            tap {token.participantId}
          </button>
        ))}
        {template && (
          <div data-testid="template" data-origin={`${template.origin.x},${template.origin.y}`}
            data-out-of-range={String(template.outOfRange)} data-cells={template.cells.length}>
            <button type="button" onClick={() => template.moveTo({ x: 100, y: 1 })}>drag to 100</button>
            <button type="button" onClick={() => template.moveTo({ x: 150, y: 1 })}>drag to 150</button>
            <button type="button" onClick={() => template.moveTo({ x: 190, y: 90 })}>drag far away</button>
            <button type="button" onClick={() => template.aimAt({ x: 2.5, y: 100 })}>aim down</button>
          </div>
        )}
      </div>
    );
  },
}));

const wizard = makeMockParticipant('wizard', 'Elminster', 'PLAYER', { allegiance: 'party' });
const fighter = makeMockParticipant('fighter', 'Bruenor', 'PLAYER', { allegiance: 'party', creatureType: 'humanoid' });
const goblin = makeMockParticipant('goblin', 'Test Goblin', 'MONSTER', { allegiance: 'monsters', creatureType: 'humanoid' });
const wolf = makeMockParticipant('wolf', 'Wolf', 'MONSTER', { allegiance: 'monsters', creatureType: 'beast' });
const participants = [wizard, fighter, goblin, wolf];

const FIREBALL: Targeting = {
  rangeType: 'DISTANCE', rangeFeet: 150, targetTypes: [], noEffectOn: [], affectsOnly: [],
  area: { shape: 'SPHERE', sizeFeet: 20, origin: 'POINT' },
};
const BURNING_HANDS: Targeting = {
  rangeType: 'SELF', targetTypes: [], noEffectOn: [], affectsOnly: [], area: { shape: 'CONE', sizeFeet: 15, origin: 'SELF' },
};
const CALM_EMOTIONS: Targeting = { ...FIREBALL, rangeFeet: 60, affectsOnly: ['humanoid'] };
const ANY: SpellTargetingInfo = {
  maxTargets: -1, selfOnly: false, canTargetSelf: false, canTargetAllies: false, canTargetEnemies: true,
  targetType: 'AREA', hasRepeatEffect: false,
};

const token = (participantId: string, x: number, y = 0): MapToken => ({ participantId, x, y, size: 'MEDIUM', version: 1 });

function storeWith(tokens: MapToken[]) {
  const store = new MapStore();
  const map: BattleMap = {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1, tokens,
  };
  store.load(map);
  return store;
}

let sent: { targets: string[]; placement: AreaPlacement | null } = { targets: [], placement: null };
const proceed = vi.fn();

// The target step as the spell flow drives it, its targets and placement held in state
function Harness({ targeting, caster = wizard, info = ANY }:
  { targeting: Targeting; caster?: EncounterParticipant; info?: SpellTargetingInfo }) {
  const [selected, setSelected] = useState<string[]>([]);
  const [placement, setPlacement] = useState<AreaPlacement | null>(null);
  sent = { targets: selected, placement };
  return (
    <TargetStep spellName="Area Spell" caster={caster} participants={participants} selectedTargets={selected}
      onToggle={id => setSelected(s => (s.includes(id) ? s.filter(t => t !== id) : [...s, id]))}
      targetingInfo={info} targetingLoading={false} onProceed={proceed} targeting={targeting}
      onChangeTargets={setSelected} areaPlacement={placement} onAreaPlacement={setPlacement} />
  );
}

function renderStep(view: EncounterView, store: MapStore, targeting: Targeting = FIREBALL, info: SpellTargetingInfo = ANY) {
  const live = { view, mapStore: store } as unknown as LiveEncounter;
  const wrap = (children: ReactNode) => <LiveEncounterContext.Provider value={live}>{children}</LiveEncounterContext.Provider>;
  render(wrap(<Harness targeting={targeting} info={info} />));
  return userEvent.setup();
}

const row = (name: RegExp) => screen.getByRole('button', { name });
const origin = () => screen.getByTestId('template').dataset.origin;

describe('TargetStep aiming an area with its template (D246, phase 4)', () => {
  it('starts the template at the nearest creature in range and chooses those it covers', async () => {
    renderStep('player', storeWith([token('wizard', 0), token('fighter', 30), token('goblin', 6), token('wolf', 7)]));

    expect(await screen.findByTestId('template')).toBeInTheDocument();
    expect(row(/Test Goblin/)).toHaveAttribute('aria-pressed', 'true');
    expect(row(/Wolf/)).toHaveAttribute('aria-pressed', 'true');
    expect(row(/Bruenor/)).toHaveTextContent('Outside the area');
    expect(row(/Bruenor/)).toBeDisabled();
    expect(screen.getByRole('button', { name: 'tap fighter' })).toHaveAttribute('data-mark', 'ineligible');
    expect(sent.targets).toEqual(['goblin', 'wolf']);
    expect(sent.placement).not.toBeNull();
    expect(screen.getByText(/20-ft sphere\. Drag it or tap the map to move it\. Affects 2 creatures/)).toBeInTheDocument();
  });

  it('lets a covered creature be left out, which stays out as the template moves', async () => {
    const user = renderStep('player', storeWith([token('wizard', 0), token('fighter', 30), token('goblin', 6), token('wolf', 7)]));

    await user.click(await screen.findByRole('button', { name: 'tap goblin' }));
    expect(row(/Test Goblin/)).toHaveAttribute('aria-pressed', 'false');
    expect(sent.targets).toEqual(['wolf']);

    await user.click(screen.getByRole('button', { name: 'drag to 100' }));
    expect(origin()).toBe('100,0');
    expect(sent.placement).toEqual({ x: 100, y: 0, direction: 0 });
    // Moved away from both, then back over them: the goblin is still left out
    expect(sent.targets).toEqual([]);
    await user.click(screen.getByRole('button', { name: 'drag to 150' }));
    expect(sent.targets).toEqual(['fighter']);
  });

  it("holds a player's template within range, and goes on with nobody in it", async () => {
    const user = renderStep('player', storeWith([token('wizard', 0), token('goblin', 6)]));
    await screen.findByTestId('template');
    const before = origin();

    await user.click(screen.getByRole('button', { name: 'drag far away' }));
    expect(origin()).toBe(before);

    await user.click(screen.getByRole('button', { name: 'drag to 100' }));
    expect(sent.targets).toEqual([]);
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(proceed).toHaveBeenCalled();
  });

  it("lets the DM leave it beyond range, greyed, and add a creature outside it as an override", async () => {
    const user = renderStep('dm', storeWith([token('wizard', 0), token('fighter', 30), token('goblin', 6)]));
    await screen.findByTestId('template');

    await user.click(screen.getByRole('button', { name: 'tap fighter' }));
    expect(row(/Bruenor/)).toHaveAttribute('aria-pressed', 'true');
    expect(within(row(/Bruenor/)).getByText('DM override')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'tap fighter' })).toHaveAttribute('data-mark', 'override');

    await user.click(screen.getByRole('button', { name: 'drag far away' }));
    expect(screen.getByTestId('template')).toHaveAttribute('data-out-of-range', 'true');
    expect(screen.getByText(/Beyond its range/)).toBeInTheDocument();
  });

  it('highlights only the creature types an area affects, never refusing one of no known type', async () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 6), token('wolf', 7)]), CALM_EMOTIONS);
    await screen.findByTestId('template');

    expect(row(/Test Goblin/)).toHaveAttribute('aria-pressed', 'true');
    expect(row(/Wolf/)).toHaveAttribute('aria-pressed', 'false');
    expect(row(/Wolf/)).toHaveTextContent('Unaffected (only humanoid)');
    expect(row(/Wolf/)).toBeDisabled();
  });

  it('moves the template a square with an arrow key', async () => {
    const user = renderStep('player', storeWith([token('wizard', 0), token('goblin', 6)]));
    await screen.findByTestId('template');
    const [x, y] = origin()!.split(',').map(Number);

    const map = screen.getByLabelText(/Battle Map: aim the 20-ft sphere/);
    map.focus();
    await user.keyboard('{ArrowRight}');

    expect(origin()).toBe(`${x + 5},${y}`);
  });

  it("aims a Self cone from its caster's edge, turned by the buttons, leaving its caster out", async () => {
    const user = renderStep('player', storeWith([token('wizard', 0, 5), token('goblin', 2, 5), token('wolf', 0, 8)]),
      BURNING_HANDS);
    await screen.findByTestId('template');

    expect(sent.targets).toEqual(['goblin']);
    expect(row(/Elminster/)).toHaveAttribute('aria-pressed', 'false');
    // From the wizard's top right corner, aimed through the goblin's middle (DMG p.251: an intersection)
    expect(screen.getByText(/15-ft cone pointing 20°/)).toBeInTheDocument();
    expect(origin()).toBe('5,25');

    await user.click(screen.getByRole('button', { name: 'Turn the area right' }));
    expect(screen.getByText(/15-ft cone pointing 35°/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'aim down' }));
    expect(sent.placement?.direction).toBe(90);
    expect(sent.targets).toEqual(['wolf']);
  });
});

describe('TargetStep: a player taps a creature outside the area (review 25 L10)', () => {
  it('moves the template onto it, choosing it, rather than doing nothing', async () => {
    const user = renderStep('player', storeWith([token('wizard', 0), token('fighter', 20), token('goblin', 6), token('wolf', 7)]));
    await screen.findByTestId('template');
    const before = origin();
    expect(row(/Bruenor/)).toHaveAttribute('aria-pressed', 'false');

    await user.click(screen.getByRole('button', { name: 'tap fighter' }));

    expect(origin()).not.toBe(before);
    expect(row(/Bruenor/)).toHaveAttribute('aria-pressed', 'true');
    expect(row(/Test Goblin/)).toHaveAttribute('aria-pressed', 'false');
  });
});


describe('TargetStep: a harmful area whose side flags say "allies" (review 25 recheck N1)', () => {
  // Cloud of Daggers' 5-foot cube centred on a point within 60 feet (PHB p.222), with the flags its data once had
  const CLOUD_OF_DAGGERS = {
    rangeType: 'DISTANCE', rangeFeet: 60, targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape: 'CUBE', sizeFeet: 5, origin: 'POINT', centred: true },
  } as Targeting;
  const ALLIES_ONLY: SpellTargetingInfo = { ...ANY, canTargetSelf: false, canTargetAllies: true, canTargetEnemies: false };

  it('starts the cube over the adjacent wolf, not on its caster, and ticks the wolf', async () => {
    renderStep('player', storeWith([token('wizard', 5, 5), token('fighter', 4, 5), token('wolf', 6, 5),
      token('goblin', 30, 15)]), CLOUD_OF_DAGGERS, ALLIES_ONLY);

    expect(await screen.findByTestId('template')).toHaveAttribute('data-cells', '1');
    expect(row(/Wolf/)).toHaveAttribute('aria-pressed', 'true');
    expect(row(/Elminster/)).toHaveAttribute('aria-pressed', 'false');
    expect(row(/Bruenor/)).toHaveAttribute('aria-pressed', 'false');
    expect(sent.targets).toEqual(['wolf']);
    // Its range is measured to its middle, and the caption says so (review 25 recheck L-N5)
    expect(screen.getByText(/Centre 5 ft away \(range 60 ft\)/)).toBeInTheDocument();
    expect(screen.queryByText(/Origin \d+ ft away/)).toBeNull();
  });
});

describe('TargetStep: a cast that affects nobody, its area acting later (PHB p.222, D246)', () => {
  // Cloud of Daggers as the server now sends it: its cube hurts a creature only when it enters it or starts its turn there
  const CLOUD_OF_DAGGERS = {
    rangeType: 'DISTANCE', rangeFeet: 60, targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape: 'CUBE', sizeFeet: 5, origin: 'POINT', centred: true }, areaTargets: 'NONE',
  } as Targeting;

  it('places the template but ticks and lists no one, saying who it reaches later', async () => {
    const user = renderStep('player', storeWith([token('wizard', 5, 5), token('wolf', 6, 5), token('goblin', 30, 15)]),
      CLOUD_OF_DAGGERS);

    expect(await screen.findByTestId('template')).toBeInTheDocument();
    expect(sent.placement).not.toBeNull();
    expect(sent.targets).toEqual([]);
    // The caption, and what a screen reader is told once it settles
    expect(screen.getAllByText(/No one is affected when cast; creatures entering or starting their turn here get a prompt/))
      .not.toHaveLength(0);
    expect(screen.queryByText(/Affects \d+ creature/)).toBeNull();
    expect(screen.queryByRole('button', { name: /Wolf/ })).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(proceed).toHaveBeenCalled();
    expect(sent.targets).toEqual([]);
  });

  it("moves the template onto a creature the DM taps, rather than adding it", async () => {
    const user = renderStep('dm', storeWith([token('wizard', 5, 5), token('wolf', 6, 5), token('goblin', 30, 15)]),
      CLOUD_OF_DAGGERS);
    await screen.findByTestId('template');
    const before = origin();

    await user.click(screen.getByRole('button', { name: 'tap goblin' }));

    expect(origin()).not.toBe(before);
    expect(sent.targets).toEqual([]);
    expect(screen.getByRole('button', { name: 'tap goblin' })).not.toHaveAttribute('data-mark', 'override');
  });
});
