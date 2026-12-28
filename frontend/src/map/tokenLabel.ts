/**
 * The name under each token on the Battle Map (D246): small, but legible at the zoom the map opens at, and kept short.
 */

/** The label's height on screen, in CSS pixels, as near as the limits below allow. */
export const LABEL_SCREEN_PX = 11;
/** Its smallest and largest heights in map pixels, as parts of a cell, so it neither vanishes nor swamps the grid. */
const MIN_CELL_PART = 0.14;
const MAX_CELL_PART = 0.4;
/** An average letter's width as a part of the font's size, for working out how many fit. */
const LETTER_WIDTH = 0.56;

/**
 * The label's font size in map pixels at the map's zoom: about {@link LABEL_SCREEN_PX} on screen, so it reads the
 * same zoomed in or out, but kept between a seventh and two fifths of a cell.
 */
export function labelFontSize(cellSize: number, scale: number): number {
  const wanted = LABEL_SCREEN_PX / Math.max(scale, 0.01);
  return Math.min(cellSize * MAX_CELL_PART, Math.max(cellSize * MIN_CELL_PART, wanted));
}

/** How many cells wide a token's name may run before it is cut short, so "Goblin Boss" fits at most zooms. */
export const LABEL_CELLS = 2.5;

/** The widest a token's name may be in map pixels: two and a half cells, or the token's own width if wider. */
export function labelWidth(cellSize: number, radius: number): number {
  return Math.max(radius * 2, cellSize * LABEL_CELLS);
}

/** How many letters fit in a label as wide as `width` at `fontSize`, never fewer than four. */
export function labelLetters(width: number, fontSize: number): number {
  return Math.max(4, Math.floor(width / (fontSize * LETTER_WIDTH)));
}

/**
 * The name cut to `letters`, with an ellipsis where it was cut. A numbered name keeps its number, as "Goblin Bo… 3",
 * so tokens of the same monster can still be told apart.
 */
export function truncateLabel(name: string, letters: number): string {
  const trimmed = name.trim();
  if (trimmed.length <= letters) return trimmed;
  const number = trimmed.match(/\s(\d+)$/)?.[1];
  if (number && number.length + 3 < letters) {
    const keep = letters - number.length - 2;
    return `${trimmed.slice(0, keep).trimEnd()}… ${number}`;
  }
  return `${trimmed.slice(0, letters - 1).trimEnd()}…`;
}

/** Zoom steps the labels follow, a quarter of a doubling apart, so zooming redraws the tokens only now and then. */
export function labelZoom(scale: number): number {
  return Math.pow(2, Math.round(Math.log2(Math.max(scale, 0.01)) * 4) / 4);
}

/** A token whose name is laid out: where its centre is and how big it is, in map pixels. */
export interface LabelSpot {
  id: string;
  name: string;
  x: number;
  y: number;
  radius: number;
}

/**
 * Where a token's name goes: its text, cut to fit, whether it sits above the token rather than under it, and how far
 * it is shifted sideways from the token's middle, in map pixels (0 for centred).
 */
export interface LabelLayout {
  text: string;
  above: boolean;
  dx: number;
}

/** A label's bounds in map pixels. */
export interface Box { left: number; right: number; top: number; bottom: number }

/** Where a laid-out name sits round its token, as near as its letters' average width tells, in map pixels. */
export function labelBox(spot: LabelSpot, layout: LabelLayout, fontSize: number): Box {
  const height = fontSize * 1.3;
  const gap = fontSize * 0.25;
  const half = (layout.text.length * fontSize * LETTER_WIDTH + fontSize * 0.3) / 2;
  const top = layout.above ? spot.y - spot.radius - gap - height : spot.y + spot.radius + gap;
  return { left: spot.x + layout.dx - half, right: spot.x + layout.dx + half, top, bottom: top + height };
}

// How much of a box's width another box covers
function overlapWidth(a: Box, b: Box): number {
  if (a.top >= b.bottom || b.top >= a.bottom) return 0;
  return Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left));
}

// How much of a box's width a token's circle covers, across the box's height
function coveredWidth(box: Box, spot: LabelSpot): number {
  const dy = spot.y < box.top ? box.top - spot.y : spot.y > box.bottom ? spot.y - box.bottom : 0;
  if (dy >= spot.radius) return 0;
  const half = Math.sqrt(spot.radius * spot.radius - dy * dy);
  return Math.max(0, Math.min(box.right, spot.x + half) - Math.max(box.left, spot.x - half));
}

// Whether one cost comes before another: the first part where they differ is lower
function lowerCost(a: readonly number[], b: readonly number[]): boolean {
  for (let i = 0; i < a.length; i++) {
    if (Math.abs(a[i] - b[i]) > 1e-9) return a[i] < b[i];
  }
  return false;
}

/** The sideways shifts a name may take to clear a neighbour, as parts of a cell, nearest the token first. */
const SHIFTS = [0, -0.25, 0.25, -0.5, 0.5];

/**
 * Lays out the names of the tokens so that none is hidden (review 25, recheck L-N3): a name runs under no other name
 * and under no token drawn after its own, which would cover it. Each goes under its token at up to
 * {@link labelWidth}, or above it, shifted a little sideways if that clears a neighbour, and is cut shorter only when
 * none of those is clear, down to its token's width; a numbered name always keeps its number ("Goblin Sk… 1"). Where
 * nothing is clear, the choice that leaves the most of the name in view is taken. A name may lie over a token drawn
 * before its own, which leaves it readable on its backing, but that is avoided where it can be. `spots` are in the order
 * the tokens are drawn; they are laid out top to bottom, then left to right, so the same map always lays out the same.
 */
export function layoutLabels(spots: readonly LabelSpot[], cellSize: number, fontSize: number):
  Map<string, LabelLayout> {
  const placed: Box[] = [];
  const layouts = new Map<string, LabelLayout>();
  const drawn = new Map(spots.map((spot, i) => [spot.id, i]));
  const ordered = [...spots].sort((a, b) => a.y - b.y || a.x - b.x);
  for (const spot of ordered) {
    const order = drawn.get(spot.id)!;
    // Drawn after this token, so over its name; drawn before it, so under its name
    const over = spots.filter((other, i) => i > order && other.id !== spot.id);
    const under = spots.filter((other, i) => i < order && other.id !== spot.id);
    const most = labelLetters(labelWidth(cellSize, spot.radius), fontSize);
    const least = Math.min(most, Math.max(5, labelLetters(spot.radius * 2, fontSize)));
    const texts: string[] = [];
    for (let letters = most; letters >= least; letters--) {
      const text = truncateLabel(spot.name, letters);
      if (!texts.includes(text)) texts.push(text);
    }
    const box = (text: string, above: boolean, dx: number) => labelBox(spot, { text, above, dx }, fontSize);
    // Each choice's cost, compared in turn: how much of it is hidden (beyond its backing's edge), the letters cut off,
    // how much lies over tokens drawn before, how far it is shifted; the first of the least wins
    const slack = fontSize * 0.15;
    const choices = texts.flatMap(text => [false, true].flatMap(above => SHIFTS.map(shift => ({ text, above, shift }))));
    let chosen: LabelLayout | null = null;
    let best: number[] | null = null;
    for (const { text, above, shift } of choices) {
      const dx = shift * cellSize;
      const b = box(text, above, dx);
      const hidden = placed.reduce((sum, other) => sum + overlapWidth(b, other), 0)
        + over.reduce((sum, other) => sum + coveredWidth(b, other), 0);
      const lying = under.reduce((sum, other) => sum + coveredWidth(b, other), 0);
      const cost = [hidden > slack ? hidden : 0, texts[0].length - text.length, lying > slack ? lying : 0,
        Math.abs(shift)];
      if (best === null || lowerCost(cost, best)) {
        chosen = { text, above, dx };
        best = cost;
      }
      if (best.every(part => part === 0)) break;
    }
    const layout = chosen ?? { text: texts[0] ?? spot.name, above: false, dx: 0 };
    placed.push(box(layout.text, layout.above, layout.dx));
    layouts.set(spot.id, layout);
  }
  return layouts;
}
