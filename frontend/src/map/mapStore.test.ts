import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { BattleMap, MapToken } from '../types/map';
import { act, renderHook } from '@testing-library/react';
import { DRAG_PREVIEW_LIFETIME_MS, MapStore, useMapOnly, useMapSnapshot } from './mapStore';

const token = (participantId: string, x: number): MapToken => ({ participantId, x, y: 0, size: 'MEDIUM' });

function map(tokens: MapToken[] = [], widthCells = 10): BattleMap {
  return {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells, heightCells: 10, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, tokens,
  };
}

function loaded(tokens: MapToken[] = []) {
  const store = new MapStore();
  store.beginLoad();
  store.load(map(tokens));
  return store;
}

const xOf = (store: MapStore, id: string) => store.getSnapshot().map?.tokens.find(t => t.participantId === id)?.x;

describe('MapStore (D246)', () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });

  it('is not loaded until the map first loads, even when there is none', () => {
    const store = new MapStore();
    expect(store.getSnapshot().loaded).toBe(false);
    store.beginLoad();
    store.load(null);
    expect(store.getSnapshot()).toMatchObject({ loaded: true, map: null });
  });

  it('applies messages in the order they arrive, with no version counts (D245)', () => {
    const store = loaded([token('a', 1)]);
    store.apply({ type: 'TOKEN', token: token('a', 3) });
    store.apply({ type: 'TOKEN', token: token('a', 2) });
    expect(xOf(store, 'a')).toBe(2);
    store.apply({ type: 'TOKEN_REMOVED', participantId: 'a' });
    expect(xOf(store, 'a')).toBeUndefined();
    store.apply({ type: 'MAP', map: map([token('b', 4)]) });
    expect(store.getSnapshot().map?.tokens).toEqual([token('b', 4)]);
  });

  it('holds messages that arrive while a load is in flight and applies them over the loaded map in order', () => {
    const store = loaded([token('a', 1)]);
    store.beginLoad();
    store.apply({ type: 'TOKEN', token: token('a', 5) });
    store.apply({ type: 'TOKEN_REMOVED', participantId: 'b' });
    store.apply({ type: 'DRAG', participantId: 'a', x: 1, y: 1 });
    expect(xOf(store, 'a')).toBe(1);

    // The load read the map before the move to 5: the held move still lands on it
    store.load(map([token('a', 2), token('b', 3)]));
    expect(xOf(store, 'a')).toBe(5);
    expect(xOf(store, 'b')).toBeUndefined();
    // A drag preview is stale by the time a load ends
    expect(store.getSnapshot().drags).toEqual({});
  });

  it('holds messages until the first load, and through overlapping loads until the last ends', () => {
    const store = new MapStore();
    store.apply({ type: 'TOKEN', token: token('a', 4) });
    store.beginLoad();
    store.beginLoad();
    store.load(map([token('a', 1)]));
    expect(store.getSnapshot().loaded).toBe(false);
    store.load(map([token('a', 2)]));
    expect(xOf(store, 'a')).toBe(4);
  });

  it('applies the held messages over the copy it has when a load fails', () => {
    const store = loaded([token('a', 1)]);
    store.beginLoad();
    store.apply({ type: 'TOKEN', token: token('a', 6) });
    store.loadFailed();
    expect(xOf(store, 'a')).toBe(6);
  });

  it("shows this client's move at once and holds it against older messages until its own comes back", () => {
    const store = loaded([token('a', 1)]);
    store.moveLocally({ participantId: 'a', x: 4, y: 0, size: 'MEDIUM' }, 'move-1');
    expect(xOf(store, 'a')).toBe(4);
    // A move saved before this one doesn't jump the token back meanwhile
    store.apply({ type: 'TOKEN', token: token('a', 2) });
    expect(xOf(store, 'a')).toBe(4);
    store.apply({ type: 'TOKEN', token: token('a', 4), moveId: 'move-1' });
    // The answer after the move's own message changes nothing; later messages apply again
    store.confirm(token('a', 4), 'move-1');
    store.apply({ type: 'TOKEN', token: token('a', 7) });
    expect(xOf(store, 'a')).toBe(7);
  });

  it("takes the server's answer when it comes before the move's own message", () => {
    const store = loaded([token('a', 1)]);
    store.moveLocally({ participantId: 'a', x: 4, y: 0, size: 'MEDIUM' }, 'move-1');
    store.confirm({ ...token('a', 4), quarter: 2 }, 'move-1');
    expect(store.getSnapshot().map?.tokens[0].quarter).toBe(2);
    store.apply({ type: 'TOKEN', token: token('a', 8) });
    expect(xOf(store, 'a')).toBe(8);
  });

  it('does not bring back a token taken off before the answer to its move arrived', () => {
    const store = loaded([token('a', 1)]);
    store.moveLocally({ participantId: 'a', x: 4, y: 0, size: 'MEDIUM' }, 'move-1');
    store.apply({ type: 'TOKEN_REMOVED', participantId: 'a' });
    store.confirm(token('a', 4), 'move-1');
    expect(xOf(store, 'a')).toBeUndefined();
  });

  it("shows a placement from the server's answer, unless the map was replaced meanwhile", () => {
    const store = loaded();
    store.expectPlacement('a', 'place-1');
    store.confirm(token('a', 3), 'place-1');
    expect(xOf(store, 'a')).toBe(3);

    store.expectPlacement('b', 'place-2');
    store.apply({ type: 'MAP', map: map([], 2) });
    store.confirm(token('b', 1), 'place-2');
    expect(xOf(store, 'b')).toBeUndefined();
  });

  it('lets a released move be overtaken by later messages', () => {
    const store = loaded([token('a', 1)]);
    store.moveLocally({ participantId: 'a', x: 4, y: 0, size: 'MEDIUM' }, 'move-1');
    store.release('a', 'move-1');
    store.apply({ type: 'TOKEN', token: token('a', 1) });
    expect(xOf(store, 'a')).toBe(1);
  });

  it("glides another user's drag, forgets it when the token's move lands, and drops a preview no newer one follows", () => {
    const store = loaded([token('a', 1), token('b', 2)]);
    store.apply({ type: 'DRAG', participantId: 'a', x: 1.5, y: 0.5 });
    expect(store.getSnapshot().drags).toEqual({ a: { x: 1.5, y: 0.5 } });
    store.apply({ type: 'TOKEN', token: token('a', 3) });
    expect(store.getSnapshot().drags).toEqual({});

    // A drag that ends where nothing is saved sends no message, so its last preview expires
    store.apply({ type: 'DRAG', participantId: 'b', x: 9, y: 9 });
    vi.advanceTimersByTime(DRAG_PREVIEW_LIFETIME_MS - 1);
    store.apply({ type: 'DRAG', participantId: 'b', x: 8, y: 8 });
    vi.advanceTimersByTime(DRAG_PREVIEW_LIFETIME_MS - 1);
    expect(store.getSnapshot().drags).toEqual({ b: { x: 8, y: 8 } });
    vi.advanceTimersByTime(1);
    expect(store.getSnapshot().drags).toEqual({});
  });

  it("ignores previews of its own drags, during the drag and for a moment after, and of tokens not on the map", () => {
    let now = 0;
    const store = new MapStore(() => now);
    store.beginLoad();
    store.load(map([token('b', 2)]));
    store.setDragging('b', true);
    store.apply({ type: 'DRAG', participantId: 'b', x: 9, y: 9 });
    store.setDragging('b', false);
    now += DRAG_PREVIEW_LIFETIME_MS - 1;
    store.apply({ type: 'DRAG', participantId: 'b', x: 9, y: 9 });
    store.apply({ type: 'DRAG', participantId: 'ghost', x: 9, y: 9 });
    expect(store.getSnapshot().drags).toEqual({});
    now += 1;
    store.apply({ type: 'DRAG', participantId: 'b', x: 7, y: 7 });
    expect(store.getSnapshot().drags).toEqual({ b: { x: 7, y: 7 } });
  });

  it('tells its listeners when it changes', () => {
    const store = loaded();
    let calls = 0;
    const unsubscribe = store.subscribe(() => { calls++; });
    store.apply({ type: 'TOKEN', token: token('a', 1) });
    unsubscribe();
    store.apply({ type: 'TOKEN', token: token('a', 2) });
    expect(calls).toBe(1);
  });

  it('re-renders a map-only reader on a map change, not on drag previews or their expiry (review 25 H2)', () => {
    const store = loaded([token('a', 1), token('b', 2)]);
    let mapRenders = 0;
    let snapshotRenders = 0;
    renderHook(() => { mapRenders++; return useMapOnly(store); });
    renderHook(() => { snapshotRenders++; return useMapSnapshot(store); });
    const before = { map: mapRenders, snapshot: snapshotRenders };

    act(() => {
      for (let i = 0; i < 10; i++) store.apply({ type: 'DRAG', participantId: 'a', x: i, y: 0 });
    });
    act(() => { vi.advanceTimersByTime(DRAG_PREVIEW_LIFETIME_MS + 1); });
    expect(mapRenders).toBe(before.map);
    expect(snapshotRenders).toBeGreaterThan(before.snapshot);

    act(() => { store.apply({ type: 'TOKEN', token: token('a', 4) }); });
    expect(mapRenders).toBe(before.map + 1);
  });
});
