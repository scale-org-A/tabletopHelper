import { useSyncExternalStore } from 'react';
import type { BattleMap, MapMessage, MapToken } from '../types/map';
import type { Point } from './grid';

/**
 * What the map page draws: the map with its tokens, and where tokens others are dragging are now (each token's centre,
 * in cell sizes from the grid's offset).
 */
export interface MapSnapshot {
  map: BattleMap | null;
  /** False until the map has loaded once, so "no map" isn't shown while it loads. */
  loaded: boolean;
  drags: Readonly<Record<string, Point>>;
}

/** A drag preview with no newer one for this long is dropped, as when the drag ended where nothing was saved. */
export const DRAG_PREVIEW_LIFETIME_MS = 1000;

/**
 * The Battle Map's live state (D246), kept outside React Query so a drag preview 15 times a second redraws only the
 * map. A topic's messages arrive in the order the changes were made, so they apply in arrival order, with no version
 * counts (the players' view has none: D245). A map loaded over REST may be older or newer than the messages around
 * it, so messages that arrive while a load is in flight are held and applied over the loaded map in order: one older
 * than the load sets what the load already has, and each change after it is in the queue too.
 *
 * A move this client makes shows at once and holds its token until the move's own message or answer comes back, so
 * another message about the token doesn't jump it back meanwhile.
 */
export class MapStore {
  private snapshot: MapSnapshot = { map: null, loaded: false, drags: {} };
  private readonly listeners = new Set<() => void>();
  // Loads in flight; while any is, messages queue
  private loading = 0;
  private queued: MapMessage[] = [];
  // The move this client is waiting to hear back about, by participant
  private readonly pending = new Map<string, string>();
  // Tokens this client is dragging, or let go of a moment ago, whose previews from the server are its own
  private readonly ownDrags = new Map<string, number>();
  private readonly dragTimers = new Map<string, ReturnType<typeof setTimeout>>();

  private readonly now: () => number;

  constructor(now: () => number = () => Date.now()) {
    this.now = now;
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  getSnapshot = () => this.snapshot;

  /** A REST load is starting: messages from now on are held until it ends. */
  beginLoad() {
    this.loading++;
  }

  /** A load ended with this map: it replaces the copy held, and the messages held meanwhile apply over it. */
  load(map: BattleMap | null) {
    this.loading = Math.max(0, this.loading - 1);
    // A newer load is still in flight; its map will come with every message since this one began
    if (this.loading > 0) return;
    this.pending.clear();
    this.clearDrags();
    this.set({ map, loaded: true, drags: {} });
    this.replay();
  }

  /** A load failed: the messages held apply over the copy there is, and the page shows the failure. */
  loadFailed() {
    this.loading = Math.max(0, this.loading - 1);
    if (this.loading === 0) this.replay();
  }

  /** Applies a message from the map's topic, or holds it while a load is in flight. */
  apply(message: MapMessage) {
    if (this.loading > 0 || !this.snapshot.loaded) {
      // A drag preview is stale by the time a load ends
      if (message.type !== 'DRAG') this.queued.push(message);
      return;
    }
    this.applyNow(message);
  }

  /**
   * Shows this client's move at once, before the server answers, and holds the token there until its own message
   * or the server's answer arrives.
   */
  moveLocally(token: MapToken, moveId: string) {
    const { map } = this.snapshot;
    if (!map) return;
    this.pending.set(token.participantId, moveId);
    this.set({ ...this.snapshot, map: { ...map, tokens: withToken(map.tokens, token) } });
  }

  /** A placement this client asked for, whose answer {@link confirm} may show before its message comes. */
  expectPlacement(participantId: string, moveId: string) {
    this.pending.set(participantId, moveId);
  }

  /**
   * The server's answer to this client's move or placement. It counts only while the move's own message hasn't come
   * and nothing newer has: a message taking the token off, or a whole new map, ends the wait, so the answer is older.
   */
  confirm(token: MapToken, moveId: string) {
    if (this.pending.get(token.participantId) !== moveId) return;
    this.pending.delete(token.participantId);
    const { map } = this.snapshot;
    if (!map) return;
    this.set({ ...this.snapshot, map: { ...map, tokens: withToken(map.tokens, token) } });
  }

  /** A move this client made was refused: the token is released, and the page loads the server's copy. */
  release(participantId: string, moveId: string) {
    if (this.pending.get(participantId) === moveId) this.pending.delete(participantId);
  }

  /** Marks a token as being dragged here, so the server's previews of it are this client's own and ignored. */
  setDragging(participantId: string, dragging: boolean) {
    // Previews of the drag still on their way back are ignored for a moment after it ends
    this.ownDrags.set(participantId, dragging ? Infinity : this.now() + DRAG_PREVIEW_LIFETIME_MS);
  }

  private applyNow(message: MapMessage) {
    const { map } = this.snapshot;
    switch (message.type) {
      case 'MAP':
        this.pending.clear();
        this.clearDrags();
        this.set({ map: message.map, loaded: true, drags: {} });
        return;
      case 'TOKEN': {
        if (!map) return;
        const { token, moveId } = message;
        const waiting = this.pending.get(token.participantId);
        if (waiting !== undefined) {
          // Another message about a token this client just moved is older than its move
          if (moveId !== waiting) return;
          this.pending.delete(token.participantId);
        }
        this.set({
          ...this.snapshot,
          map: { ...map, tokens: withToken(map.tokens, token) },
          drags: this.withoutDrag(token.participantId),
        });
        return;
      }
      case 'TOKEN_REMOVED': {
        if (!map) return;
        this.pending.delete(message.participantId);
        this.set({
          ...this.snapshot,
          map: { ...map, tokens: map.tokens.filter(t => t.participantId !== message.participantId) },
          drags: this.withoutDrag(message.participantId),
        });
        return;
      }
      case 'DRAG': {
        const { participantId } = message;
        if (!map || (this.ownDrags.get(participantId) ?? 0) > this.now()) return;
        if (!map.tokens.some(t => t.participantId === participantId)) return;
        this.set({ ...this.snapshot, drags: { ...this.snapshot.drags, [participantId]: { x: message.x, y: message.y } } });
        // No drag-end message exists, so a preview with none after it expires
        clearTimeout(this.dragTimers.get(participantId));
        this.dragTimers.set(participantId, setTimeout(() => {
          this.dragTimers.delete(participantId);
          this.set({ ...this.snapshot, drags: this.withoutDrag(participantId) });
        }, DRAG_PREVIEW_LIFETIME_MS));
      }
    }
  }

  private replay() {
    const queued = this.queued;
    this.queued = [];
    if (!this.snapshot.loaded) {
      // Nothing loaded yet to apply them to; the next load brings what they said
      return;
    }
    queued.forEach(message => this.applyNow(message));
  }

  private withoutDrag(participantId: string): Readonly<Record<string, Point>> {
    clearTimeout(this.dragTimers.get(participantId));
    this.dragTimers.delete(participantId);
    const { drags } = this.snapshot;
    if (!(participantId in drags)) return drags;
    const rest = { ...drags };
    delete rest[participantId];
    return rest;
  }

  private clearDrags() {
    this.dragTimers.forEach(timer => clearTimeout(timer));
    this.dragTimers.clear();
  }

  private set(snapshot: MapSnapshot) {
    this.snapshot = snapshot;
    this.listeners.forEach(listener => listener());
  }
}

function withToken(tokens: MapToken[], token: MapToken): MapToken[] {
  return tokens.some(t => t.participantId === token.participantId)
    ? tokens.map(t => (t.participantId === token.participantId ? token : t))
    : [...tokens, token];
}

/**
 * The map's live state, re-rendering when it changes, drag previews included: for the map itself (BattleMapPanel,
 * PickMap). A page or pop-up that only needs the map uses {@link useMapOnly}.
 */
export function useMapSnapshot(store: MapStore): MapSnapshot {
  return useSyncExternalStore(store.subscribe, store.getSnapshot);
}

/**
 * The map alone, re-rendering only when the map changes, not on another user's drag preview (15 a second per dragging
 * user) or its expiry, which replace the snapshot but keep its map (D246).
 */
export function useMapOnly(store: MapStore): BattleMap | null {
  return useSyncExternalStore(store.subscribe, () => store.getSnapshot().map);
}
