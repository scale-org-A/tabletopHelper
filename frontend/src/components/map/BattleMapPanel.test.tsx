import { describe, it, expect, beforeEach, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { render, setupAuthToken } from '../../test/test-utils';
import { server } from '../../test/mocks/server';
import { makeMockEncounter, makeMockMonster, makeMockParticipant } from '../../test/mocks/handlers';
import { MockStompClient } from '../../test/mocks/stomp';
import { EncounterProvider } from '../../context/EncounterContext';
import type { Encounter, EncounterView } from '../../types/encounter';
import type { BattleMap, MapToken } from '../../types/map';
import type { BattleMapCanvasProps } from './BattleMapCanvas';
import BattleMapPanel from './BattleMapPanel';

// Konva needs a real canvas, so the map is a list of its tokens with buttons for what the canvas reports
vi.mock('./BattleMapCanvas', () => ({
  default: (props: BattleMapCanvasProps) => (
    <div data-testid="canvas">
      {props.map.tokens.map(token => (
        <div key={token.participantId} data-testid={`token-${token.participantId}`}
          data-movable={props.canMove(token.participantId)} data-drag={JSON.stringify(props.drags[token.participantId] ?? null)}>
          {token.participantId} at {token.x},{token.y}
          <button onClick={() => props.onMove(token.participantId, { x: 5, y: 6 }, token.size)}>move {token.participantId}</button>
          <button onClick={() => props.onDragPreview(token.participantId, { x: 2.5, y: 3.5 })}>drag {token.participantId}</button>
        </div>
      ))}
      <button onClick={() => props.armedParticipantId && props.onPlace(props.armedParticipantId, { x: 1, y: 2 })}>tap a cell</button>
      <button onClick={() => props.armedParticipantId && props.onPlace(props.armedParticipantId, { x: 1, y: -1 })}>tap above the grid</button>
      <button onClick={props.onMoveRefused}>drop off the grid</button>
    </div>
  ),
}));

const fighter = makeMockParticipant('part-me', 'Bexa Quill', 'PLAYER', { controlledByUserId: 'user-001' });
const ally = makeMockParticipant('part-ally', 'Gimli', 'PLAYER', { controlledByUserId: 'user-002' });
const goblin = makeMockParticipant('part-goblin', 'Goblin', 'MONSTER');
const lurker = makeMockParticipant('part-lurker', 'Lurker', 'MONSTER', { isVisibleToPlayers: false });

const token = (participantId: string, x: number, version = 1): MapToken => ({ participantId, x, y: 0, size: 'MEDIUM', version });

function battleMap(tokens: MapToken[] = [], version = 1): BattleMap {
  return {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 20, heightCells: 15, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, version, tokens,
  };
}

function serve(encounter: Encounter, map: BattleMap | null) {
  server.use(
    http.get('/api/encounters/:id', () => HttpResponse.json(encounter)),
    http.get('/api/encounters/:id/map', () => (map ? HttpResponse.json(map) : new HttpResponse(null, { status: 204 }))),
  );
}

async function renderPanel(view: EncounterView, encounter: Encounter, map: BattleMap | null) {
  serve(encounter, map);
  const rendered = render(
    <EncounterProvider encounterId="enc-001" view={view} withMap>
      <BattleMapPanel />
    </EncounterProvider>,
  );
  await waitFor(() => expect(MockStompClient.latest().connected).toBe(true));
  return rendered;
}

describe('BattleMapPanel (D246)', () => {
  beforeEach(() => {
    setupAuthToken();
  });

  it('subscribes to the map topic of its view', async () => {
    await renderPanel('player', makeMockEncounter({ participants: [fighter] }), null);
    expect(MockStompClient.latest().isSubscribed('/topic/encounter/enc-001/map')).toBe(true);
    expect(MockStompClient.latest().isSubscribed('/topic/encounter/enc-001/dm-map')).toBe(false);
  });

  it('lets the DM open a map, sending the settings chosen', async () => {
    let sent: unknown;
    server.use(http.put('/api/encounters/:id/map', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json(battleMap());
    }));
    await renderPanel('dm', makeMockEncounter({ participants: [fighter, goblin] }), null);
    expect(MockStompClient.latest().isSubscribed('/topic/encounter/enc-001/dm-map')).toBe(true);

    await userEvent.click(await screen.findByRole('button', { name: 'Open a battle map' }));
    await userEvent.selectOptions(screen.getByLabelText('Grid'), 'HEX_FLAT');
    await userEvent.clear(screen.getByLabelText('Columns'));
    await userEvent.type(screen.getByLabelText('Columns'), '12');
    // A hex grid has no Diagonal Rule
    expect(screen.queryByLabelText('Diagonals')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Open the map' }));

    expect(await screen.findByTestId('canvas')).toBeInTheDocument();
    expect(sent).toMatchObject({ gridType: 'HEX_FLAT', widthCells: 12, heightCells: 15, cellSizePx: 70, backgroundImageId: null });
  });

  it("tells a player when the DM hasn't opened a map", async () => {
    await renderPanel('player', makeMockEncounter({ participants: [fighter] }), null);
    expect(await screen.findByText("The DM hasn't opened a battle map for this encounter.")).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Open a battle map' })).not.toBeInTheDocument();
  });

  it('places a creature from the side panel and takes another off the map', async () => {
    const placed: unknown[] = [];
    let removed = '';
    server.use(
      http.put('/api/encounters/:id/map/tokens/:participantId', async ({ request, params }) => {
        const body = await request.json() as { x: number; y: number };
        placed.push({ participantId: params.participantId, ...body });
        return HttpResponse.json({ ...token(String(params.participantId), body.x, 2), y: body.y });
      }),
      http.delete('/api/encounters/:id/map/tokens/:participantId', ({ params }) => {
        removed = String(params.participantId);
        return new HttpResponse(null, { status: 204 });
      }),
    );
    await renderPanel('dm', makeMockEncounter({ participants: [fighter, goblin, lurker] }), battleMap([token('part-goblin', 3)]));

    const panel = await screen.findByRole('complementary', { name: 'Map tokens' });
    // The hidden Lurker is listed for the DM, marked as hidden
    expect(within(panel).getByRole('button', { name: /Lurker/ })).toHaveTextContent('hidden');
    await userEvent.click(within(panel).getByRole('button', { name: /Bexa Quill/ }));
    expect(screen.getByText('Tap a square on the map to place them.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'tap a cell' }));

    expect(await screen.findByTestId('token-part-me')).toHaveTextContent('part-me at 1,2');
    expect(placed).toEqual([expect.objectContaining({ participantId: 'part-me', x: 1, y: 2, moveId: expect.any(String) })]);

    await userEvent.click(within(panel).getByRole('button', { name: 'Take Goblin off the map' }));
    await waitFor(() => expect(removed).toBe('part-goblin'));
  });

  it('adds monsters from the bestiary mid-fight, hidden from players when asked', async () => {
    let sent: unknown;
    server.use(http.post('/api/encounters/:id/participants', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json(makeMockEncounter());
    }));
    await renderPanel('dm', makeMockEncounter({ participants: [fighter] }), battleMap());

    await userEvent.type(await screen.findByLabelText('Search the bestiary'), 'owl');
    await userEvent.click(screen.getByLabelText('Hidden from players'));
    await userEvent.clear(screen.getByLabelText('How many'));
    await userEvent.type(screen.getByLabelText('How many'), '2');
    await userEvent.click(await screen.findByRole('button', { name: 'Add Owlbear (CR 3, MM)' }));

    await waitFor(() => expect(sent).toEqual({
      participantType: 'MONSTER', monsterId: 'mon-002', displayName: 'Owlbear', quantity: 2, hidden: true,
    }));
  });

  it('tells apart bestiary results of the same name by their CR and source', async () => {
    let sent: unknown;
    server.use(
      http.get('/api/monsters/search', () => HttpResponse.json([
        { ...makeMockMonster('mon-dev-vgm', 'Hobgoblin Devastator', 'Humanoid', '4', 45, 13), source: 'VGM' },
        { ...makeMockMonster('mon-dev-mpmm', 'Hobgoblin Devastator', 'Fey', '4', 39, 13), source: 'MPMM' },
        makeMockMonster('mon-001', 'Goblin', 'Humanoid', '1/4', 7, 15),
      ])),
      http.post('/api/encounters/:id/participants', async ({ request }) => {
        sent = await request.json();
        return HttpResponse.json(makeMockEncounter());
      }),
    );
    await renderPanel('dm', makeMockEncounter({ participants: [fighter] }), battleMap());

    await userEvent.type(await screen.findByLabelText('Search the bestiary'), 'gob');
    const results = await screen.findByRole('list', { name: 'Bestiary results' });
    const vgm = await within(results).findByRole('button', { name: 'Add Hobgoblin Devastator (CR 4, VGM)' });
    expect(vgm).toHaveTextContent('Add Hobgoblin Devastator · CR 4 · VGM');
    expect(within(results).getByRole('button', { name: 'Add Goblin (CR 1/4, MM)' })).toHaveTextContent('Add Goblin · CR 1/4 · MM');

    await userEvent.click(within(results).getByRole('button', { name: 'Add Hobgoblin Devastator (CR 4, MPMM)' }));
    await waitFor(() => expect(sent).toMatchObject({ monsterId: 'mon-dev-mpmm', displayName: 'Hobgoblin Devastator' }));
  });

  it('asks the DM to resume a paused encounter before adding monsters', async () => {
    await renderPanel('dm', makeMockEncounter({ status: 'PAUSED', participants: [fighter] }), battleMap());
    expect(await screen.findByText('Resume the encounter to add monsters.')).toBeInTheDocument();
    expect(screen.queryByLabelText('Search the bestiary')).not.toBeInTheDocument();
  });

  it('lets a player place and move only their own creatures', async () => {
    const moves: unknown[] = [];
    server.use(http.put('/api/encounters/:id/map/tokens/:participantId', async ({ request, params }) => {
      const body = await request.json() as { x: number; y: number; moveId: string };
      moves.push(body);
      return HttpResponse.json({ ...token(String(params.participantId), body.x, 5), y: body.y });
    }));
    await renderPanel('player', makeMockEncounter({ participants: [fighter, ally, goblin] }), battleMap([token('part-ally', 4), token('part-goblin', 3)]));

    // Only the player's own unplaced creature can be placed
    const place = await screen.findByRole('button', { name: 'Place Bexa Quill' });
    expect(screen.queryByRole('button', { name: 'Place Gimli' })).not.toBeInTheDocument();
    expect(screen.getByTestId('token-part-ally')).toHaveAttribute('data-movable', 'false');
    expect(screen.getByTestId('token-part-goblin')).toHaveAttribute('data-movable', 'false');

    await userEvent.click(place);
    await userEvent.click(screen.getByRole('button', { name: 'tap a cell' }));
    expect(await screen.findByTestId('token-part-me')).toHaveAttribute('data-movable', 'true');
    expect(screen.queryByRole('button', { name: 'Place Bexa Quill' })).not.toBeInTheDocument();

    // A move shows at once and sends its own ID, which its echo carries back
    await userEvent.click(screen.getByRole('button', { name: 'move part-me' }));
    expect(screen.getByTestId('token-part-me')).toHaveTextContent('part-me at 5,6');
    await waitFor(() => expect(moves).toHaveLength(2));
    expect(moves[1]).toMatchObject({ x: 5, y: 6, moveId: expect.any(String) });
  });

  it("puts a refused move back as the server has it, and says why", async () => {
    let loads = 0;
    server.use(
      http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants: [fighter] }))),
      http.get('/api/encounters/:id/map', () => {
        loads++;
        return HttpResponse.json(battleMap([token('part-me', 1)]));
      }),
      http.put('/api/encounters/:id/map/tokens/:participantId', () =>
        HttpResponse.json({ error: "The token doesn't fit on the map there" }, { status: 400 })),
    );
    render(
      <EncounterProvider encounterId="enc-001" view="player" withMap>
        <BattleMapPanel />
      </EncounterProvider>,
    );
    await userEvent.click(await screen.findByRole('button', { name: 'move part-me' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("The token doesn't fit on the map there");
    await waitFor(() => expect(screen.getByTestId('token-part-me')).toHaveTextContent('part-me at 1,0'));
    expect(loads).toBeGreaterThanOrEqual(2);
  });

  it('follows moves and drags others make, and sends its own drags to the server', async () => {
    await renderPanel('player', makeMockEncounter({ participants: [fighter, ally] }), battleMap([token('part-me', 1), token('part-ally', 4)]));
    await screen.findByTestId('token-part-ally');
    const client = MockStompClient.latest();

    act(() => client.emit('/topic/encounter/enc-001/map', { type: 'DRAG', participantId: 'part-ally', x: 4.5, y: 0.5 }));
    expect(screen.getByTestId('token-part-ally')).toHaveAttribute('data-drag', JSON.stringify({ x: 4.5, y: 0.5 }));
    act(() => client.emit('/topic/encounter/enc-001/map', { type: 'TOKEN', token: token('part-ally', 7, 2) }));
    expect(screen.getByTestId('token-part-ally')).toHaveTextContent('part-ally at 7,0');
    expect(screen.getByTestId('token-part-ally')).toHaveAttribute('data-drag', 'null');

    await userEvent.click(screen.getByRole('button', { name: 'drag part-me' }));
    expect(client.published.at(-1)).toMatchObject({ destination: '/app/encounter/enc-001/map/drag' });
    expect(JSON.parse(client.published.at(-1)!.body)).toEqual({ participantId: 'part-me', x: 2.5, y: 3.5 });
  });

  it("shows a Completed encounter's map read only", async () => {
    await renderPanel('dm', makeMockEncounter({ status: 'COMPLETED', participants: [fighter, goblin] }), battleMap([token('part-goblin', 3)]));
    expect(await screen.findByText("The encounter is over; its map can't be changed.")).toBeInTheDocument();
    expect(screen.getByTestId('token-part-goblin')).toHaveAttribute('data-movable', 'false');
    expect(screen.queryByRole('complementary', { name: 'Map tokens' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Map settings' })).not.toBeInTheDocument();
  });

  it('says when the map fails to load and loads it again on Retry', async () => {
    let fail = true;
    server.use(
      http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants: [fighter] }))),
      http.get('/api/encounters/:id/map', () => (fail
        ? HttpResponse.json({ error: 'Server error' }, { status: 500 })
        : HttpResponse.json(battleMap([token('part-me', 3)])))),
    );
    render(
      <EncounterProvider encounterId="enc-001" view="player" withMap>
        <BattleMapPanel />
      </EncounterProvider>,
    );

    expect(await screen.findByRole('alert')).toHaveTextContent('The map could not be loaded.');
    fail = false;
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByTestId('token-part-me')).toHaveTextContent('part-me at 3,0');
  });

  it('keeps a creature chosen after a refused placement, so the next tap can place it', async () => {
    let refuse = true;
    server.use(http.put('/api/encounters/:id/map/tokens/:participantId', async ({ request, params }) => {
      const body = await request.json() as { x: number; y: number };
      return refuse
        ? HttpResponse.json({ error: "The token doesn't fit on the map there" }, { status: 400 })
        : HttpResponse.json({ ...token(String(params.participantId), body.x), y: body.y });
    }));
    await renderPanel('player', makeMockEncounter({ participants: [fighter] }), battleMap());

    await userEvent.click(await screen.findByRole('button', { name: 'Place Bexa Quill' }));
    // A tap outside the grid isn't sent
    await userEvent.click(screen.getByRole('button', { name: 'tap above the grid' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Tap a square on the map to place them');
    await userEvent.click(screen.getByRole('button', { name: 'tap a cell' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("The token doesn't fit on the map there");
    expect(screen.getByRole('button', { name: 'Place Bexa Quill' })).toHaveAttribute('aria-pressed', 'true');

    refuse = false;
    await userEvent.click(screen.getByRole('button', { name: 'tap a cell' }));
    expect(await screen.findByTestId('token-part-me')).toHaveTextContent('part-me at 1,2');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it("says why a dragged token went back when it doesn't fit", async () => {
    await renderPanel('player', makeMockEncounter({ participants: [fighter] }), battleMap([token('part-me', 1)]));
    await userEvent.click(await screen.findByRole('button', { name: 'drop off the grid' }));
    expect(screen.getByRole('alert')).toHaveTextContent("The token doesn't fit on the map there");
  });

  it('loads the map again after a reconnect, catching up on moves made while the socket was down', async () => {
    let served = battleMap([token('part-me', 1)]);
    server.use(
      http.get('/api/encounters/:id', () => HttpResponse.json(makeMockEncounter({ participants: [fighter] }))),
      http.get('/api/encounters/:id/map', () => HttpResponse.json(served)),
    );
    render(
      <EncounterProvider encounterId="enc-001" view="player" withMap>
        <BattleMapPanel />
      </EncounterProvider>,
    );
    expect(await screen.findByTestId('token-part-me')).toHaveTextContent('part-me at 1,0');

    const client = MockStompClient.latest();
    act(() => client.goDown());
    served = battleMap([token('part-me', 8)]);
    await act(() => client.reconnectNow());

    await waitFor(() => expect(screen.getByTestId('token-part-me')).toHaveTextContent('part-me at 8,0'));
  });
});
