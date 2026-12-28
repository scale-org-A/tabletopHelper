import { describe, it, expect } from 'vitest';
import { act, renderHook } from '@testing-library/react';
import { useState } from 'react';
import { makeMockParticipant } from '../test/mocks/handlers';
import type { AreaPlacement, Targeting } from '../types/combat';
import type { BattleMap, MapToken } from '../types/map';
import { mapBoard } from './targetEligibility';
import { areaSense, areaTargetsOf, useAreaTargets } from './useAreaTargets';

const token = (participantId: string, x: number, y: number): MapToken =>
  ({ participantId, x, y, size: 'MEDIUM', version: 1 });

const map: BattleMap = {
  encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
  coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1,
  tokens: [token('wizard', 2, 2), token('fighter', 3, 2), token('goblin', 10, 10), token('wolf', 20, 10)],
};
const board = mapBoard(map)!;
// The party and the goblin side by side, the wolf far off
const together = mapBoard({
  ...map, tokens: [token('wizard', 2, 2), token('fighter', 3, 2), token('goblin', 4, 3), token('wolf', 20, 10)],
})!;

const wizard = makeMockParticipant('wizard', 'Elminster', 'PLAYER', { allegiance: 'party' });
const fighter = makeMockParticipant('fighter', 'Bruenor', 'PLAYER', { allegiance: 'party' });
const goblin = makeMockParticipant('goblin', 'Goblin', 'MONSTER', { allegiance: 'monsters' });
const wolf = makeMockParticipant('wolf', 'Wolf', 'MONSTER', { allegiance: 'monsters' });
const participants = [wizard, fighter, goblin, wolf];

const FIREBALL: Targeting = {
  rangeType: 'DISTANCE', rangeFeet: 150, targetTypes: [], noEffectOn: [], affectsOnly: [],
  area: { shape: 'SPHERE', sizeFeet: 20, origin: 'POINT' },
};
// Over the goblin, and over the wolf, 50 feet apart
const ON_GOBLIN: AreaPlacement = { x: 55, y: 55, direction: 0 };
const ON_WOLF: AreaPlacement = { x: 105, y: 55, direction: 0 };
// Over the wizard, the fighter and the goblin on the board where they stand together
const ON_EVERYONE = { x: 20, y: 15, direction: 0 };

interface Props {
  isDm: boolean;
  enabled: boolean;
  given: AreaPlacement | null;
  maxTargets?: number;
  targeting?: Targeting;
  together?: boolean;
}

// The hook with its caller's state: the placement it is given and the targets it sends
function renderArea(initial: Props) {
  return renderHook((props: Props) => {
    const [placement, setPlacement] = useState<AreaPlacement | null>(props.given);
    const [targets, setTargets] = useState<string[]>([]);
    const area = useAreaTargets({
      actor: wizard, participants, targeting: props.targeting ?? FIREBALL, board: props.together ? together : board,
      isDm: props.isDm,
      enabled: props.enabled, maxTargets: props.maxTargets, placement, onPlacement: setPlacement,
      onTargets: setTargets,
    });
    return { area, placement, setPlacement, targets };
  }, { initialProps: initial });
}

describe('useAreaTargets: unticked and added creatures as the template moves (review 25 H1)', () => {
  it("keeps the DM's untick out of the targets once the template moves off the creature and back", () => {
    const { result } = renderArea({ isDm: true, enabled: true, given: ON_GOBLIN });
    expect(result.current.targets).toEqual(['goblin']);

    act(() => result.current.area.toggle('goblin'));
    expect(result.current.targets).toEqual([]);

    act(() => result.current.setPlacement(ON_WOLF));
    expect(result.current.targets).toEqual(['wolf']);
    act(() => result.current.setPlacement(ON_GOBLIN));
    expect(result.current.targets).toEqual([]);
  });

  it("keeps the DM's added creature once the template moves onto it", () => {
    const { result } = renderArea({ isDm: true, enabled: true, given: ON_GOBLIN });

    act(() => result.current.area.toggle('wolf'));
    expect(result.current.targets).toEqual(['goblin', 'wolf']);

    act(() => result.current.setPlacement(ON_WOLF));
    expect(result.current.targets).toEqual(['wolf']);
    act(() => result.current.setPlacement(ON_GOBLIN));
    expect(result.current.targets).toEqual(['goblin', 'wolf']);
  });
});

describe('useAreaTargets: a placement it was given (review 25 M7)', () => {
  it('puts the given placement back when it goes inactive, and starts from it again', () => {
    const { result, rerender } = renderArea({ isDm: false, enabled: true, given: ON_GOBLIN });
    expect(result.current.placement).toEqual(ON_GOBLIN);

    act(() => result.current.area.view!.moveTo({ x: 105, y: 55 }));
    expect(result.current.placement).toEqual(ON_WOLF);

    rerender({ isDm: false, enabled: false, given: ON_GOBLIN });
    expect(result.current.placement).toEqual(ON_GOBLIN);
    rerender({ isDm: false, enabled: true, given: ON_GOBLIN });
    expect(result.current.placement).toEqual(ON_GOBLIN);
    expect(result.current.targets).toEqual(['goblin']);
  });

  it('drops a placement it made itself when it goes inactive', () => {
    const { result, rerender } = renderArea({ isDm: false, enabled: true, given: null });
    expect(result.current.placement).not.toBeNull();

    rerender({ isDm: false, enabled: false, given: null });
    expect(result.current.placement).toBeNull();
  });
});

describe('useAreaTargets: a spell whose creatures are chosen (review 25 L8)', () => {
  const MASS_CURE: Targeting = { ...FIREBALL, rangeFeet: 60, areaTargets: 'ALLIES' } as Targeting;

  it("ticks the caster's side for Mass Cure Wounds, a boon by the server's areaTargets, leaving foes to the user", () => {
    const { result } = renderArea({
      isDm: false, enabled: true, together: true, given: ON_EVERYONE, maxTargets: 6, targeting: MASS_CURE,
    });
    expect(result.current.area.covered).toEqual(new Set(['wizard', 'fighter', 'goblin']));
    expect(result.current.targets).toEqual(['wizard', 'fighter']);

    act(() => result.current.area.toggle('goblin'));
    expect(result.current.targets).toEqual(['wizard', 'fighter', 'goblin']);
  });

  it("ticks the caster's foes for Slow, whose creatures are chosen with no side of its own", () => {
    const { result } = renderArea({ isDm: false, enabled: true, together: true, given: ON_EVERYONE, maxTargets: 6 });
    expect(result.current.targets).toEqual(['goblin']);
  });

  it('ticks everyone an area of no choice covers, as Fireball', () => {
    const { result } = renderArea({ isDm: false, enabled: true, together: true, given: ON_EVERYONE });
    expect(result.current.targets).toEqual(['wizard', 'fighter', 'goblin']);
  });

  it("ticks only foes for Destructive Wave's chosen creatures, and none for Guardian of Faith's cast", () => {
    expect(areaSense(0, 'CHOSEN')).toEqual({ sense: 'enemies', chooses: true });
    expect(areaSense(0, 'NONE')).toEqual({ sense: 'enemies', chooses: true, none: true });
    expect(areaTargetsOf({ ...FIREBALL, areaTargets: 'NONE' } as Targeting)).toBe('NONE');
    expect(areaTargetsOf({ ...FIREBALL, areaTargets: 'ALLIES' } as Targeting)).toBe('ALLIES');
    expect(areaTargetsOf({ ...FIREBALL, areaTargets: 'SOMETHING' } as Targeting)).toBeNull();
    expect(areaTargetsOf(FIREBALL)).toBeNull();

    const { result } = renderArea({
      isDm: false, enabled: true, together: true, given: ON_EVERYONE,
      targeting: { ...FIREBALL, areaTargets: 'NONE' } as Targeting,
    });
    expect(result.current.area.covered).toEqual(new Set(['wizard', 'fighter', 'goblin']));
    expect(result.current.targets).toEqual([]);
  });

  it("takes no targets at all for a cast that affects nobody, as Cloud of Daggers', not even the DM's (PHB p.222, D246)", () => {
    const { result } = renderArea({
      isDm: true, enabled: true, together: true, given: ON_EVERYONE,
      targeting: { ...FIREBALL, areaTargets: 'NONE' } as Targeting,
    });
    expect(result.current.area.none).toBe(true);
    expect(result.current.area.canToggle('goblin')).toBe(false);
    expect(result.current.area.canToggle('wolf')).toBe(false);
    act(() => result.current.area.toggle('goblin'));
    act(() => result.current.area.toggle('wolf'));
    expect(result.current.area.selected).toEqual([]);
    expect(result.current.targets).toEqual([]);
    // The template is still placed, for its lasting area
    expect(result.current.area.placement).toEqual(ON_EVERYONE);
  });

  it('affects whoever an area covers when the cast resolves, so none is false for Fireball', () => {
    const { result } = renderArea({ isDm: false, enabled: true, together: true, given: ON_EVERYONE });
    expect(result.current.area.none).toBe(false);
  });

  it('reads the sense from the areaTargets and the target limit alone', () => {
    expect(areaSense(0)).toEqual({ sense: 'enemies', chooses: false });
    expect(areaSense(0, 'ALLIES')).toEqual({ sense: 'allies', chooses: true });
    expect(areaSense(6)).toEqual({ sense: 'enemies', chooses: true });
    expect(areaSense(6, 'ALLIES')).toEqual({ sense: 'allies', chooses: true });
  });
});

describe('useAreaTargets: a harmful area the old side flags called a boon (review 25 recheck N1)', () => {
  // Cloud of Daggers' 5-foot cube centred on a point within 60 feet (PHB p.222); its old data said "allies only"
  const CLOUD_OF_DAGGERS: Targeting = {
    rangeType: 'DISTANCE', rangeFeet: 60, targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape: 'CUBE', sizeFeet: 5, origin: 'POINT', centred: true },
  } as Targeting;
  // The wolf beside the wizard, the fighter on her other side
  const close = mapBoard({
    ...map, tokens: [token('wizard', 5, 5), token('fighter', 4, 5), token('wolf', 6, 5), token('goblin', 30, 15)],
  })!;

  function renderCloud(given: AreaPlacement | null) {
    return renderHook(() => {
      const [placement, setPlacement] = useState<AreaPlacement | null>(given);
      const [targets, setTargets] = useState<string[]>([]);
      const area = useAreaTargets({
        actor: wizard, participants, targeting: CLOUD_OF_DAGGERS, board: close, isDm: false, enabled: true,
        placement, onPlacement: setPlacement, onTargets: setTargets,
      });
      return { area, placement, targets };
    });
  }

  it('starts the cube over the adjacent wolf, not on its caster, and ticks the wolf', () => {
    const { result } = renderCloud(null);
    expect(result.current.area.covered).toEqual(new Set(['wolf']));
    expect(result.current.targets).toEqual(['wolf']);
    expect(result.current.area.originFeet).toBe(5);
  });

  it('ticks the wolf when the cube is moved onto it from the caster', () => {
    const { result } = renderCloud({ x: 25, y: 25, direction: 0 });
    expect(result.current.targets).toEqual(['wizard']);
    act(() => result.current.area.view!.moveTo({ x: 32.5, y: 27.5 }));
    expect(result.current.area.covered).toEqual(new Set(['wolf']));
    expect(result.current.targets).toEqual(['wolf']);
  });
});
