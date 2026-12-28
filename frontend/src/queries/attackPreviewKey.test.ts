import { describe, expect, it } from 'vitest';
import type { BattleMap, MapToken } from '../types/map';
import { mapBoard } from '../map/targetEligibility';
import { nearTarget } from './encounters';

const token = (participantId: string, x: number, y = 0): MapToken => ({ participantId, x, y, size: 'MEDIUM' });

function board(tokens: MapToken[]) {
  const map: BattleMap = {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 20, heightCells: 5, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, tokens,
  };
  return mapBoard(map);
}

describe("the attack preview's map key (review 25 M3)", () => {
  it('names only the creatures within 5 ft of the target, so a move elsewhere keeps the key', () => {
    const before = nearTarget(board([token('wolf', 0), token('gimli', 1), token('pony', 2), token('elf', 10)]), 'gimli');
    const elfMoved = nearTarget(board([token('wolf', 0), token('gimli', 1), token('pony', 2), token('elf', 14)]), 'gimli');

    expect(before).toBe('pony,wolf');
    expect(elfMoved).toBe(before);
  });

  it('changes when a creature steps within 5 ft of the target, as Pack Tactics measures (MM p.216)', () => {
    const away = nearTarget(board([token('wolf', 0), token('gimli', 2), token('wolf2', 6)]), 'gimli');
    const beside = nearTarget(board([token('wolf', 0), token('gimli', 2), token('wolf2', 3, 1)]), 'gimli');

    expect(away).toBe('');
    expect(beside).toBe('wolf2');
  });

  it('is "off" for a target off the map, and empty with no map', () => {
    expect(nearTarget(board([token('wolf', 0)]), 'gimli')).toBe('off');
    expect(nearTarget(null, 'gimli')).toBe('');
  });
});
