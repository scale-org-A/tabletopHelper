import { lazy, Suspense, useCallback, useMemo, useState } from 'react';
import { mapApi } from '../../api/mapApi';
import { apiErrorMessage } from '../../api/errors';
import { useLiveEncounter } from '../../context/liveEncounter';
import { useAuth } from '../../hooks/useAuth';
import { useMapSnapshot } from '../../map/mapStore';
import { mapBoard } from '../../map/targetEligibility';
import { lastingAreaViews } from '../../map/lastingAreas';
import type { MapOverlay } from './BattleMapCanvas';
import type { Cell, Point } from '../../map/grid';
import type { CreatureSize } from '../../types/map';
import Button from '../ui/Button';
import Spinner from '../ui/Spinner';
import MapSetupForm from './MapSetupForm';
import MapSidePanel from './MapSidePanel';

// Konva is only fetched by a page that shows a map
const BattleMapCanvas = lazy(() => import('./BattleMapCanvas'));

/**
 * The encounter's Battle Map on a session page (D246). The DM opens it, changes its settings, and places, moves and
 * removes any token from the side panel; a player places and moves their own. Moves show at once and the server's
 * answer settles them; a refused move puts the map back as the server has it. A Completed encounter's map is read
 * only.
 */
export default function BattleMapPanel() {
  const { encounter, encounterId, view, mapStore, sendMessage, mapError, reloadMap } = useLiveEncounter();
  const { user } = useAuth();
  const { map, loaded, drags } = useMapSnapshot(mapStore);
  // Fetched and decoded once for every map on the page (review 25 M5)
  const backgroundUrl = map?.background?.url ?? null;
  const [editing, setEditing] = useState(false);
  const [armedId, setArmedId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const isDm = view === 'dm';
  const readOnly = encounter?.status === 'COMPLETED';
  const cellWord = map?.gridType === 'SQUARE' || !map ? 'square' : 'hex';
  // A player moves the creatures they control (D246); the DM moves every token
  const participants = encounter?.participants;
  // The lasting areas of Spell Effects, worked out once per map or encounter change (D246, phase 5)
  const overlay = useMemo<MapOverlay | null>(() => {
    const areas = lastingAreaViews(mapBoard(map), participants ?? []);
    return areas.length > 0 ? { areas } : null;
  }, [map, participants]);
  const ownIds = useMemo(
    () => new Set((participants ?? []).filter(p => p.controlledByUserId === user?.userId).map(p => p.id)),
    [participants, user?.userId],
  );

  // A refused change leaves the map as this client drew it, so the page shows why and loads the server's copy
  const showRefusal = useCallback((err: unknown) => {
    setError(apiErrorMessage(err));
    reloadMap();
  }, [reloadMap]);

  const canMove = useCallback(
    (participantId: string) => !readOnly && (isDm || ownIds.has(participantId)),
    [readOnly, isDm, ownIds],
  );

  const onMove = useCallback((participantId: string, cell: Cell, size: CreatureSize) => {
    const held = mapStore.getSnapshot().map?.tokens.find(t => t.participantId === participantId);
    if (held && held.x === cell.x && held.y === cell.y) return;
    const moveId = crypto.randomUUID();
    mapStore.moveLocally({ participantId, x: cell.x, y: cell.y, size, quarter: held?.quarter }, moveId);
    setError(null);
    mapApi.placeToken(encounterId, participantId, { x: cell.x, y: cell.y, moveId })
      .then(({ data }) => mapStore.confirm(data, moveId), (err: unknown) => {
        mapStore.release(participantId, moveId);
        showRefusal(err);
      });
  }, [encounterId, mapStore, showRefusal]);

  const onMoveRefused = useCallback(() => {
    setError(`The token doesn't fit on the map there`);
  }, []);

  // The creature stays chosen until it is placed, so a refused tap can be tried again at once
  const onPlace = useCallback((participantId: string, cell: Cell) => {
    const current = mapStore.getSnapshot().map;
    if (current && (cell.x < 0 || cell.y < 0 || cell.x >= current.widthCells || cell.y >= current.heightCells)) {
      setError(`Tap a ${cellWord} on the map to place them`);
      return;
    }
    setError(null);
    const moveId = crypto.randomUUID();
    mapStore.expectPlacement(participantId, moveId);
    mapApi.placeToken(encounterId, participantId, { x: cell.x, y: cell.y, moveId }).then(({ data }) => {
      mapStore.confirm(data, moveId);
      setArmedId(armed => (armed === participantId ? null : armed));
    }, (err: unknown) => {
      mapStore.release(participantId, moveId);
      setError(apiErrorMessage(err));
    });
  }, [encounterId, mapStore, cellWord]);

  const onDragPreview = useCallback((participantId: string, position: Point) => {
    sendMessage(`/app/encounter/${encounterId}/map/drag`, { participantId, x: position.x, y: position.y });
  }, [encounterId, sendMessage]);

  const onDragStateChange = useCallback(
    (participantId: string, dragging: boolean) => mapStore.setDragging(participantId, dragging),
    [mapStore],
  );

  const onRemove = (participantId: string) => {
    setError(null);
    mapApi.removeToken(encounterId, participantId).catch(showRefusal);
  };

  if (!encounter) return null;
  if (!loaded) {
    if (mapError) {
      return (
        <div className="flex flex-wrap items-center gap-3 py-2">
          <p role="alert" className="font-body text-[15px] font-semibold text-debuff">{mapError}</p>
          <Button variant="secondary" onClick={reloadMap}>Retry</Button>
        </div>
      );
    }
    return <div className="py-6"><Spinner label="Loading the map" /></div>;
  }

  if (!map && !isDm) {
    return <p className="font-body text-[15px] text-muted py-2">The DM hasn't opened a battle map for this encounter.</p>;
  }
  if (!map && readOnly) {
    return <p className="font-body text-[15px] text-muted py-2">This encounter had no battle map.</p>;
  }
  if (editing && !readOnly) {
    return (
      <MapSetupForm encounterId={encounterId} campaignId={encounter.campaignId} current={map}
        onSaved={saved => { mapStore.apply({ type: 'MAP', map: saved }); setEditing(false); }}
        onCancel={() => setEditing(false)}
        nameOf={id => encounter.participants.find(p => p.id === id)?.displayName} />
    );
  }
  if (!map) {
    return <Button variant="secondary" onClick={() => setEditing(true)}>Open a battle map</Button>;
  }

  const ownUnplaced = isDm || readOnly ? [] : encounter.participants
    .filter(p => ownIds.has(p.id) && !map.tokens.some(t => t.participantId === p.id));

  return (
    <div className={isDm && !readOnly ? 'grid gap-4 lg:grid-cols-[minmax(0,1fr)_18rem]' : ''}>
      <div className="space-y-2">
        <div className="h-[50vh] sm:h-[60vh] min-h-[320px] border border-rule">
          <Suspense fallback={<div className="py-6"><Spinner label="Loading the map" /></div>}>
            <BattleMapCanvas map={map} drags={drags} participants={encounter.participants} backgroundUrl={backgroundUrl}
              canMove={canMove} onMove={onMove} onMoveRefused={onMoveRefused} onDragPreview={onDragPreview}
              onDragStateChange={onDragStateChange} armedParticipantId={readOnly ? null : armedId} onPlace={onPlace}
              overlay={overlay} />
          </Suspense>
        </div>
        {/* Below the map, so the map doesn't move under a finger when they come and go */}
        {error && <p role="alert" className="font-body text-[15px] font-semibold text-debuff">{error}</p>}
        {readOnly && <p className="font-body text-[14px] text-muted">The encounter is over; its map can't be changed.</p>}
        {ownUnplaced.length > 0 && (
          <div className="flex flex-wrap items-center gap-2">
            {ownUnplaced.map(p => (
              <Button key={p.id} variant={armedId === p.id ? 'primary' : 'secondary'} aria-pressed={armedId === p.id}
                onClick={() => setArmedId(armedId === p.id ? null : p.id)}>
                Place {p.displayName}
              </Button>
            ))}
            {armedId && <span role="status" className="font-body text-[14px] text-muted">Tap a {cellWord} on the map.</span>}
          </div>
        )}
      </div>
      {isDm && !readOnly && (
        <div className="space-y-3">
          <Button variant="secondary" onClick={() => setEditing(true)}>Map settings</Button>
          <MapSidePanel encounter={encounter} tokens={map.tokens} armedId={armedId} onArm={setArmedId}
            onRemove={onRemove} cellWord={cellWord} />
        </div>
      )}
    </div>
  );
}
