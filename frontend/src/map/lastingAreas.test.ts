import { describe, it, expect } from 'vitest';
import { makeMockParticipant, makeMockSpellEffect } from '../test/mocks/handlers';
import type { BattleMap, MapToken } from '../types/map';
import type { LastingArea } from '../types/encounter';
import { lastingAreaViews, lastingSpec, lastingTargeting, movableArea, placementOf } from './lastingAreas';
import { mapBoard, type MapBoard } from './targetEligibility';
import { areaSpec } from './areaTemplate';

const token = (participantId: string, x: number, y: number): MapToken =>
  ({ participantId, x, y, size: 'MEDIUM', version: 1 });

function board(tokens: MapToken[]): MapBoard {
  const map: BattleMap = {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 50, offsetXPx: 0, offsetYPx: 0, version: 1, tokens,
  };
  return mapBoard(map)!;
}

const BEAM: LastingArea = {
  shape: 'CYLINDER', origin: 'POINT', sizeFeet: 5, unaffectedIds: [], placement: { x: 52.5, y: 27.5, direction: 0 },
};
const GUARDIANS: LastingArea = { shape: 'SPHERE', origin: 'SELF', sizeFeet: 15, unaffectedIds: ['cleric'] };

const druid = makeMockParticipant('druid', 'Mira', 'PLAYER', {
  activeEffects: [makeMockSpellEffect('Moonbeam', { area: BEAM }), makeMockSpellEffect('Bless')],
});
const cleric = makeMockParticipant('cleric', 'Tuck', 'PLAYER', {
  activeEffects: [makeMockSpellEffect('Spirit Guardians', { area: GUARDIANS })],
});

describe('lasting areas on the Battle Map (D246, phase 5)', () => {
  it("draws each Spell Effect's area that has a place, labelled with its spell and caster", () => {
    const views = lastingAreaViews(board([token('druid', 0, 0), token('cleric', 20, 10)]), [druid, cleric]);

    expect(views.map(v => v.label)).toEqual(['Moonbeam (Mira)', 'Spirit Guardians (Tuck)']);
    const beam = views[0];
    // The 5-foot cylinder round the middle of square (10, 5) covers it and its four neighbours by their middles
    expect(beam.cells).toContainEqual({ x: 10, y: 5 });
    expect(beam.outline).toEqual({ kind: 'circle', centre: { x: 52.5, y: 27.5 }, radius: 5 });
    // Its label hangs above the beam's top edge, clear of the token in the middle
    expect(beam.labelAt).toEqual({ x: 52.5, y: 22.5 });
    // Spirit Guardians surrounds its caster wherever the caster's token is
    const spirits = views[1];
    expect(spirits.cells).toContainEqual({ x: 23, y: 10 });
    expect(spirits.cells).not.toContainEqual({ x: 24, y: 10 });
  });

  it('draws nothing without a map, for an area with no place yet, or for a Self area whose caster is off the map', () => {
    expect(lastingAreaViews(null, [druid, cleric])).toEqual([]);
    const unplaced = makeMockParticipant('druid', 'Mira', 'PLAYER', {
      activeEffects: [makeMockSpellEffect('Moonbeam', { area: { ...BEAM, placement: null } })],
    });
    expect(lastingAreaViews(board([token('druid', 0, 0)]), [unplaced, cleric])).toEqual([]);
  });

  it("follows the caster's token: the cells are worked out again from the new board", () => {
    const before = lastingAreaViews(board([token('cleric', 20, 10)]), [cleric])[0];
    const after = lastingAreaViews(board([token('cleric', 25, 10)]), [cleric])[0];
    expect(before.cells).toContainEqual({ x: 17, y: 10 });
    expect(after.cells).not.toContainEqual({ x: 17, y: 10 });
    expect(after.cells).toContainEqual({ x: 28, y: 10 });
  });

  it('reads a lasting area as a template with no range, which only an area on a point moves', () => {
    expect(lastingSpec(BEAM)).toMatchObject({ shape: 'CYLINDER', self: false, round: true, rangeFeet: null });
    expect(areaSpec(lastingTargeting(BEAM))).toMatchObject({ shape: 'CYLINDER', sizeFeet: 5, self: false, rangeFeet: null });
    expect(placementOf(GUARDIANS)).toEqual({ x: 0, y: 0, direction: 0 });
    expect(movableArea(makeMockSpellEffect('Moonbeam', { area: BEAM }))).toBe(true);
    expect(movableArea(makeMockSpellEffect('Spirit Guardians', { area: GUARDIANS }))).toBe(false);
    expect(movableArea(makeMockSpellEffect('Bless'))).toBe(false);
  });
});
