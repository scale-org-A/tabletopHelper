import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { apiErrorMessage, apiErrorStatus } from '../api/errors';
import { useWebSocket } from '../hooks/useWebSocket';
import { mapApi } from '../api/mapApi';
import { MapStore } from '../map/mapStore';
import { invalidateMonsterActions, liveCombatLogQuery, liveEncounterQuery } from '../queries/encounters';
import { queryKeys } from '../queries/keys';
import { applyLogUpdate } from '../utils/combatLogUpdates';
import type { CombatLogEntry } from '../types/combat';
import type { EncounterView } from '../types/encounter';
import { LiveEncounterContext, type LiveEncounter } from './liveEncounter';

const NO_LOG: CombatLogEntry[] = [];

/**
 * Holds a live encounter for a session page. The encounter and its combat log are cached queries that the
 * WebSocket's messages replace or, for the log, extend as they arrive (D171, D246). `view` picks the WebSocket
 * topics: the DM page asks for the DM View, every other page gets the Player View (D157). `withMap` also follows the
 * encounter's Battle Map in a store of its own (D246), loaded over REST on opening and after each reconnect.
 */
export function EncounterProvider({ encounterId, view = 'player', withMap = false, children }:
  { encounterId: string; view?: EncounterView; withMap?: boolean; children: ReactNode }) {
  const queryClient = useQueryClient();
  const [mapStore] = useState(() => new MapStore());
  const [mapError, setMapError] = useState<string | null>(null);
  // Loads the map whole; the store holds the messages that arrive meanwhile and applies them over it
  const loadMap = useCallback(() => {
    mapStore.beginLoad();
    mapApi.get(encounterId).then(map => {
      mapStore.load(map);
      setMapError(null);
    }, (err: unknown) => {
      mapStore.loadFailed();
      setMapError(`The map could not be loaded. ${apiErrorMessage(err)}`);
    });
  }, [encounterId, mapStore]);
  // State messages, and the log messages written to the cache, each counted so a load in flight keeps a newer copy.
  // Apart, because a log reload after a missed message must not be dropped for a state message that arrived while
  // it was in flight, as every change's does (D246)
  const stateMessages = useRef(0);
  const logMessages = useRef(0);
  const [socketError, setSocketError] = useState<string | null>(null);
  const encounterQuery = useQuery(liveEncounterQuery(encounterId, view, stateMessages));
  const logQuery = useQuery(liveCombatLogQuery(encounterId, view, logMessages));
  // A 403 or 404 is final: the user may not see this encounter, as when none of their characters is in it (D245).
  // No live connection opens, since the server would refuse its subscriptions and the client would keep retrying
  const refusal = [403, 404].includes(apiErrorStatus(encounterQuery.error) ?? 0)
    ? apiErrorMessage(encounterQuery.error) : null;

  const { isConnected, connectionState, reconnect, sendMessage } = useWebSocket({
    encounterId,
    view,
    enabled: refusal === null,
    onStateUpdate: encounter => {
      stateMessages.current += 1;
      queryClient.setQueryData(queryKeys.encounters.detail(encounterId, view), encounter);
      // A monster's legendary, recharge and limited-use counts live in its action templates, which the state
      // doesn't carry, so the DM's shown ones load again
      if (view === 'dm') void invalidateMonsterActions(queryClient, encounterId);
      setSocketError(null);
    },
    // Each message carries the new entries, or the whole log after earlier entries changed (D246). New entries that
    // don't follow the copy held mean one was missed, so the log loads again over REST; a load already in flight is
    // left to finish rather than restarted, so a burst of changes can't keep it from ever arriving
    onLogUpdate: update => {
      const logKey = queryKeys.encounters.log(encounterId, view);
      const log = applyLogUpdate(queryClient.getQueryData<CombatLogEntry[]>(logKey), update);
      if (log === null) {
        void queryClient.invalidateQueries({ queryKey: logKey, exact: true }, { cancelRefetch: false });
        return;
      }
      logMessages.current += 1;
      queryClient.setQueryData(logKey, log);
    },
    // Joining sends both states but no log, so the log loads once the subscriptions are in place: a load begun before
    // them may have missed a change. After a drop, messages published while it was down never arrived, so both load
    // again; the log's key starts with the encounter's
    onConnected: reconnected => {
      if (reconnected) void queryClient.invalidateQueries({ queryKey: queryKeys.encounters.detail(encounterId, view) });
      else void queryClient.invalidateQueries({ queryKey: queryKeys.encounters.log(encounterId, view), exact: true });
      // The map's messages published before the subscription began never arrive, so it loads once subscribed
      if (withMap) loadMap();
    },
    onMapMessage: withMap ? message => mapStore.apply(message) : undefined,
    onError: setSocketError,
  });

  // Loaded at once too, so the map shows while the socket connects
  useEffect(() => {
    if (withMap && refusal === null) loadMap();
  }, [withMap, refusal, loadMap]);

  const encounter = encounterQuery.data ?? null;
  const log = logQuery.data ?? NO_LOG;
  // A combat log that failed to load would otherwise just look empty
  const error = refusal
    ?? socketError
    ?? (encounterQuery.error ? apiErrorMessage(encounterQuery.error) : null)
    ?? (logQuery.error ? `The combat log could not be loaded. ${apiErrorMessage(logQuery.error)}` : null);
  const value = useMemo<LiveEncounter>(
    () => ({ encounter, log, isConnected, connectionState, reconnect, error, sendMessage, encounterId, view, stateMessages,
      mapStore, mapError, reloadMap: loadMap }),
    [encounter, log, isConnected, connectionState, reconnect, error, sendMessage, encounterId, view, mapStore, mapError,
      loadMap],
  );

  return (
    <LiveEncounterContext.Provider value={value}>
      {children}
    </LiveEncounterContext.Provider>
  );
}
