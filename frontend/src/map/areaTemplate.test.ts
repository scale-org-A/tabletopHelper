import { describe, it, expect } from 'vitest';
import { makeMockParticipant } from '../test/mocks/handlers';
import type { Targeting } from '../types/combat';
import type { BattleMap, MapToken } from '../types/map';
import {
  affectedType, aimAt, areaSpec, beyondRange, coveredParticipants, defaultPlacement, describeArea, dragTo, keyPlacement,
  moveTo, nearestIntersection, rotateBy, snapOrigin, templateCells, templateOutline, type AreaSpec,
} from './areaTemplate';
import { mapBoard, type MapBoard } from './targetEligibility';

const token = (participantId: string, x: number, y = 0, size: MapToken['size'] = 'MEDIUM'): MapToken =>
  ({ participantId, x, y, size, version: 1 });

function board(tokens: MapToken[], overrides: Partial<BattleMap> = {}): MapBoard {
  const map: BattleMap = {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1, tokens, ...overrides,
  };
  return mapBoard(map)!;
}

const FIREBALL: Targeting = {
  rangeType: 'DISTANCE', rangeFeet: 150, targetTypes: [], noEffectOn: [], affectsOnly: [],
  area: { shape: 'SPHERE', sizeFeet: 20, origin: 'POINT' },
};
const BURNING_HANDS: Targeting = {
  rangeType: 'SELF', targetTypes: [], noEffectOn: [], affectsOnly: [], area: { shape: 'CONE', sizeFeet: 15, origin: 'SELF' },
};
const THUNDERCLAP: Targeting = {
  rangeType: 'SELF', targetTypes: [], noEffectOn: [], affectsOnly: [], area: { shape: 'SPHERE', sizeFeet: 5, origin: 'SELF' },
};
const CUBE: Targeting = {
  rangeType: 'DISTANCE', rangeFeet: 60, targetTypes: [], noEffectOn: [], affectsOnly: [],
  area: { shape: 'CUBE', sizeFeet: 10, origin: 'POINT' },
};

const wizard = makeMockParticipant('wizard', 'Elminster', 'PLAYER');
const goblin = makeMockParticipant('goblin', 'Goblin', 'MONSTER', { creatureType: 'humanoid' });
const wolf = makeMockParticipant('wolf', 'Wolf', 'MONSTER', { creatureType: 'beast' });
const spec = (targeting: Targeting) => areaSpec(targeting) as AreaSpec;

describe('areaSpec (D246)', () => {
  it("reads an area's shape, size, origin and range from the server's targeting", () => {
    expect(spec(FIREBALL)).toMatchObject({ shape: 'SPHERE', sizeFeet: 20, self: false, round: true, rangeFeet: 150 });
    expect(spec(BURNING_HANDS)).toMatchObject({ shape: 'CONE', self: true, round: false, rangeFeet: null, widthFeet: 5 });
  });

  it("has none for an area that isn't where the cast lands, nor for a spell with no area", () => {
    expect(areaSpec({ ...FIREBALL, areaOnCast: false })).toBeNull();
    expect(areaSpec({ rangeType: 'DISTANCE', rangeFeet: 120, targetTypes: [], affectsOnly: [], noEffectOn: [] })).toBeNull();
    expect(areaSpec(null)).toBeNull();
  });

  it('measures a Touch area from 5 feet', () => {
    expect(spec({ ...FIREBALL, rangeType: 'TOUCH', rangeFeet: undefined }).rangeFeet).toBe(5);
  });
});

describe('snapping a point of origin (DMG p.251)', () => {
  it("puts a sphere's centre on the nearest intersection of squares", () => {
    expect(snapOrigin('SQUARE', spec(FIREBALL), 0, { x: 12, y: 13 })).toEqual({ x: 10, y: 15 });
  });

  it("lays a cube's sides along the grid lines, so a 10-foot cube fills four squares", () => {
    const cube = spec(CUBE);
    const origin = snapOrigin('SQUARE', cube, 0, { x: 12, y: 13 });
    expect(origin).toEqual({ x: 10, y: 15 });
    const cells = templateCells(board([token('wizard', 0)]), cube, 'wizard', { ...origin, direction: 0 });
    expect(cells).toEqual(expect.arrayContaining([{ x: 2, y: 2 }, { x: 3, y: 2 }, { x: 2, y: 3 }, { x: 3, y: 3 }]));
    expect(cells).toHaveLength(4);
  });

  it("puts a point on a hex's nearest corner", () => {
    const corner = nearestIntersection('HEX_POINTY', { x: 2.5, y: 0.2 });
    // A 5-foot pointy hex's top corner sits above its centre
    expect(corner.x).toBeCloseTo(2.5);
    expect(corner.y).toBeLessThan(0.2);
  });
});

describe('templateCells and coveredParticipants (D246)', () => {
  it('covers a creature any of whose squares is covered, as a Large one with one square in the area', () => {
    const b = board([token('wizard', 0), token('ogre', 10, 0, 'LARGE')]);
    // A 5-foot sphere at (50, 5) covers the squares whose centres are within 5 feet: (9, 0), (10, 0), (9, 1), (10, 1)
    const cells = templateCells(b, { ...spec(FIREBALL), sizeFeet: 5 }, 'wizard', { x: 50, y: 5, direction: 0 })!;
    expect(coveredParticipants(b, cells)).toEqual(new Set(['ogre']));
  });

  it("covers every square within a Self sphere's radius of its user, its user's own included", () => {
    const b = board([token('wizard', 5, 5), token('goblin', 6, 5), token('wolf', 8, 5)]);
    const cells = templateCells(b, spec(THUNDERCLAP), 'wizard', { x: 0, y: 0, direction: 0 })!;
    expect(cells).toHaveLength(9);
    expect(coveredParticipants(b, cells)).toEqual(new Set(['wizard', 'goblin']));
  });

  it("starts a Self cone at its user's edge, so its user isn't in it", () => {
    const b = board([token('wizard', 0), token('goblin', 2), token('wolf', 5)]);
    const cells = templateCells(b, spec(BURNING_HANDS), 'wizard', { x: 0, y: 0, direction: 0 })!;
    expect(coveredParticipants(b, cells)).toEqual(new Set(['goblin']));
  });

  it("follows the map's Coverage Rule", () => {
    // A 20-foot sphere at (20, 20): square (7, 6) at (35..40, 30..35) has its centre 21.5 ft away, but its corner
    // (35, 30) only 18 ft, so a sliver of it is in the area
    const tokens = [token('wizard', 0, 10), token('edge', 7, 6)];
    const at = { x: 20, y: 20, direction: 0 };
    const covers = (rule: BattleMap['coverageRule']) => {
      const b = board(tokens, { coverageRule: rule });
      return coveredParticipants(b, templateCells(b, spec(FIREBALL), 'wizard', at)!).has('edge');
    };
    expect(covers('CENTRE')).toBe(false);
    expect(covers('HALF')).toBe(false);
    expect(covers('ANY_PART')).toBe(true);
  });
});

describe('placing and moving a template (D246)', () => {
  it('starts an area on a point at the nearest creature within range', () => {
    const b = board([token('wizard', 0), token('goblin', 6), token('wolf', 39)]);
    const placement = defaultPlacement(b, spec(FIREBALL), 'wizard', [wizard, goblin, wolf]);
    const cells = templateCells(b, spec(FIREBALL), 'wizard', placement)!;
    expect(coveredParticipants(b, cells).has('goblin')).toBe(true);
    expect(beyondRange(b, spec(FIREBALL), 'wizard', placement)).toBe(false);
  });

  it('aims a Self cone through the nearest foe from a corner of its user (DMG p.251)', () => {
    const b = board([token('wizard', 5, 5), token('goblin', 5, 8)]);
    const placement = defaultPlacement(b, spec(BURNING_HANDS), 'wizard', [wizard, goblin]);
    // From the wizard's bottom left corner, through the goblin's middle at (27.5, 42.5)
    expect(placement).toEqual({ x: 25, y: 30, direction: 80 });
    expect(coveredParticipants(b, templateCells(b, spec(BURNING_HANDS), 'wizard', placement)!)).toEqual(new Set(['goblin']));
  });

  it("holds a player's template within its range, but lets the DM's go beyond it", () => {
    const b = board([token('wizard', 0)]);
    const start = { x: 20, y: 20, direction: 0 };
    expect(moveTo(b, spec(FIREBALL), 'wizard', start, { x: 180, y: 20 }, true)).toBeNull();
    const dm = moveTo(b, spec(FIREBALL), 'wizard', start, { x: 180, y: 20 }, false)!;
    expect(dm).toEqual({ x: 180, y: 20, direction: 0 });
    expect(beyondRange(b, spec(FIREBALL), 'wizard', dm)).toBe(true);
  });

  it('moves a cell at a time with the arrow keys and turns with Q and E', () => {
    const b = board([token('wizard', 0)]);
    const cube = spec(CUBE);
    const start = { x: 10, y: 15, direction: 0 };
    expect(keyPlacement(b, cube, 'wizard', start, 'ArrowRight', true)).toEqual({ x: 15, y: 15, direction: 0 });
    expect(keyPlacement(b, cube, 'wizard', start, 'ArrowDown', true)).toEqual({ x: 10, y: 20, direction: 0 });
    expect(keyPlacement(b, cube, 'wizard', start, 'e', true)?.direction).toBe(15);
    expect(keyPlacement(b, cube, 'wizard', start, 'q', true)?.direction).toBe(345);
    expect(keyPlacement(b, cube, 'wizard', start, 'x', true)).toBeNull();
  });

  it("turns a Self cone on its user's edge, its origin kept while allowed, else the allowed one nearest it", () => {
    const b = board([token('wizard', 5, 5)]);
    const cone = spec(BURNING_HANDS);
    const start = { x: 30, y: 25, direction: 0 };
    // From the top right corner a cone may point 45 degrees down, but not straight down, which would cover the wizard
    expect(rotateBy(b, cone, 'wizard', start, 45)).toEqual({ x: 30, y: 25, direction: 45 });
    expect(rotateBy(b, cone, 'wizard', start, 90)).toEqual({ x: 30, y: 30, direction: 90 });
    // An arrow along the edge slides the origin; one with no room to slide points it that way
    expect(keyPlacement(b, cone, 'wizard', start, 'ArrowDown', true)).toEqual({ x: 30, y: 30, direction: 0 });
    expect(keyPlacement(b, cone, 'wizard', start, 'ArrowLeft', true)).toEqual({ x: 25, y: 25, direction: 180 });
    // A handle turns it to face a point from its origin
    expect(aimAt(b, cone, 'wizard', start, { x: 60, y: 25 })).toEqual(start);
    expect(aimAt(b, cone, 'wizard', start, { x: 30, y: 0 })).toEqual({ x: 30, y: 25, direction: 270 });
  });

  it("doesn't move or turn a Self sphere", () => {
    const b = board([token('wizard', 5, 5)]);
    const start = { x: 0, y: 0, direction: 0 };
    expect(moveTo(b, spec(THUNDERCLAP), 'wizard', start, { x: 100, y: 0 }, true)).toBeNull();
    expect(keyPlacement(b, spec(THUNDERCLAP), 'wizard', start, 'e', true)).toBeNull();
  });

  it("outlines a cone as wide as it is long, from its point of origin", () => {
    const b = board([token('wizard', 0)]);
    const outline = templateOutline(b, spec({ ...FIREBALL, area: { shape: 'CONE', sizeFeet: 30, origin: 'POINT' } }),
      'wizard', { x: 10, y: 10, direction: 0 });
    expect(outline).toEqual({ kind: 'polygon', points: [{ x: 10, y: 10 }, { x: 40, y: 25 }, { x: 40, y: -5 }] });
  });
});

describe("a Self cone, cube or line on its user's edge (DMG p.251, XGE p.86; review 25)", () => {
  const SELF = (shape: 'CUBE' | 'LINE' | 'CONE', sizeFeet: number, widthFeet?: number): Targeting => ({
    rangeType: 'SELF', targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape, sizeFeet, origin: 'SELF', widthFeet: widthFeet ?? null },
  });

  it('fills four squares with a 10-foot cube and two rows with Gust of Wind, their sides on the grid lines', () => {
    const b = board([token('wizard', 2, 7), token('goblin', 4, 7)]);
    const cube = spec(SELF('CUBE', 10));
    const placement = defaultPlacement(b, cube, 'wizard', [wizard, goblin]);
    expect(templateCells(b, cube, 'wizard', placement)).toHaveLength(4);
    const gust = spec(SELF('LINE', 60, 10));
    expect(templateCells(b, gust, 'wizard', defaultPlacement(b, gust, 'wizard', [wizard, goblin]))).toHaveLength(24);
  });

  it('fills nine squares with Thunderwave from a Large caster', () => {
    const b = board([token('wizard', 2, 2, 'LARGE'), token('goblin', 5, 2)]);
    const thunderwave = spec(SELF('CUBE', 15));
    expect(templateCells(b, thunderwave, 'wizard', defaultPlacement(b, thunderwave, 'wizard', [wizard, goblin])))
      .toHaveLength(9);
  });

  describe('turned straight along the grid (review 25 recheck N2)', () => {
    // Thunderwave from a Medium wizard in square (5, 5), feet 25 to 30 each way
    const b = board([token('wizard', 5, 5)]);
    const thunderwave = spec(SELF('CUBE', 15));
    const cells = (placement: { x: number; y: number; direction: number }) =>
      templateCells(b, thunderwave, 'wizard', placement)!.length;
    const gridAligned = (placement: { x: number; y: number; direction: number }) =>
      (placement.direction % 180 === 0 ? (placement.y - 7.5) % 5 : (placement.x - 7.5) % 5) === 0;

    it('re-snaps a cube turned from a corner to straight so it fills 9 squares, never 12', () => {
      // 315 degrees from the top right corner, as its default toward a foe up and to the right
      const diagonal = { x: 30, y: 25, direction: 315 };
      let placement = diagonal;
      for (let i = 0; i < 3; i++) placement = rotateBy(b, thunderwave, 'wizard', placement, 15);
      expect(placement.direction).toBe(0);
      expect(placement.x).toBe(30);
      expect(gridAligned(placement)).toBe(true);
      expect(cells(placement)).toBe(9);
      // The handle turned straight to the right does the same
      const handled = aimAt(b, thunderwave, 'wizard', diagonal, { x: 80, y: 25 });
      expect(handled.direction).toBe(0);
      expect(cells(handled)).toBe(9);
    });

    it('re-snaps a cube turned off straight and back, as clockwise then anticlockwise', () => {
      const down = { x: 27.5, y: 30, direction: 90 };
      expect(cells(down)).toBe(9);
      const off = rotateBy(b, thunderwave, 'wizard', down, 15);
      expect(off.direction).toBe(105);
      const back = rotateBy(b, thunderwave, 'wizard', off, -15);
      expect(back.direction).toBe(90);
      expect(back.y).toBe(30);
      expect(gridAligned(back)).toBe(true);
      expect(cells(back)).toBe(9);
    });

    it('never aims a cube straight along the grid from a corner through a tap', () => {
      // Straight right of the top right corner, which a corner would face at 0 degrees with its sides through squares
      for (const tap of [{ x: 60, y: 25 }, { x: 60, y: 30 }, { x: 27.5, y: 60 }, { x: 60, y: 27.5 }]) {
        const aimed = moveTo(b, thunderwave, 'wizard', { x: 30, y: 25, direction: 315 }, tap, true)!;
        if (aimed.direction % 90 === 0) {
          expect(gridAligned(aimed)).toBe(true);
          expect(cells(aimed)).toBe(9);
        }
      }
      // A tap level with the wizard's middle aims straight from the middle of its side
      const level = moveTo(b, thunderwave, 'wizard', { x: 30, y: 25, direction: 315 }, { x: 60, y: 27.5 }, true)!;
      expect(level).toEqual({ x: 30, y: 27.5, direction: 0 });
    });
  });

  it("slides along its user's edge when dragged, never off it", () => {
    const b = board([token('wizard', 5, 5)]);
    const cone = spec(BURNING_HANDS);
    const start = { x: 30, y: 25, direction: 0 };
    expect(dragTo(b, cone, 'wizard', start, { x: 31, y: 31 }, true)).toEqual({ x: 30, y: 30 });
    expect(dragTo(b, cone, 'wizard', start, { x: 90, y: 90 }, true)).toEqual({ x: 30, y: 30 });
    expect(moveTo(b, cone, 'wizard', start, { x: 30, y: 30 }, true)).toEqual({ x: 30, y: 30, direction: 0 });
  });

  it('draws and covers from the origin its user chose, or the default one when that is no longer allowed', () => {
    const b = board([token('wizard', 5, 5)]);
    const cone = spec(BURNING_HANDS);
    const lower = templateOutline(b, cone, 'wizard', { x: 30, y: 30, direction: 0 });
    expect(lower).toMatchObject({ kind: 'polygon', points: [{ x: 30, y: 30 }, expect.anything(), expect.anything()] });
    // (0, 0) is off the wizard's edge: the default corner instead
    const off = templateOutline(b, cone, 'wizard', { x: 0, y: 0, direction: 0 });
    expect(off).toMatchObject({ kind: 'polygon', points: [{ x: 30, y: 25 }, expect.anything(), expect.anything()] });
  });
});

describe('where the template starts (review 25 M1, M2)', () => {
  const ally = makeMockParticipant('fighter', 'Bruenor', 'PLAYER');
  const DAGGERS: Targeting = {
    rangeType: 'DISTANCE', rangeFeet: 60, targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape: 'CUBE', sizeFeet: 5, origin: 'POINT' },
  };
  const MASS_CURE: Targeting = {
    rangeType: 'DISTANCE', rangeFeet: 60, targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape: 'SPHERE', sizeFeet: 30, origin: 'POINT' },
  };
  const covered = (b: MapBoard, s: AreaSpec, placement: { x: number; y: number; direction: number }) =>
    coveredParticipants(b, templateCells(b, s, 'wizard', placement)!);

  it("centres a Fireball on a foe whose blast spares the caster's side, not on the wolf beside the caster", () => {
    const b = board([token('wizard', 9, 10), token('wolf', 10, 10), token('fighter', 9, 11), token('goblin', 20, 10)]);
    const hit = covered(b, spec(FIREBALL), defaultPlacement(b, spec(FIREBALL), 'wizard', [wizard, wolf, ally, goblin]));
    expect(hit.has('goblin')).toBe(true);
    expect(hit.has('wizard')).toBe(false);
    expect(hit.has('fighter')).toBe(false);
  });

  it('never starts on the caster, even with no foe in range', () => {
    const b = board([token('wizard', 2, 10), token('fighter', 3, 10), token('goblin', 39, 10)]);
    const placement = defaultPlacement(b, spec(FIREBALL), 'wizard', [wizard, ally, goblin]);
    expect(beyondRange(b, spec(FIREBALL), 'wizard', placement)).toBe(false);
    expect(covered(b, spec(FIREBALL), placement).has('wizard')).toBe(false);
  });

  it("puts Cloud of Daggers' 5-foot cube over the creature's square, not beside it", () => {
    const b = board([token('wizard', 9, 10), token('goblin', 10, 11), token('fighter', 11, 11)]);
    const placement = defaultPlacement(b, spec(DAGGERS), 'wizard', [wizard, goblin, ally]);
    expect(templateCells(b, spec(DAGGERS), 'wizard', placement)).toEqual([{ x: 10, y: 11 }]);
  });

  it("starts an area cast for the caster's side, as Mass Cure Wounds, round its allies, away from its foes", () => {
    const b = board([token('wizard', 5, 10), token('fighter', 6, 10), token('goblin', 20, 10)]);
    const hit = covered(b, spec(MASS_CURE), defaultPlacement(b, spec(MASS_CURE), 'wizard', [wizard, ally, goblin], 'allies'));
    expect(hit).toEqual(new Set(['wizard', 'fighter']));
  });
});

describe("Guardian of Faith's reach round its Large guardian (PHB p.246; review 25 M4)", () => {
  const GUARDIAN = {
    rangeType: 'DISTANCE', rangeFeet: 30, targetTypes: [], noEffectOn: [], affectsOnly: [],
    area: { shape: 'SPHERE', sizeFeet: 10, origin: 'POINT', around: 'LARGE' },
  } as Targeting;

  it('covers every square within 10 feet of the 2x2 space at its intersection: 36 under every-5', () => {
    const b = board([token('wizard', 0)]);
    const guardian = spec(GUARDIAN);
    expect(guardian.around).toBe('LARGE');
    expect(templateCells(b, guardian, 'wizard', { x: 50, y: 50, direction: 0 })).toHaveLength(36);
    expect(templateCells(board([token('wizard', 0)], { diagonalRule: 'FIVE_TEN_FIVE' }), guardian, 'wizard',
      { x: 50, y: 50, direction: 0 })).toHaveLength(32);
    // Without it, a 10-foot circle on the point covers 12
    expect(templateCells(b, { ...guardian, around: null }, 'wizard', { x: 50, y: 50, direction: 0 })).toHaveLength(12);
  });

  it('draws a circle round the guardian reaching 10 feet past its space', () => {
    const outline = templateOutline(board([token('wizard', 0)]), spec(GUARDIAN), 'wizard', { x: 50, y: 50, direction: 0 });
    expect(outline).toMatchObject({ kind: 'circle', centre: { x: 50, y: 50 } });
    expect(outline?.kind === 'circle' && outline.radius).toBeGreaterThan(15);
  });
});

describe('a cube centred on its point (Erupting Earth, XGE p.155; review 25 L1)', () => {
  const ERUPTING_EARTH = {
    ...CUBE, rangeFeet: 120, area: { shape: 'CUBE', sizeFeet: 20, origin: 'POINT', centred: true },
  } as Targeting;
  const b = board([token('wizard', 0, 0)]);

  it('measures its range to its middle, half its side on from its origin the way it points', () => {
    const centred = spec(ERUPTING_EARTH);
    expect(centred.centred).toBe(true);
    expect(spec(CUBE).centred).toBeUndefined();
    // Near face 120 ft away pointing away: the middle is beyond 120 ft; pointing back, within it
    expect(beyondRange(b, centred, 'wizard', { x: 120, y: 2.5 }, 0)).toBe(true);
    expect(beyondRange(b, centred, 'wizard', { x: 120, y: 2.5 }, 180)).toBe(false);
    expect(beyondRange(b, spec(CUBE), 'wizard', { x: 55, y: 2.5 }, 0)).toBe(false);
  });

  it('moves by its middle: a tap puts its middle there, a drag of its body keeps it under the pointer', () => {
    const centred = spec(ERUPTING_EARTH);
    const placed = moveTo(b, centred, 'wizard', { x: 0, y: 0, direction: 0 }, { x: 50, y: 50 }, true)!;
    expect(placed).toEqual({ x: 40, y: 50, direction: 0 });
    expect(dragTo(b, centred, 'wizard', placed, { x: 45, y: 50 }, true)).toEqual({ x: 45, y: 50 });
    // Turned, it keeps its middle
    expect(rotateBy(b, centred, 'wizard', placed, 90)).toEqual({ x: 50, y: 40, direction: 90 });
  });
});

describe('affectedType (D246)', () => {
  it('affects only the types named, and one of no known type', () => {
    expect(affectedType(goblin, ['humanoid'])).toBe(true);
    expect(affectedType(wolf, ['humanoid'])).toBe(false);
    expect(affectedType(makeMockParticipant('x', 'Thing', 'MONSTER', { creatureType: null }), ['humanoid'])).toBe(true);
    expect(affectedType(wolf, [])).toBe(true);
  });
});

describe('describeArea', () => {
  it('names the shape and size, and which way a cone points', () => {
    expect(describeArea(spec(FIREBALL), null)).toBe('20-ft sphere');
    expect(describeArea(spec(BURNING_HANDS), { x: 0, y: 0, direction: 90 })).toBe('15-ft cone pointing 90°');
  });
});
