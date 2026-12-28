import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockEncounter, makeMockParticipant, makeMockSpellEffect } from '../../test/mocks/handlers';
import type { MonsterActionResponse, MonsterActionTemplate } from '../../types/combat';
import type { EncounterParticipant } from '../../types/encounter';
import { EncounterProvider } from '../../context/EncounterContext';
import InlineMonsterActions from './InlineMonsterActions';

// Konva needs a real canvas; these tests use the chips
vi.mock('../map/BattleMapCanvas', () => ({ default: () => <div data-testid="pick-map" /> }));

// The fighter saved against the dragon's Frightful Presence before, so is immune to it for 24 hours (MM p.98)
const dragon = makeMockParticipant('part-dragon', 'Adult Red Dragon', 'MONSTER', {
  allegiance: 'monsters',
  activeEffects: [makeMockSpellEffect("Adult Red Dragon's Frightful Presence (immunity)", { affectedIds: ['part-fighter'] })],
});
const wizard = makeMockParticipant('part-wizard', 'Wizard', 'PLAYER', { allegiance: 'party' });
const fighter = makeMockParticipant('part-fighter', 'Fighter', 'PLAYER', { allegiance: 'party' });
const rogue = makeMockParticipant('part-rogue', 'Rogue', 'PLAYER', { allegiance: 'party' });
const kobold = makeMockParticipant('part-kobold', 'Kobold', 'MONSTER', { allegiance: 'monsters' });
const scout = makeMockParticipant('part-scout', 'Scout', 'PLAYER', { allegiance: 'party' });
const participants = [dragon, wizard, fighter, rogue, kobold, scout];

const TEMPLATES: MonsterActionTemplate = {
  actions: [{
    name: 'Frightful Presence', deliveryMethod: 'SAVING_THROW', saveDC: 19, saveAbility: 'WIS', automatable: true,
    effects: [{ effectType: 'CONDITION', condition: 'frightened' }],
    targeting: { rangeType: 'DISTANCE', rangeFeet: 120, targetTypes: [], noEffectOn: [], affectsOnly: [] },
    choiceWithinFeet: 120,
  }],
};

// The dragon at the left edge: the wizard 60 ft away, the fighter 10 ft, the rogue 125 ft, the kobold beside it, and the
// scout off the map
const TOKENS: [string, number][] = [['part-dragon', 0], ['part-wizard', 12], ['part-fighter', 2], ['part-rogue', 25],
  ['part-kobold', 1]];

function renderOnMap(tokens: [string, number][] | null, who: EncounterParticipant = dragon) {
  const requests: unknown[] = [];
  server.use(
    http.get('/api/encounters/:id/participants/:participantId/actions', () => HttpResponse.json(TEMPLATES)),
    http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants }))),
    http.get('/api/encounters/:id/map', () => (tokens === null ? new HttpResponse(null, { status: 404 }) : HttpResponse.json({
      encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 10, diagonalRule: 'EVERY_FIVE',
      coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1,
      tokens: tokens.map(([participantId, x]) => ({ participantId, x, y: 0, size: 'MEDIUM', version: 1 })),
    }))),
    http.post('/api/encounters/:id/combat/monster-action', async ({ request }) => {
      requests.push(await request.json());
      return HttpResponse.json({
        resolved: true, description: 'Adult Red Dragon uses Frightful Presence.', totalDamage: 0, totalHealing: 0,
        targetResults: [], requiresManualResolution: false, conditionsInflicted: [], legendaryResistanceAvailable: false,
        legendaryResistanceRemaining: 0, encounterState: makeMockEncounter({ participants }),
      } satisfies MonsterActionResponse);
    }),
  );
  render(
    <EncounterProvider encounterId="enc-001" view="dm" withMap>
      <InlineMonsterActions participant={who} participants={participants} isLairTurn={false} inLair={false} />
    </EncounterProvider>,
  );
  return { requests, user: userEvent.setup() };
}

const chip = (name: RegExp) => screen.getByRole('button', { name });

describe("InlineMonsterActions' \"each creature of its choice\" on the Battle Map (D246, phase 5)", () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it('chooses the hostile creatures within 120 ft first, leaving out the immune, the far, allies and the unplaced', async () => {
    const { requests, user } = renderOnMap(TOKENS);
    await screen.findByRole('button', { name: /Pick on the map/ });
    await user.click(await screen.findByRole('button', { name: /^Frightful Presence/ }));

    expect(screen.getByText(/Chosen from the map: the hostile creatures within 120 ft/)).toBeInTheDocument();
    expect(chip(/^Wizard/)).toHaveAttribute('aria-pressed', 'true');
    expect(chip(/^Fighter/)).toHaveAttribute('aria-pressed', 'false');
    expect(chip(/^Rogue/)).toHaveAttribute('aria-pressed', 'false');
    expect(chip(/^Rogue/)).toHaveTextContent('Out of range (125 ft)');
    expect(chip(/^Kobold/)).toHaveAttribute('aria-pressed', 'false');
    expect(chip(/^Scout/)).toHaveAttribute('aria-pressed', 'false');

    // The DM adds the fighter anyway, as the choice is theirs
    await user.click(chip(/^Fighter/));
    await user.click(screen.getByRole('button', { name: 'Execute Frightful Presence (2 targets)' }));
    await waitFor(() => expect(requests).toHaveLength(1));
    expect(requests[0]).toMatchObject({ targetParticipantIds: ['part-wizard', 'part-fighter'] });
  });

  it('chooses no one by itself with no map, as before', async () => {
    const { user } = renderOnMap(null);
    await user.click(await screen.findByRole('button', { name: /^Frightful Presence/ }));
    expect(chip(/^Wizard/)).toHaveAttribute('aria-pressed', 'false');
    expect(screen.queryByText(/Chosen from the map/)).toBeNull();
  });

  it("chooses no one by itself when the dragon isn't on the map", async () => {
    const { user } = renderOnMap(TOKENS.filter(([id]) => id !== 'part-dragon'));
    await screen.findByRole('button', { name: /Pick on the map/ });
    await user.click(await screen.findByRole('button', { name: /^Frightful Presence/ }));
    expect(chip(/^Wizard/)).toHaveAttribute('aria-pressed', 'false');
    expect(screen.queryByText(/Chosen from the map/)).toBeNull();
  });
});
