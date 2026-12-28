import { describe, it, expect, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import { useState, type ReactNode } from 'react';
import { makeMockParticipant } from '../../../test/mocks/handlers';
import { LiveEncounterContext, type LiveEncounter } from '../../../context/liveEncounter';
import { MapStore } from '../../../map/mapStore';
import type { Targeting } from '../../../types/combat';
import type { EncounterView } from '../../../types/encounter';
import type { BattleMap, MapToken } from '../../../types/map';
import type { SpellTargetingInfo } from '../../../types/reference';
import type { TargetRoleMode } from '../../../utils/targetRoles';
import TargetStep from './TargetStep';

// Konva needs a real canvas; these tests read the list and its notes
vi.mock('../../map/BattleMapCanvas', () => ({ default: () => <div data-testid="pick-map" /> }));

const wizard = makeMockParticipant('wizard', 'Elminster', 'PLAYER', { allegiance: 'party' });
const goblin = makeMockParticipant('goblin', 'Test Goblin', 'MONSTER', { allegiance: 'monsters' });
const orc = makeMockParticipant('orc', 'Orc', 'MONSTER', { allegiance: 'monsters' });
const kobold = makeMockParticipant('kobold', 'Kobold', 'MONSTER', { allegiance: 'monsters' });
const participants = [wizard, goblin, orc, kobold];

const ICE_KNIFE: Targeting = {
  rangeType: 'DISTANCE', rangeFeet: 60, area: { shape: 'SPHERE', origin: 'POINT', sizeFeet: 5 }, targetTypes: [],
  affectsOnly: [], noEffectOn: [],
};
const HAIL: Targeting = { ...ICE_KNIFE, rangeType: 'SELF', rangeFeet: undefined };
const GREEN_FLAME: Targeting = { rangeType: 'DISTANCE', rangeFeet: 5, targetTypes: [], affectsOnly: [], noEffectOn: [] };
const ANY: SpellTargetingInfo = {
  maxTargets: -1, selfOnly: false, canTargetSelf: false, canTargetAllies: true, canTargetEnemies: true,
  targetType: 'MULTI_TARGET', hasRepeatEffect: false,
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

function Harness({ spell, targeting, roles, initial }: {
  spell: string; targeting: Targeting; roles: TargetRoleMode; initial: string[];
}) {
  const [selected, setSelected] = useState<string[]>(initial);
  return (
    <TargetStep spellName={spell} caster={wizard} participants={participants} selectedTargets={selected}
      onToggle={id => setSelected(s => (s.includes(id) ? s.filter(t => t !== id) : [...s, id]))}
      onChangeTargets={setSelected} roles={roles}
      targetingInfo={ANY} targetingLoading={false} onProceed={vi.fn()} targeting={targeting} />
  );
}

function renderStep(view: EncounterView, store: MapStore | null, props: Parameters<typeof Harness>[0]) {
  const live = { view, mapStore: store ?? new MapStore() } as unknown as LiveEncounter;
  const wrap = (children: ReactNode) => <LiveEncounterContext.Provider value={live}>{children}</LiveEncounterContext.Provider>;
  render(wrap(<Harness {...props} />));
}

const note = () => screen.queryByRole('note', { name: 'Reached on the map' });
const row = (name: RegExp) => screen.getByRole('button', { name });

describe('TargetStep bursts on the Battle Map (D246, phase 5)', () => {
  it("names the creatures Ice Knife's burst reaches round its main target, tagging them in the list", () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 10), token('orc', 11), token('kobold', 14)]), {
      spell: 'Ice Knife', targeting: ICE_KNIFE, roles: { kind: 'split', main: 1, pickedWithin: 5 }, initial: ['goblin'],
    });
    expect(note()).toHaveTextContent('On the map, the burst also reaches Orc; pick only creatures off the map.');
    expect(row(/Orc/)).toHaveTextContent('In the burst');
    expect(row(/Kobold/)).not.toHaveTextContent('In the burst');
    expect(row(/Kobold/)).toHaveTextContent('20 ft from the main target (5 ft)');
  });

  it('says the main target is off the map, so the picks stand', () => {
    renderStep('player', storeWith([token('wizard', 0), token('orc', 11)]), {
      spell: 'Ice Knife', targeting: ICE_KNIFE, roles: { kind: 'split', main: 1, pickedWithin: 5 }, initial: ['goblin'],
    });
    expect(note()).toHaveTextContent("The main target isn't on the map, so pick the creatures within 5 ft of it.");
  });

  it('asks for the main target first, before any is chosen (review 25 browser L3)', () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 10), token('orc', 11)]), {
      spell: 'Ice Knife', targeting: ICE_KNIFE, roles: { kind: 'split', main: 1, pickedWithin: 5 }, initial: [],
    });
    expect(note()).toHaveTextContent('Choose the main target; on the map, the creatures within 5 ft of it are found for you.');
  });

  it("says Hail of Thorns' creatures are found when the attack lands, and greys those on the map for a player", () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 10)]), {
      spell: 'Hail of Thorns', targeting: HAIL, roles: { kind: 'split', main: 0, pickedWithin: 5 }, initial: [],
    });
    expect(note()).toHaveTextContent('the creatures within 5 ft of the creature the attack reaches are found when it does');
    expect(row(/Test Goblin/)).toHaveTextContent('Found on the map when it hits');
    expect(row(/Test Goblin/)).toBeDisabled();
    expect(row(/Orc/)).not.toBeDisabled();
  });

  it("keeps Green-Flame Blade's second creature the caster's choice: no burst note", () => {
    renderStep('player', storeWith([token('wizard', 0), token('goblin', 1), token('orc', 2)]), {
      spell: 'Green-Flame Blade', targeting: GREEN_FLAME, roles: { kind: 'split', main: 1, pickedWithin: 5 },
      initial: ['goblin'],
    });
    expect(note()).toBeNull();
    expect(row(/Orc/)).not.toHaveTextContent('In the burst');
  });

  it('shows nothing new with no map', () => {
    renderStep('player', null, {
      spell: 'Ice Knife', targeting: ICE_KNIFE, roles: { kind: 'split', main: 1, pickedWithin: 5 }, initial: ['goblin'],
    });
    expect(note()).toBeNull();
  });
});
