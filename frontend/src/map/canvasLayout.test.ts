import { describe, expect, it } from 'vitest';
import { clearHandle, fitView, handleBeyond } from './canvasLayout';

describe('handleBeyond (review 25 browser M3)', () => {
  it("sits past the template's far end along its direction, clear of the template", () => {
    expect(handleBeyond({ x: 0, y: 0 }, { x: 100, y: 0 }, 30)).toEqual({ x: 130, y: 0 });
    const diagonal = handleBeyond({ x: 10, y: 10 }, { x: 40, y: 50 }, 10);
    expect(diagonal.x).toBeCloseTo(46);
    expect(diagonal.y).toBeCloseTo(58);
  });

  it('stays on the far end when it is the origin', () => {
    expect(handleBeyond({ x: 5, y: 5 }, { x: 5, y: 5 }, 30)).toEqual({ x: 5, y: 5 });
  });
});

describe('fitView (review 25 browser L13)', () => {
  it('fits the whole map, centred in the room', () => {
    expect(fitView({ x: 0, y: 0, width: 1000, height: 500 }, { x: 1000, y: 500 }, { x: 500, y: 500 }, 8, 0.05))
      .toEqual({ scale: 0.5, x: 8, y: 8 + 125 });
  });

  it('zooms in on a part of the map, clipped to it, for a phone', () => {
    // A 300-pixel square round a token near the map's left edge, half of it off the map
    const view = fitView({ x: -150, y: 100, width: 300, height: 300 }, { x: 1000, y: 750 }, { x: 300, y: 300 }, 8, 0.05);
    expect(view.scale).toBe(1);
    // The part on the map, 150 wide, is centred across the room
    expect(view.x).toBe(8 + 75);
    expect(view.y).toBe(8 - 100);
  });
});

describe('clearHandle (review 25 recheck L-N4)', () => {
  // A cube 100 pixels across pointing right from (0, 50): its far end runs down x = 100
  const origin = { x: 0, y: 50 };
  const edge = [{ x: 100, y: 0 }, { x: 100, y: 100 }] as const;

  it('sits past the middle of the far end when no token is there', () => {
    expect(clearHandle(origin, edge, 30, 22, [{ x: 300, y: 300, radius: 30 }])).toEqual({ at: { x: 130, y: 50 }, clear: true });
  });

  it('moves aside along the far end to clear a token just beyond its middle', () => {
    const { at, clear } = clearHandle(origin, edge, 30, 22, [{ x: 140, y: 30, radius: 20 }]);
    expect(clear).toBe(true);
    expect(at).toEqual({ x: 130, y: 75 });
  });

  it('moves aside and further out to clear a larger token, never over the template', () => {
    const { at, clear } = clearHandle(origin, edge, 30, 22, [{ x: 135, y: 50, radius: 30 }]);
    expect(clear).toBe(true);
    expect(at.x).toBeGreaterThanOrEqual(122);
    expect(Math.hypot(at.x - 135, at.y - 50)).toBeGreaterThanOrEqual(52);
  });

  it('moves further out where the whole far end is lined with tokens', () => {
    const wall = [0, 50, 100].map(y => ({ x: 135, y, radius: 30 }));
    const { at, clear } = clearHandle(origin, edge, 30, 22, wall);
    expect(clear).toBe(true);
    expect(at.x).toBeGreaterThan(130);
    for (const t of wall) expect(Math.hypot(at.x - t.x, at.y - t.y)).toBeGreaterThanOrEqual(52);
  });

  it('stays past the middle, marked not clear, when tokens are everywhere it could go', () => {
    const crowd = [];
    for (let x = 100; x <= 400; x += 20) for (let y = -150; y <= 250; y += 20) crowd.push({ x, y, radius: 30 });
    expect(clearHandle(origin, edge, 30, 22, crowd)).toEqual({ at: { x: 130, y: 50 }, clear: false });
  });
});
