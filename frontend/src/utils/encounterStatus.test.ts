import { describe, it, expect } from 'vitest';
import { roundLine, turnsUnderway } from './encounterStatus';

describe('roundLine', () => {
  it('gives the round while the fight is Active or Paused', () => {
    expect(roundLine('ACTIVE', 2)).toBe('Round 2');
    expect(roundLine('PAUSED', 4)).toBe('Round 4');
  });

  it("says a fight being prepared hasn't started, and a Completed one the round it ended in", () => {
    expect(roundLine('PREPARING', 1)).toBe("The fight hasn't started yet");
    expect(roundLine('COMPLETED', 5)).toBe('Ended in round 5');
  });
});

describe('turnsUnderway', () => {
  it('is true only while the fight is Active or Paused', () => {
    expect(turnsUnderway('ACTIVE')).toBe(true);
    expect(turnsUnderway('PAUSED')).toBe(true);
    expect(turnsUnderway('PREPARING')).toBe(false);
    expect(turnsUnderway('COMPLETED')).toBe(false);
  });
});
