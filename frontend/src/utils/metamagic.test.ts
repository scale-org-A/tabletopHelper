import { describe, it, expect } from 'vitest';
import type { MetamagicOption, Targeting } from '../types/combat';
import {
  METAMAGIC_TEXT, chosenCost, creationCost, distantTargeting, expendableLevels, metamagicBlock, metamagicCombines,
  metamagicCost, slotsLeft, slotTotal,
} from './metamagic';

const twinned: MetamagicOption = {
  option: 'TWINNED', name: 'Twinned Spell', cost: 2, costIsCastLevel: true, maxCastLevel: 2, ineligibleReason: null,
};
const quickened: MetamagicOption = {
  option: 'QUICKENED', name: 'Quickened Spell', cost: 2, costIsCastLevel: false, maxCastLevel: null,
  ineligibleReason: null,
};
const empowered: MetamagicOption = {
  option: 'EMPOWERED', name: 'Empowered Spell', cost: 1, costIsCastLevel: false, maxCastLevel: null,
  ineligibleReason: null,
};

describe('metamagic', () => {
  it('creates slots by the Creating Spell Slots table, no higher than 5th (PHB p.101)', () => {
    expect([1, 2, 3, 4, 5].map(creationCost)).toEqual([2, 3, 5, 6, 7]);
    expect(creationCost(6)).toBeNull();
    expect(creationCost(0)).toBeNull();
  });

  it('counts created slots with the level, and lists the levels with one left to expend', () => {
    expect(slotTotal({ max: 2, used: 1, created: 1 })).toBe(3);
    expect(slotsLeft({ max: 2, used: 1, created: 1 })).toBe(2);
    expect(slotsLeft({ max: 2, used: 2 })).toBe(0);
    expect(expendableLevels({
      '1': { max: 4, used: 4 }, '3': { max: 0, used: 0, created: 1 }, pact_2: { max: 2, used: 0 },
    })).toEqual([2, 3]);
  });

  it("costs Twinned Spell the cast level, 1 for a cantrip, and blocks it above a target-scaling spell's own level", () => {
    expect(metamagicCost(twinned, 0)).toBe(1);
    expect(metamagicCost(twinned, 4)).toBe(4);
    expect(metamagicCost(quickened, 5)).toBe(2);
    expect(metamagicBlock(twinned, 2)).toBeNull();
    expect(metamagicBlock(twinned, 3)).toMatch(/can't target more than one creature/);
    expect(metamagicBlock({ ...quickened, ineligibleReason: 'Quickened Spell needs a casting time of 1 action' }, 1))
      .toBe('Quickened Spell needs a casting time of 1 action');
    expect(chosenCost([twinned, quickened, empowered], ['TWINNED', 'EMPOWERED'], 2)).toBe(3);
  });

  it('allows one option per spell, and Empowered Spell with another (PHB p.102)', () => {
    expect(metamagicCombines('QUICKENED', [])).toBe(true);
    expect(metamagicCombines('EMPOWERED', ['QUICKENED'])).toBe(true);
    expect(metamagicCombines('QUICKENED', ['EMPOWERED'])).toBe(true);
    expect(metamagicCombines('TWINNED', ['QUICKENED'])).toBe(false);
  });
});

describe('distantTargeting (Distant Spell, PHB p.102; review 25 rules H1)', () => {
  it("says the app applies the longer range, not the DM (review 25 recheck L-N5)", () => {
    expect(METAMAGIC_TEXT.DISTANT).not.toMatch(/DM/);
    expect(METAMAGIC_TEXT.DISTANT).toMatch(/checked at the cast/);
  });

  const base = { targetTypes: [], noEffectOn: [], affectsOnly: [] };

  it("doubles a ranged spell's range, the server's range for this caster, as Spell Sniper's Fire Bolt's 240 ft", () => {
    expect(distantTargeting({ ...base, rangeType: 'DISTANCE', rangeFeet: 240 } as Targeting)).toMatchObject({ rangeFeet: 480 });
  });

  it("doubles the range of an area's point of origin, as Fireball's 150 ft", () => {
    const fireball = { ...base, rangeType: 'DISTANCE', rangeFeet: 150, area: { shape: 'SPHERE', sizeFeet: 20, origin: 'POINT' } } as Targeting;
    expect(distantTargeting(fireball)).toMatchObject({ rangeFeet: 300, area: { sizeFeet: 20 } });
  });

  it('makes a touch spell reach 30 ft', () => {
    expect(distantTargeting({ ...base, rangeType: 'TOUCH' } as Targeting)).toMatchObject({ rangeType: 'DISTANCE', rangeFeet: 30 });
  });

  it('leaves a Self spell as it is', () => {
    const burningHands = { ...base, rangeType: 'SELF', area: { shape: 'CONE', sizeFeet: 15, origin: 'SELF' } } as Targeting;
    expect(distantTargeting(burningHands)).toBe(burningHands);
    expect(distantTargeting(null)).toBeNull();
  });
});

