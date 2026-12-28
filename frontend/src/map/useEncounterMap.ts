import { useContext, useMemo, useSyncExternalStore } from 'react';
import { LiveEncounterContext } from '../context/liveEncounter';
import type { BattleMap } from '../types/map';
import { mapBoard, type MapBoard } from './targetEligibility';

const NO_SUBSCRIPTION = () => () => {};
const NO_MAP = () => null;

/**
 * The live encounter's Battle Map for a picker (D246): the map, its board for measuring, and whether the user is the
 * DM. It follows the map itself, not the drag previews, so a token dragged elsewhere doesn't redraw the picker on every
 * frame; outside an encounter page, as in a component's own test, there is no map.
 */
export function useEncounterMap(): { map: BattleMap | null; board: MapBoard | null; isDm: boolean } {
  const live = useContext(LiveEncounterContext);
  const store = live?.mapStore;
  const map = useSyncExternalStore(store?.subscribe ?? NO_SUBSCRIPTION,
    store ? () => store.getSnapshot().map : NO_MAP);
  const board = useMemo(() => mapBoard(map), [map]);
  return { map, board, isDm: live?.view === 'dm' };
}
