import { describe, it, expect, beforeEach, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import type { ComponentProps } from 'react';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import {
  makeMockCastSpellResponse, makeMockEncounter, makeMockParticipant, makeMockSpellEffect,
} from '../../test/mocks/handlers';
import type { BattleMapCanvasProps } from '../map/BattleMapCanvas';
import { EncounterProvider } from '../../context/EncounterContext';
import RepeatEffectModal from './RepeatEffectModal';

// Konva needs a real canvas, so the map is a button that drags the template, and the labels of the lasting areas drawn
vi.mock('../map/BattleMapCanvas', () => ({
  default: (props: BattleMapCanvasProps) => (
    <div data-testid="pick-map">
      {props.overlay?.template && (
        <button type="button" onClick={() => props.overlay?.template?.moveTo({ x: 100, y: 50 })}>drag the template</button>
      )}
      {(props.overlay?.areas ?? []).map(area => <span key={area.effectId}>{area.label}</span>)}
    </div>
  ),
}));

const MOONBEAM_AREA = {
  shape: 'CYLINDER' as const, origin: 'POINT' as const, sizeFeet: 5, unaffectedIds: [],
  placement: { x: 50, y: 25, direction: 0 },
};
const moonbeam = makeMockSpellEffect('Moonbeam', {
  directedCost: 'ACTION', directedResolves: false, triggers: ['ENTER', 'START_OF_TURN'], area: MOONBEAM_AREA,
});
const sphere = makeMockSpellEffect('Flaming Sphere', {
  directedCost: 'BONUS_ACTION', directedResolves: true, triggers: ['END_OF_TURN'],
  area: { shape: 'CUBE', origin: 'POINT', sizeFeet: 15, unaffectedIds: [], placement: { x: 10, y: 10, direction: 0 } },
});
const druid = makeMockParticipant('part-druid', 'Mira', 'PLAYER', {
  isCurrentTurn: true, allegiance: 'party', activeEffects: [moonbeam, sphere],
});
const goblin = makeMockParticipant('part-goblin', 'Test Goblin', 'MONSTER', { allegiance: 'monsters' });
const participants = [druid, goblin];

function serveMap() {
  server.use(
    http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants }))),
    http.get('/api/encounters/:id/map', () => HttpResponse.json({
      encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
      coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1,
      tokens: [['part-druid', 0, 0], ['part-goblin', 20, 10]]
        .map(([participantId, x, y]) => ({ participantId, x, y, size: 'MEDIUM', version: 1 })),
    })),
    http.get('/api/reference/spells/targeting', () => HttpResponse.json({
      maxTargets: -1, selfOnly: false, canTargetSelf: false, canTargetAllies: true, canTargetEnemies: true,
      targetType: 'SPECIAL', hasRepeatEffect: true,
    })),
  );
}

function renderModal(props: Partial<ComponentProps<typeof RepeatEffectModal>>) {
  render(
    <EncounterProvider encounterId="enc-001" withMap>
      <RepeatEffectModal caster={druid} participants={participants} effect={moonbeam} onClose={vi.fn()} {...props} />
    </EncounterProvider>,
  );
  return userEvent.setup();
}

describe('RepeatEffectModal moving a lasting area (D246, phase 5)', () => {
  beforeEach(() => {
    setupAuthToken();
    serveMap();
  });

  it("moves Moonbeam's beam with its template and sends the new place, choosing no targets", async () => {
    const requests: unknown[] = [];
    server.use(http.post('/api/encounters/:id/combat/repeat-spell-effect', async ({ request }) => {
      requests.push(await request.json());
      return HttpResponse.json(makeMockCastSpellResponse({ spellName: 'Moonbeam', resultSummary: 'Mira moves Moonbeam.' }));
    }));
    const user = renderModal({});

    // The other lasting areas are drawn round it; its own is the template
    expect(await screen.findByText('Flaming Sphere (Mira)')).toBeInTheDocument();
    expect(screen.queryByText('Moonbeam (Mira)')).not.toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'drag the template' }));
    await user.click(screen.getByRole('button', { name: 'Move Moonbeam' }));

    expect(await screen.findByText('Mira moves Moonbeam.')).toBeInTheDocument();
    expect(requests).toEqual([{ targetIds: [], effectId: moonbeam.id, area: { x: 100, y: 50, direction: 0 } }]);
  });

  it('offers the map for an effect whose use resolves, and leaves the area where it is unless asked', async () => {
    const user = renderModal({ effect: sphere });
    const toggle = await screen.findByRole('button', { name: 'Move Flaming Sphere on the map' });
    expect(toggle).toHaveAttribute('aria-pressed', 'false');
    await user.click(toggle);
    expect(await screen.findByRole('button', { name: 'drag the template' })).toBeInTheDocument();
  });

  it("shows one map at a time: the target list's starts closed, and goes while the area is moved (review 25 M6)",
    async () => {
      const user = renderModal({ effect: sphere });
      expect(await screen.findByRole('button', { name: 'Pick on the map' })).toHaveAttribute('aria-expanded', 'false');
      expect(screen.queryByTestId('pick-map')).not.toBeInTheDocument();

      await user.click(screen.getByRole('button', { name: 'Move Flaming Sphere on the map' }));

      await screen.findByRole('button', { name: 'drag the template' });
      expect(screen.getAllByTestId('pick-map')).toHaveLength(1);
      expect(screen.queryByRole('button', { name: 'Pick on the map' })).not.toBeInTheDocument();
    });

  it("shows no map for the DM's trigger, which sends its prompt and the moves it measured", async () => {
    const requests: unknown[] = [];
    server.use(http.post('/api/encounters/:id/combat/repeat-spell-effect', async ({ request }) => {
      requests.push(await request.json());
      return HttpResponse.json(makeMockCastSpellResponse({ spellName: 'Moonbeam', resultSummary: 'Applied.' }));
    }));
    const spikes = makeMockSpellEffect('Spike Growth', { triggers: ['ENTER'], repeatableTriggers: ['ENTER'] });
    const user = renderModal({
      effect: spikes, trigger: 'ENTER', initialTargets: ['part-goblin'], promptId: 'prompt-1', initialMoves: 3, asDm: true,
    });

    expect(await screen.findByLabelText('5-ft moves (feet moved ÷ 5)')).toHaveValue(3);
    expect(screen.queryByRole('button', { name: 'drag the template' })).not.toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'Continue' }));
    await user.click(await screen.findByRole('button', { name: 'Apply Effect' }));
    await waitFor(() => expect(requests).toHaveLength(1));
    expect(requests[0]).toMatchObject({ targetIds: ['part-goblin'], trigger: 'ENTER', uses: 3, promptId: 'prompt-1' });
  });
});
