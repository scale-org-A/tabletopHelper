import { describe, it, expect } from 'vitest';
import { monsterDetails, monsterLabel } from './monsterLabels';

describe('monsterLabel', () => {
  it("adds the challenge rating and source to the monster's name", () => {
    expect(monsterLabel({ name: 'Hobgoblin Devastator', challengeRating: '4', source: 'VGM' }))
      .toBe('Hobgoblin Devastator (CR 4, VGM)');
    expect(monsterDetails({ name: 'Goblin', challengeRating: '1/4', source: 'MM' })).toEqual(['CR 1/4', 'MM']);
  });

  it('leaves out what the monster lacks', () => {
    expect(monsterLabel({ name: 'Homebrew Thing', challengeRating: null, source: 'MM' })).toBe('Homebrew Thing (MM)');
    expect(monsterLabel({ name: 'Homebrew Thing', challengeRating: '2', source: '' })).toBe('Homebrew Thing (CR 2)');
    expect(monsterLabel({ name: 'Homebrew Thing' })).toBe('Homebrew Thing');
  });
});
