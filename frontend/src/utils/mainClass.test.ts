import { describe, expect, it } from 'vitest';
import { mainClass } from './mainClass';

const entry = (className: string, level: number) => ({ classId: className, className, level });

describe('mainClass', () => {
  it('is the class with the most levels, though taken later', () => {
    expect(mainClass({ multiclassEntries: [entry('Fighter', 2), entry('Wizard', 5)], className: 'Fighter' }))
      .toBe('Wizard');
  });

  it('is the class taken first of two with as many levels', () => {
    expect(mainClass({ multiclassEntries: [entry('Rogue', 3), entry('Warlock', 3)], className: 'Rogue' })).toBe('Rogue');
  });

  it('is the class created with when there are no class entries', () => {
    expect(mainClass({ multiclassEntries: [], className: 'Druid' })).toBe('Druid');
    expect(mainClass({ multiclassEntries: null, characterClass: 'Monk' })).toBe('Monk');
    expect(mainClass({})).toBeNull();
  });
});
