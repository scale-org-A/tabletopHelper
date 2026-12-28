// Where the Battle Map canvas puts its controls and how it fits a part of the map (D246): pure, in map pixels
import type { Point } from './grid';

/**
 * Where a template's turning handle sits: past the middle of its far end, along the line from its origin, by `offset`,
 * so the handle covers neither the template nor a creature at its far edge (review 25). The far end itself when the two
 * points meet.
 */
export function handleBeyond(origin: Point, end: Point, offset: number): Point {
  const dx = end.x - origin.x;
  const dy = end.y - origin.y;
  const length = Math.hypot(dx, dy);
  if (length === 0) return end;
  return { x: end.x + (dx / length) * offset, y: end.y + (dy / length) * offset };
}

/** A token's circle on the map, in map pixels. */
export interface TokenCircle {
  x: number;
  y: number;
  radius: number;
}

/**
 * Where a template's turning handle of `radius` sits clear of the tokens (review 25 recheck L-N4): past the middle of
 * its far end by `offset`, as handleBeyond, or failing that moved aside along the far end, toward and past its corners,
 * then further out, the first place whose circle touches no token's. Where none is clear it stays past the middle,
 * and the caller shows the token through it; a tap there still reaches the token.
 *
 * @param origin the template's point of origin
 * @param edge   its far end's two corners
 */
export function clearHandle(origin: Point, edge: readonly [Point, Point], offset: number, radius: number,
  tokens: readonly TokenCircle[]): { at: Point; clear: boolean } {
  const middle = { x: (edge[0].x + edge[1].x) / 2, y: (edge[0].y + edge[1].y) / 2 };
  const base = handleBeyond(origin, middle, offset);
  const length = Math.hypot(edge[1].x - edge[0].x, edge[1].y - edge[0].y);
  const along = length === 0 ? { x: 0, y: 0 }
    : { x: (edge[1].x - edge[0].x) / length, y: (edge[1].y - edge[0].y) / length };
  const outLength = Math.hypot(base.x - middle.x, base.y - middle.y);
  const out = outLength === 0 ? { x: 0, y: 0 }
    : { x: (base.x - middle.x) / outLength, y: (base.y - middle.y) / outLength };
  const clearOf = (point: Point) => tokens.every(t => Math.hypot(point.x - t.x, point.y - t.y) >= t.radius + radius);
  for (const further of [0, radius * 2, radius * 4]) {
    for (const aside of [0, 0.5, -0.5, 1, -1]) {
      const at = {
        x: base.x + out.x * further + along.x * aside * length / 2,
        y: base.y + out.y * further + along.y * aside * length / 2,
      };
      if (clearOf(at)) return { at, clear: true };
    }
  }
  return { at: base, clear: false };
}

/** A part of the map, in map pixels. */
export interface MapBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

/**
 * The zoom and position that fit `target` into a box of `room`, centred, with `margin` round it: the whole map's
 * extent, or on a phone the part of it a picker is about (review 25). The part is clipped to the map first.
 */
export function fitView(target: MapBox, extent: Point, room: Point, margin: number, minScale: number):
  { scale: number; x: number; y: number } {
  const left = Math.max(0, target.x);
  const top = Math.max(0, target.y);
  const right = Math.min(extent.x, target.x + target.width);
  const bottom = Math.min(extent.y, target.y + target.height);
  const width = Math.max(1, right - left);
  const height = Math.max(1, bottom - top);
  const scale = Math.max(minScale, Math.min(room.x / width, room.y / height));
  return { scale, x: margin + (room.x - width * scale) / 2 - left * scale, y: margin + (room.y - height * scale) / 2 - top * scale };
}
