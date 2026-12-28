import { describe, expect, it } from 'vitest';
import { makeMockLogEntry } from '../test/mocks/handlers';
import { applyLogUpdate } from './combatLogUpdates';

const first = makeMockLogEntry('log-1', 'Aria hits Goblin');
const second = makeMockLogEntry('log-2', 'Goblin misses Aria');
const third = makeMockLogEntry('log-3', 'Aria hits Goblin again');

describe('applyLogUpdate', () => {
  it('replaces the copy with a whole log', () => {
    expect(applyLogUpdate([first, second], { from: 0, entries: [third] })).toEqual([third]);
  });

  it('takes a whole log when nothing is held yet', () => {
    expect(applyLogUpdate(undefined, { from: 0, entries: [first] })).toEqual([first]);
  });

  it('appends new entries to a copy of exactly the length they follow', () => {
    expect(applyLogUpdate([first, second], { from: 2, entries: [third] })).toEqual([first, second, third]);
  });

  it('asks for a reload when the copy is shorter than the update expects, as after a missed message', () => {
    expect(applyLogUpdate([first], { from: 2, entries: [third] })).toBeNull();
  });

  it('asks for a reload when the copy is longer than the update expects', () => {
    expect(applyLogUpdate([first, second, third], { from: 2, entries: [third] })).toBeNull();
  });

  it('asks for a reload when an append arrives before any log has loaded', () => {
    expect(applyLogUpdate(undefined, { from: 1, entries: [second] })).toBeNull();
  });

  it('keeps the held array itself for an empty append', () => {
    const held = [first, second];
    expect(applyLogUpdate(held, { from: 2, entries: [] })).toBe(held);
  });

  it('takes an empty whole log as an empty log', () => {
    expect(applyLogUpdate([first], { from: 0, entries: [] })).toEqual([]);
  });
});
