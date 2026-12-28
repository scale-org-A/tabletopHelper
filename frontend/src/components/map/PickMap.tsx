import { lazy, Suspense, useCallback, useEffect, useMemo, useState, type KeyboardEvent } from 'react';
import { useLiveEncounter } from '../../context/liveEncounter';
import { useMapSnapshot } from '../../map/mapStore';
import { mapBoard, type TargetVerdict } from '../../map/targetEligibility';
import { rangeBands } from '../../map/rangeOverlay';
import type { Targeting } from '../../types/combat';
import type { EncounterParticipant } from '../../types/encounter';
import Spinner from '../ui/Spinner';
import type { AreaTargets } from '../../map/useAreaTargets';
import { describeArea } from '../../map/areaTemplate';
import { lastingAreaViews } from '../../map/lastingAreas';
import { toFeet, tokenPlacement, type GridGeometry } from '../../map/grid';
import type { MapBox } from '../../map/canvasLayout';
import type { MapOverlay, TokenMark } from './BattleMapCanvas';

// Konva is only fetched by a page that shows a map
const BattleMapCanvas = lazy(() => import('./BattleMapCanvas'));

const NEVER = () => false;
const NOTHING = () => {};
/** How long a caption must stay the same before a screen reader is told it, so a drag doesn't flood it (review 25). */
const SETTLE_MS = 800;
/** The cells round the part of the map a phone opens fitted to, past the actor's reach. */
const FOCUS_MARGIN_CELLS = 2;

interface Props {
  actorId: string;
  /** The chosen action's reach, shaded from the actor's token. */
  targeting: Targeting | null | undefined;
  participants: EncounterParticipant[];
  verdicts: ReadonlyMap<string, TargetVerdict>;
  selected: readonly string[];
  /** A tapped token; the picker decides whether it is chosen. */
  onTap: (participantId: string) => void;
  /** The area being aimed with its template (D246, phase 4), when the action has one to place. */
  area?: AreaTargets | null;
  /** Whether the area's placement may be anywhere, as the DM's may. */
  isDm?: boolean;
  /**
   * The template moves a lasting area that is already on the map, as Moonbeam's action moves its beam (D246, phase 5),
   * rather than choosing targets with it; that area is drawn only as the template.
   */
  movingEffectId?: string | null;
}

/**
 * The encounter's Battle Map in pick mode (D246), inside a target picker: the chosen action's range shaded from its
 * user's token, the chosen tokens ringed (dashed where the DM overrode a refusal), the ones that can't be picked greyed,
 * and a tap on a token passed to the picker. Tokens can't be moved here. Only it follows the drag previews, so they
 * redraw the map and not the picker round it; its range and marks are worked out once per map or choice.
 */
export default function PickMap({
  actorId, targeting, participants, verdicts, selected, onTap, area, isDm, movingEffectId = null,
}: Props) {
  const { mapStore } = useLiveEncounter();
  const { map, drags } = useMapSnapshot(mapStore);
  // Fetched and decoded once for every map on the page (review 25 M5)
  const backgroundUrl = map?.background?.url ?? null;
  const board = useMemo(() => mapBoard(map), [map]);
  const aiming = area?.active ? area : null;
  // An area on a point shows how far its origin may go; a Self area needs no range shaded
  const range = useMemo(() => (aiming?.spec?.self ? null : rangeBands(board, actorId, targeting)),
    [aiming?.spec?.self, board, actorId, targeting]);
  const template = aiming?.view ?? null;
  // The lasting areas already on the map, so an area is aimed knowing where the others are (D246, phase 5)
  const areas = useMemo(() => lastingAreaViews(board, participants).filter(a => a.effectId !== movingEffectId),
    [board, participants, movingEffectId]);
  const overlay = useMemo<MapOverlay>(() => {
    const marks: Record<string, TokenMark> = {};
    const chosen = new Set(selected);
    for (const [id, verdict] of verdicts) {
      if (id === actorId && !chosen.has(id)) continue;
      if (chosen.has(id)) marks[id] = verdict.eligible ? 'chosen' : 'override';
      else if (!verdict.eligible) marks[id] = 'ineligible';
    }
    return { range, marks, template, areas };
  }, [range, verdicts, selected, actorId, template, areas]);

  // On a phone the map opens on the actor and its reach, not the whole map, so its tokens are big enough to tap
  // (review 25); the reach is the area's range and size, or the action's longest range
  const reachFeet = aiming?.spec ? aiming.spec.sizeFeet + (aiming.spec.self ? 0 : aiming.spec.rangeFeet ?? 0)
    : range ? range.longFeet ?? range.normalFeet : null;
  const actorCell = board?.placed.get(actorId)?.cell ?? null;
  // Worked out again only when the actor moves or the reach changes, so the map isn't fitted again on another's move
  const focusKey = map && actorCell && reachFeet !== null
    ? [map.offsetXPx + (actorCell.x - Math.ceil(reachFeet / 5) - FOCUS_MARGIN_CELLS) * map.cellSizePx,
      map.offsetYPx + (actorCell.y - Math.ceil(reachFeet / 5) - FOCUS_MARGIN_CELLS) * map.cellSizePx,
      (2 * (Math.ceil(reachFeet / 5) + FOCUS_MARGIN_CELLS) + 1) * map.cellSizePx].join(',')
    : null;
  const focus = useMemo<MapBox | null>(() => {
    if (focusKey === null) return null;
    const [x, y, size] = focusKey.split(',').map(Number);
    return { x, y, width: size, height: size };
  }, [focusKey]);
  // A player's tap on a creature the area can't take moves the template there instead, as "tap the goblin to drop the
  // Fireball on it" (review 25); the DM's ticks or unticks it, as anyone's tap does in the area. An area whose cast
  // affects nobody ticks no one, so anyone's tap moves it (D246)
  const tap = useCallback((participantId: string) => {
    const token = map?.tokens.find(t => t.participantId === participantId);
    if (aiming?.view && aiming.view.mode !== 'fixed' && (!isDm || aiming.none) && !aiming.canToggle(participantId)
      && map && token) {
      const geometry: GridGeometry = {
        gridType: map.gridType, cellSize: map.cellSizePx, offsetX: map.offsetXPx, offsetY: map.offsetYPx,
      };
      const { centre } = tokenPlacement(geometry, token.size, { x: token.x, y: token.y }, token.quarter);
      aiming.view.moveTo(toFeet(geometry, centre));
      return;
    }
    onTap(participantId);
  }, [aiming, isDm, map, onTap]);

  if (!map) return null;
  const actorPlaced = board?.placed.has(actorId) ?? false;
  const keys = aiming ? (event: KeyboardEvent) => {
    if (event.target !== event.currentTarget) return;
    if (aiming.key(event.key)) event.preventDefault();
  } : undefined;
  return (
    <div className="space-y-1">
      {/* Focusable while aiming, so the arrows move the template and Q and E turn it */}
      <div className="h-[40vh] min-h-[320px] border border-rule focus-visible:outline-2 focus-visible:outline-ink"
        tabIndex={aiming ? 0 : undefined} onKeyDown={keys} role={aiming ? 'application' : undefined}
        aria-label={aiming?.spec ? `Battle Map: aim the ${describeArea(aiming.spec, null)}. Arrow keys move it${aiming.view?.turns ? ', Q and E turn it' : ''}.` : undefined}>
        <Suspense fallback={<div className="py-6"><Spinner label="Loading the map" /></div>}>
          <BattleMapCanvas map={map} drags={drags} participants={participants} backgroundUrl={backgroundUrl}
            canMove={NEVER} onMove={NOTHING} onMoveRefused={NOTHING} onDragPreview={NOTHING}
            onDragStateChange={NOTHING} armedParticipantId={null} onPlace={NOTHING} overlay={overlay}
            onTokenTap={tap} focus={focus} />
        </Suspense>
      </div>
      {aiming && aiming.spec && <AreaControls area={aiming} isDm={isDm ?? false} moving={movingEffectId !== null} />}
      {!aiming && <p className="font-body text-[13px] font-semibold text-faint">
        {!actorPlaced ? 'Not on the map, so range isn\'t shown or checked. Tap tokens to choose them.'
          : range ? `Tap tokens to choose them. Shaded: within ${range.normalFeet} ft${range.longFeet ? `; lighter: long range, ${range.longFeet} ft` : ''}.`
            : 'Tap tokens to choose them.'}
      </p>}
    </div>
  );
}

/** What an area whose cast affects nobody says in place of how many it affects (D246). */
const NOBODY_ON_CAST = 'No one is affected when cast; creatures entering or starting their turn here get a prompt';

/**
 * Below a map being aimed with an area (D246): what the template is and how many it affects, or that its cast affects
 * nobody, its area acting on creatures later through the map's prompts (Cloud of Daggers, PHB p.222), a warning when the
 * DM has left it beyond its range, and buttons that turn it, a fingertip's size, for a phone with no keys.
 */
function AreaControls({ area, isDm, moving }: { area: AreaTargets; isDm: boolean; moving: boolean }) {
  const spec = area.spec!;
  const view = area.view;
  const count = area.selected.length;
  if (moving) {
    const inside = area.covered.size;
    const caption = `${describeArea(spec, area.placement)}. Drag it or tap the map to move it. ${inside} ${inside === 1 ? 'creature' : 'creatures'} in it there.`;
    return (
      <>
        <p className="font-body text-[13px] font-semibold text-faint">{caption}</p>
        <SettledAnnouncement text={caption} />
      </>
    );
  }
  const how = spec.self
    ? spec.round ? 'It sits round you.' : 'Drag it or tap the map to point it.'
    : 'Drag it or tap the map to move it.';
  // A cast that affects nobody ticks no one: its area acts later, through the map's prompts (D246)
  const affects = area.none ? NOBODY_ON_CAST : `Affects ${count} ${count === 1 ? 'creature' : 'creatures'}`;
  return (
    <div className="flex flex-wrap items-center gap-2">
      <p className="flex-1 min-w-[12rem] font-body text-[13px] font-semibold text-faint">
        {describeArea(spec, area.placement)}. {how} {affects}{area.none ? '.' : ';'}
        {area.none ? '' : isDm ? ' tap any token to leave it out or add it.' : ' tap a token to leave it out, or one outside it to move it there.'}
        {/* A centred cube's range is measured to its middle, as the server measures it (review 25 recheck L-N5) */}
        {spec.rangeFeet !== null && area.originFeet !== null
          && ` ${spec.centred ? 'Centre' : 'Origin'} ${area.originFeet} ft away (range ${spec.rangeFeet} ft).`}
        {view?.outOfRange && <span className="text-debuff"> Beyond its range.</span>}
      </p>
      <SettledAnnouncement text={`${describeArea(spec, area.placement)}. ${affects}.${view?.outOfRange ? ' Beyond its range.' : ''}`} />
      {view?.turns && (
        <div className="flex gap-1">
          <button type="button" onClick={() => area.rotate(-15)} aria-label="Turn the area left"
            className="min-h-11 min-w-11 px-3 bg-card border border-rule text-ink font-body text-[14px] font-semibold">
            ↺
          </button>
          <button type="button" onClick={() => area.rotate(15)} aria-label="Turn the area right"
            className="min-h-11 min-w-11 px-3 bg-card border border-rule text-ink font-body text-[14px] font-semibold">
            ↻
          </button>
        </div>
      )}
    </div>
  );
}

/**
 * A caption told to a screen reader once it has stayed the same for a moment, as when a drag or a turn ends, rather
 * than on every snapped move of a template (review 25).
 */
function SettledAnnouncement({ text }: { text: string }) {
  const [settled, setSettled] = useState(text);
  useEffect(() => {
    const timer = setTimeout(() => setSettled(text), SETTLE_MS);
    return () => clearTimeout(timer);
  }, [text]);
  return <p className="sr-only" aria-live="polite">{settled}</p>;
}
