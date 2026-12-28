import { describe, expect, it } from 'vitest';
import type { Targeting } from '../types/combat';
import type { BattleMap, MapToken } from '../types/map';
import { bandAt, rangeBands, reachOf } from './rangeOverlay';
import { mapBoard } from './targetEligibility';

const token = (participantId: string, x: number, y: number, size: MapToken['size'] = 'MEDIUM'): MapToken =>
  ({ participantId, x, y, size, version: 1 });

function board(tokens: MapToken[], overrides: Partial<BattleMap> = {}) {
  return mapBoard({
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 30, heightCells: 30, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, version: 1, tokens, ...overrides,
  });
}

const t = (targeting: Partial<Targeting> & Pick<Targeting, 'rangeType'>): Targeting =>
  ({ targetTypes: [], affectsOnly: [], noEffectOn: [], ...targeting });

describe('reachOf (D246)', () => {
  it("reads a weapon's normal and long range, a reach, a thrown weapon's range and a touch", () => {
    expect(reachOf(t({ rangeType: 'DISTANCE', rangeFeet: 150, longRangeFeet: 600 }))).toEqual({ normal: 150, long: 600 });
    expect(reachOf(t({ rangeType: 'REACH', reachFeet: 10 }))).toEqual({ normal: 10, long: null });
    expect(reachOf(t({ rangeType: 'REACH', reachFeet: 5, rangeFeet: 20, longRangeFeet: 60 }))).toEqual({ normal: 20, long: 60 });
    expect(reachOf(t({ rangeType: 'TOUCH' }))).toEqual({ normal: 5, long: null });
  });

  it('has nothing to draw for Self, Sight, Unlimited, Special or a Self area', () => {
    expect(reachOf(t({ rangeType: 'SELF' }))).toBeNull();
    expect(reachOf(t({ rangeType: 'SIGHT' }))).toBeNull();
    expect(reachOf(t({ rangeType: 'DISTANCE', rangeFeet: 15, area: { shape: 'CONE', origin: 'SELF', sizeFeet: 15 } }))).toBeNull();
    expect(reachOf(null)).toBeNull();
  });
});

describe('rangeBands (D246)', () => {
  it("shades a 5 ft reach as the eight squares round a Medium creature, leaving its own out", () => {
    const bands = rangeBands(board([token('a', 5, 5)]), 'a', t({ rangeType: 'REACH', reachFeet: 5 }));
    expect(bands?.normal).toHaveLength(8);
    expect(bands?.long).toEqual([]);
    expect(bands?.normal).not.toContainEqual({ x: 5, y: 5 });
  });

  it('counts from every square of a Large creature', () => {
    const bands = rangeBands(board([token('a', 5, 5, 'LARGE')]), 'a', t({ rangeType: 'REACH', reachFeet: 5 }));
    // A 4 by 4 ring less the creature's own 2 by 2
    expect(bands?.normal).toHaveLength(12);
  });

  it('splits normal range from the lighter long range', () => {
    const bands = rangeBands(board([token('a', 10, 10)]), 'a',
      t({ rangeType: 'DISTANCE', rangeFeet: 10, longRangeFeet: 20 }));
    // Every diagonal 5 ft: a 5 by 5 square, then a 9 by 9 one
    expect(bands?.normal).toHaveLength(5 * 5 - 1);
    expect(bands?.long).toHaveLength(9 * 9 - 5 * 5);
    expect(bands).toMatchObject({ normalFeet: 10, longFeet: 20 });
  });

  it("follows the DMG's 5-10-5 diagonals", () => {
    const bands = rangeBands(board([token('a', 10, 10)], { diagonalRule: 'FIVE_TEN_FIVE' }), 'a',
      t({ rangeType: 'DISTANCE', rangeFeet: 10 }));
    // Two squares straight out, one diagonal and one more straight; two diagonals are 15 ft
    expect(bands?.normal).toContainEqual({ x: 12, y: 11 });
    expect(bands?.normal).not.toContainEqual({ x: 12, y: 12 });
  });

  it('stops at the edges of the map', () => {
    const bands = rangeBands(board([token('a', 0, 0)], { widthCells: 3, heightCells: 3 }), 'a',
      t({ rangeType: 'DISTANCE', rangeFeet: 600 }));
    expect(bands?.normal).toHaveLength(8);
  });

  it('draws nothing for a creature off the map', () => {
    expect(rangeBands(board([]), 'a', t({ rangeType: 'TOUCH' }))).toBeNull();
    expect(rangeBands(null, 'a', t({ rangeType: 'TOUCH' }))).toBeNull();
  });
});

describe('bandAt', () => {
  const longbow = t({ rangeType: 'DISTANCE', rangeFeet: 150, longRangeFeet: 600 });

  it('says whether a target is in range, at long range or beyond (PHB p.147)', () => {
    expect(bandAt(longbow, 150)).toBe('normal');
    expect(bandAt(longbow, 155)).toBe('long');
    expect(bandAt(longbow, 605)).toBe('beyond');
    expect(bandAt(t({ rangeType: 'REACH', reachFeet: 5 }), 10)).toBe('beyond');
    expect(bandAt(longbow, null)).toBeNull();
  });
});
