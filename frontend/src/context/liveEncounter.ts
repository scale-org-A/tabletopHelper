import { createContext, useContext, type RefObject } from 'react';
import type { ConnectionState } from '../hooks/useWebSocket';
import type { CombatLogEntry } from '../types/combat';
import type { Encounter, EncounterView } from '../types/encounter';
import type { MapStore } from '../map/mapStore';

/** What useEncounter() gives the components of a session page. */
export interface EncounterContextType {
  encounter: Encounter | null;
  isConnected: boolean;
  /** Connected, or connecting for the first time, or trying again after a drop, or offline. */
  connectionState: ConnectionState;
  /** Tries to connect again now instead of waiting for the next retry. */
  reconnect: () => void;
  error: string | null;
  sendMessage: (destination: string, body: unknown) => void;
}

/** Everything an EncounterProvider shares, including what the live encounter's hooks in queries/ need. */
export interface LiveEncounter extends EncounterContextType {
  encounterId: string;
  view: EncounterView;
  /** The view's combat log, oldest entry first. */
  log: CombatLogEntry[];
  /**
   * Counts the state messages the WebSocket has delivered. A request that reads it before and after can tell
   * whether a message arrived while it was in flight (D171); every change's broadcast sends one.
   */
  stateMessages: RefObject<number>;
  /** The Battle Map's live state; it follows the map only when the provider was asked to (D246). */
  mapStore: MapStore;
  /** Why the map last failed to load, if it did. */
  mapError: string | null;
  /** Loads the map again over REST, as after a failed load. */
  reloadMap: () => void;
}

export const LiveEncounterContext = createContext<LiveEncounter | null>(null);

export function useLiveEncounter(): LiveEncounter {
  const context = useContext(LiveEncounterContext);
  if (!context) {
    throw new Error('useEncounter must be used within an EncounterProvider');
  }
  return context;
}
