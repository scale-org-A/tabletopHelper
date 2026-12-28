import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockEncounter, makeMockParticipant } from '../../test/mocks/handlers';
import type { MonsterActionResponse, MonsterActionTemplate } from '../../types/combat';
import type { BattleMapCanvasProps } from '../map/BattleMapCanvas';
import { EncounterProvider } from '../../context/EncounterContext';
import InlineMonsterActions from './InlineMonsterActions';

// Konva needs a real canvas, so the map is its tokens as buttons, and the template's origin
vi.mock('../map/BattleMapCanvas', () => ({
  default: (props: BattleMapCanvasProps) => (
    <div data-testid="pick-map">
      {props.map.tokens.map(token => (
        <button key={token.participantId} type="button" data-mark={props.overlay?.marks?.[token.participantId] ?? ''}
          onClick={() => props.onTokenTap?.(token.participantId)}>
          tap {token.participantId}
        </button>
      ))}
      {props.overlay?.template && (
        <div data-testid="template" data-origin={`${props.overlay.template.origin.x},${props.overlay.template.origin.y}`} />
      )}
    </div>
  ),
}));

const dragon = makeMockParticipant('part-dragon', 'Young Red Dragon', 'MONSTER', { allegiance: 'monsters' });
const gimli = makeMockParticipant('part-gimli', 'Gimli', 'PLAYER', { allegiance: 'party', creatureType: 'humanoid' });
const pony = makeMockParticipant('part-pony', 'Pony', 'PLAYER', { allegiance: 'party', creatureType: 'beast' });
const legolas = makeMockParticipant('part-legolas', 'Legolas', 'PLAYER', { allegiance: 'party', creatureType: 'humanoid' });
const participants = [dragon, gimli, pony, legolas];

const TEMPLATES: MonsterActionTemplate = {
  actions: [
    {
      name: 'Fire Breath', deliveryMethod: 'SAVE', saveDC: 17, saveAbility: 'dex', automatable: true,
      effects: [{ effectType: 'DAMAGE', damageDice: '16d6', damageType: 'fire' }],
      targeting: {
        rangeType: 'SELF', targetTypes: [], noEffectOn: [], affectsOnly: [],
        area: { shape: 'CONE', sizeFeet: 30, origin: 'SELF' },
      },
    },
    {
      // Its stat block names the creatures it affects, as the server takes a monster's target types
      name: 'Charming Gaze', deliveryMethod: 'SAVE', saveDC: 13, saveAbility: 'wis', automatable: true,
      effects: [{ effectType: 'CONDITION', condition: 'charmed' }],
      targeting: {
        rangeType: 'SELF', targetTypes: ['humanoid'], noEffectOn: [], affectsOnly: [],
        area: { shape: 'CONE', sizeFeet: 30, origin: 'SELF' },
      },
    },
    {
      name: 'Bite', deliveryMethod: 'ATTACK_ROLL', attackBonus: 10, attackType: 'MELEE', automatable: true,
      effects: [{ effectType: 'DAMAGE', damageDice: '2d10+6', damageType: 'piercing' }],
      targeting: { rangeType: 'REACH', reachFeet: 10, targetTypes: [], noEffectOn: [], affectsOnly: [] },
    },
    {
      name: 'Shortbow', deliveryMethod: 'ATTACK_ROLL', attackBonus: 4, attackType: 'RANGED', automatable: true,
      effects: [{ effectType: 'DAMAGE', damageDice: '1d6+2', damageType: 'piercing' }],
      targeting: { rangeType: 'DISTANCE', rangeFeet: 80, longRangeFeet: 320, targetTypes: [], noEffectOn: [], affectsOnly: [] },
    },
  ],
};

const TOKENS: [string, number, number][] = [['part-dragon', 0, 2], ['part-gimli', 2, 2], ['part-pony', 3, 2], ['part-legolas', 2, 8]];

function renderOnMap(view: 'dm' | 'player' = 'dm', tokens = TOKENS) {
  const requests: unknown[] = [];
  server.use(
    http.get('/api/encounters/:id/participants/:participantId/actions', () => HttpResponse.json(TEMPLATES)),
    http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants }))),
    http.get('/api/encounters/:id/map', () => HttpResponse.json({
      encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 30, heightCells: 10, diagonalRule: 'EVERY_FIVE',
      coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1,
      tokens: tokens
        .map(([participantId, x, y]) => ({ participantId, x, y, size: 'MEDIUM', version: 1 })),
    })),
    http.post('/api/encounters/:id/combat/monster-action', async ({ request }) => {
      requests.push(await request.json());
      return HttpResponse.json({
        resolved: true, description: 'Young Red Dragon uses Fire Breath.', totalDamage: 0, totalHealing: 0,
        targetResults: [], requiresManualResolution: false, conditionsInflicted: [], legendaryResistanceAvailable: false,
        legendaryResistanceRemaining: 0, encounterState: makeMockEncounter({ participants }),
      } satisfies MonsterActionResponse);
    }),
  );
  render(
    <EncounterProvider encounterId="enc-001" view={view} withMap>
      <InlineMonsterActions participant={dragon} participants={participants} isLairTurn={false} inLair={false} />
    </EncounterProvider>,
  );
  return { requests, user: userEvent.setup() };
}

describe('InlineMonsterActions aiming an area (D246, phase 4)', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it("opens the map with the breath's cone pointed at the nearest creature, and sends where it was aimed", async () => {
    const { requests, user } = renderOnMap();

    await user.click(await screen.findByRole('button', { name: /Fire Breath/ }));

    // The cone starts at the dragon's top right corner (DMG p.251: an intersection), aimed through Gimli at the pony
    // behind him
    expect(await screen.findByTestId('template')).toHaveAttribute('data-origin', '5,10');
    await waitFor(() => expect(screen.getByRole('button', { name: 'Execute Fire Breath (2 targets)' })).toBeEnabled());
    expect(screen.getByRole('button', { name: 'tap part-legolas' })).toHaveAttribute('data-mark', 'ineligible');

    await user.click(screen.getByRole('button', { name: 'Execute Fire Breath (2 targets)' }));

    await waitFor(() => expect(requests).toHaveLength(1));
    expect(requests[0]).toMatchObject({
      actionName: 'Fire Breath', targetParticipantIds: ['part-gimli', 'part-pony'],
      area: { x: 5, y: 10, direction: 20 },
    });
  });

  it('lets the DM leave out one the breath covers, and add one outside it', async () => {
    const { user } = renderOnMap();
    await user.click(await screen.findByRole('button', { name: /Fire Breath/ }));
    await screen.findByTestId('template');

    await user.click(await screen.findByRole('button', { name: 'tap part-pony' }));
    await user.click(screen.getByRole('button', { name: 'tap part-legolas' }));

    expect(screen.getByRole('button', { name: 'Execute Fire Breath (2 targets)' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'tap part-legolas' })).toHaveAttribute('data-mark', 'override');
    expect(screen.getByRole('button', { name: 'tap part-pony' })).toHaveAttribute('data-mark', '');
  });

  it("takes a monster's target types as those its area affects, leaving the rest in it unaffected", async () => {
    const { user } = renderOnMap();
    await user.click(await screen.findByRole('button', { name: /Charming Gaze/ }));
    await screen.findByTestId('template');

    await waitFor(() => expect(screen.getByRole('button', { name: 'Execute Charming Gaze (1 target)' })).toBeEnabled());
    expect(screen.getByRole('button', { name: 'tap part-pony' })).toHaveAttribute('data-mark', 'ineligible');
    expect(screen.getByRole('button', { name: /^Pony/ })).toHaveAttribute('title', 'Unaffected (only humanoid)');
  });

  it("drops the area's targets when the DM switches to another action (review 25 M4)", async () => {
    const { requests, user } = renderOnMap();
    await user.click(await screen.findByRole('button', { name: /Fire Breath/ }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Execute Fire Breath (2 targets)' })).toBeEnabled());

    await user.click(screen.getByRole('button', { name: /^Bite/ }));

    expect(screen.getByRole('button', { name: 'Execute Bite' })).toBeDisabled();
    expect(screen.getByText('Choose a target first.')).toBeInTheDocument();
    expect(requests).toHaveLength(0);
  });
});

describe("InlineMonsterActions' ranged attack notes on the Battle Map (review 25 browser L12)", () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it('says a ranged attack made next to a hostile creature has disadvantage, as the server applies it', async () => {
    const { user } = renderOnMap('dm', [['part-dragon', 0, 2], ['part-gimli', 1, 2], ['part-pony', 3, 2], ['part-legolas', 2, 8]]);
    await user.click(await screen.findByRole('button', { name: /^Shortbow/ }));
    await user.click(screen.getByRole('button', { name: /^Pony/ }));

    expect(await screen.findByText(/Gimli is within 5 ft of Young Red Dragon: its ranged attack\s+on Pony has disadvantage/))
      .toBeInTheDocument();
  });

  it('gives a melee attack no such note', async () => {
    const { user } = renderOnMap('dm', [['part-dragon', 0, 2], ['part-gimli', 1, 2], ['part-pony', 3, 2], ['part-legolas', 2, 8]]);
    await user.click(await screen.findByRole('button', { name: /^Bite/ }));
    await user.click(screen.getByRole('button', { name: /^Gimli/ }));

    await screen.findByRole('button', { name: 'Execute Bite (1 target)' });
    expect(screen.queryByText(/within 5 ft of Young Red Dragon/)).not.toBeInTheDocument();
  });
});
