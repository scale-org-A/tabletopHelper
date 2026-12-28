import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockCastSpellResponse, makeMockEncounter, makeMockParticipant } from '../../test/mocks/handlers';
import type { SpellOption } from '../../types/combat';
import type { SpellTargetingInfo } from '../../types/reference';
import type { BattleMapCanvasProps } from '../map/BattleMapCanvas';
import { EncounterProvider } from '../../context/EncounterContext';
import SpellCastModal from './SpellCastModal';

// Konva needs a real canvas, so the map is its tokens as buttons, and a button that drags the template
vi.mock('../map/BattleMapCanvas', () => ({
  default: (props: BattleMapCanvasProps) => (
    <div data-testid="pick-map">
      {props.map.tokens.map(token => (
        <button key={token.participantId} type="button" onClick={() => props.onTokenTap?.(token.participantId)}>
          tap {token.participantId}
        </button>
      ))}
      {props.overlay?.template && (
        <button type="button" onClick={() => props.overlay?.template?.moveTo({ x: 50, y: 25 })}>drag the template</button>
      )}
    </div>
  ),
}));

const wizard = makeMockParticipant('part-wizard', 'Elminster', 'PLAYER', {
  isCurrentTurn: true, allegiance: 'party', spellSlotsCurrent: { 3: { max: 2, used: 0 } },
});
const goblin = makeMockParticipant('part-goblin', 'Test Goblin', 'MONSTER', { allegiance: 'monsters' });
const orc = makeMockParticipant('part-orc', 'Orc', 'MONSTER', { allegiance: 'monsters' });
const participants = [wizard, goblin, orc];

const FIREBALL: SpellOption = {
  name: 'Fireball', level: 3, castingTime: 'ACTION', sources: [{ source: 'SLOT', levels: [3] }],
  targeting: {
    rangeType: 'DISTANCE', rangeFeet: 150, targetTypes: [], affectsOnly: [], noEffectOn: [],
    area: { shape: 'SPHERE', sizeFeet: 20, origin: 'POINT' },
  },
};
const AREA: SpellTargetingInfo = {
  maxTargets: -1, selfOnly: false, canTargetSelf: false, canTargetAllies: false, canTargetEnemies: true,
  targetType: 'AREA', hasRepeatEffect: false,
};

describe('SpellCastModal with an Area Template (D246, phase 4)', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it("casts at the creatures the template covers, sending where it was placed", async () => {
    const requests: unknown[] = [];
    server.use(
      http.get('/api/encounters/:id/combat/spell-options', () => HttpResponse.json([FIREBALL])),
      http.get('/api/reference/spells/targeting', () => HttpResponse.json(AREA)),
      http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants }))),
      http.get('/api/encounters/:id/map', () => HttpResponse.json({
        encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
        coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1,
        tokens: [['part-wizard', 0, 0], ['part-goblin', 10, 5], ['part-orc', 30, 5]]
          .map(([participantId, x, y]) => ({ participantId, x, y, size: 'MEDIUM', version: 1 })),
      })),
      http.post('/api/encounters/:id/combat/cast-spell', async ({ request }) => {
        requests.push(await request.json());
        return HttpResponse.json(makeMockCastSpellResponse({ spellName: 'Fireball', resultSummary: 'Fireball explodes.' }));
      }),
    );
    render(
      <EncounterProvider encounterId="enc-001" withMap>
        <SpellCastModal caster={wizard} participants={participants} onClose={vi.fn()} />
      </EncounterProvider>,
    );
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: /Fireball/ }));
    await user.click(await screen.findByRole('button', { name: /^Level 3/ }));
    await user.click(await screen.findByRole('button', { name: 'drag the template' }));
    await waitFor(() => expect(screen.getByRole('button', { name: /Test Goblin/ })).toHaveAttribute('aria-pressed', 'true'));
    expect(screen.getByRole('button', { name: /Orc/ })).toHaveTextContent('Outside the area');
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    await user.click(await screen.findByRole('button', { name: 'Cast Spell' }));

    expect(await screen.findByText('Fireball explodes.')).toBeInTheDocument();
    expect(requests).toEqual([expect.objectContaining({
      spellName: 'Fireball', targetIds: ['part-goblin'], area: { x: 50, y: 25, direction: 0 },
    })]);
  });
});
