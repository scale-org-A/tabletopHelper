import { describe, expect, it } from 'vitest';
import { makeMockCondition, makeMockParticipant, makeMockSpellEffect } from '../test/mocks/handlers';
import type { Targeting } from '../types/combat';
import type { BattleMap, MapToken } from '../types/map';
import {
  ON_THE_MAP, burstAround, burstsOverEvery, canPick, chosenWithin, distanceBetween, furthestFeet, listed, mapBoard,
  riderBurst, targetVerdicts, type TargetRules,
} from './targetEligibility';
import { immuneAfterSave } from '../utils/monsterChoices';

const wizard = makeMockParticipant('wizard', 'Elminster', 'PLAYER', { allegiance: 'party', creatureType: 'humanoid' });
const fighter = makeMockParticipant('fighter', 'Bruenor', 'PLAYER', { allegiance: 'party', creatureType: 'humanoid' });
const goblin = makeMockParticipant('goblin', 'Goblin', 'MONSTER', { allegiance: 'monsters', creatureType: 'humanoid (goblinoid)' });
const orc = makeMockParticipant('orc', 'Orc', 'MONSTER', { allegiance: 'monsters', creatureType: 'humanoid (orc)' });
const zombie = makeMockParticipant('zombie', 'Zombie', 'MONSTER', { allegiance: 'monsters', creatureType: 'undead' });
const all = [wizard, fighter, goblin, orc, zombie];

const token = (participantId: string, x: number, y = 0, size: MapToken['size'] = 'MEDIUM'): MapToken =>
  ({ participantId, x, y, size, version: 1 });

function board(tokens: MapToken[]) {
  const map: BattleMap = {
    encounterId: 'enc-001', gridType: 'SQUARE', widthCells: 40, heightCells: 20, diagonalRule: 'EVERY_FIVE',
    coverageRule: 'CENTRE', cellSizePx: 70, offsetXPx: 0, offsetYPx: 0, version: 1, tokens,
  };
  return mapBoard(map);
}

const distance = (feet: number, long?: number): Targeting =>
  ({ rangeType: 'DISTANCE', rangeFeet: feet, longRangeFeet: long, targetTypes: [], affectsOnly: [], noEffectOn: [] });

function reasons(rules: TargetRules, selected: string[] = [], on = board([]), participants = all, actor = wizard) {
  const verdicts = targetVerdicts(actor, participants, selected, rules, on);
  return Object.fromEntries([...verdicts].map(([id, v]) => [id, v.reason]));
}

describe('targetVerdicts (D246)', () => {
  it('finds everyone eligible for an unrestricted spell, the caster included', () => {
    expect(reasons({})).toEqual({ wizard: null, fighter: null, goblin: null, orc: null, zombie: null });
  });

  it('refuses the dead, the banished and a creature out of reach', () => {
    const dead = { ...goblin, lifeState: 'DEAD' as const };
    const banished = { ...orc, activeConditions: [makeMockCondition('banished')] };
    const enclosed = { ...zombie, activeConditions: [makeMockCondition('enclosed')] };
    expect(reasons({}, [], null, [wizard, dead, banished, enclosed]))
      .toEqual({ wizard: null, goblin: 'Dead', orc: 'Banished', zombie: 'Out of reach' });
  });

  it("sides by the server's allegiance, so a monster on the party's side is an ally", () => {
    const summoned = makeMockParticipant('imp', 'Imp', 'MONSTER', { allegiance: 'party' });
    expect(reasons({ enemies: false }, [], null, [wizard, fighter, goblin, summoned]))
      .toEqual({ wizard: null, fighter: null, goblin: 'Not an ally', imp: null });
    expect(reasons({ allies: false, self: false }, [], null, [wizard, fighter, goblin, summoned]))
      .toEqual({ wizard: 'Not yourself', fighter: 'An ally', goblin: null, imp: 'An ally' });
  });

  it('allows only the caster for a Self spell', () => {
    expect(reasons({ selfOnly: true }, [], null, [wizard, fighter])).toEqual({ wizard: null, fighter: 'Self only' });
  });

  it('refuses the wrong creature type, and never one whose type is unknown', () => {
    const unknown = makeMockParticipant('horror', 'Horror', 'MONSTER', { creatureType: null });
    const holdPerson: Targeting = { ...distance(60), targetTypes: ['humanoid'] };
    expect(reasons({ targeting: holdPerson }, [], null, [wizard, goblin, zombie, unknown]))
      .toEqual({ wizard: null, goblin: null, zombie: 'Only humanoid', horror: null });
    const cure: Targeting = { rangeType: 'TOUCH', targetTypes: [], affectsOnly: [], noEffectOn: ['undead', 'construct'] };
    expect(reasons({ targeting: cure }, [], null, [wizard, zombie, unknown]))
      .toEqual({ wizard: null, zombie: 'No effect on undead', horror: null });
  });

  it('refuses one more past the target limit, but never one already chosen', () => {
    expect(reasons({ maxTargets: 1 }, ['goblin'])).toMatchObject({ goblin: null, orc: 'Target limit reached' });
  });

  it('measures range only with both tokens on the map', () => {
    const on = board([token('wizard', 0), token('goblin', 24), token('orc', 25)]);
    const verdicts = targetVerdicts(wizard, all, [], { targeting: distance(120) }, on);

    expect(verdicts.get('goblin')).toEqual({ eligible: true, reason: null, distance: 120 });
    expect(verdicts.get('orc')).toEqual({ eligible: false, reason: 'Out of range (125 ft)', distance: 125 });
    // Off the map, no verdict either way
    expect(verdicts.get('zombie')).toEqual({ eligible: true, reason: null, distance: null });
    expect(targetVerdicts(wizard, all, [], { targeting: distance(120) }, board([token('orc', 25)])).get('orc')?.reason)
      .toBeNull();
  });

  it('reaches as far as long range, a reach, a thrown weapon or a touch', () => {
    expect(furthestFeet(distance(150, 600))).toBe(600);
    expect(furthestFeet({ rangeType: 'REACH', reachFeet: 10, targetTypes: [], affectsOnly: [], noEffectOn: [] })).toBe(10);
    expect(furthestFeet({ rangeType: 'REACH', reachFeet: 5, rangeFeet: 20, longRangeFeet: 60, targetTypes: [], affectsOnly: [], noEffectOn: [] })).toBe(60);
    expect(furthestFeet({ rangeType: 'TOUCH', targetTypes: [], affectsOnly: [], noEffectOn: [] })).toBe(5);
    expect(furthestFeet({ rangeType: 'SIGHT', targetTypes: [], affectsOnly: [], noEffectOn: [] })).toBeNull();
  });

  it("measures Ice Knife's picked creature from its main target, not the caster (XGE p.157)", () => {
    const on = board([token('wizard', 0), token('goblin', 10), token('orc', 11), token('zombie', 13)]);
    const rules: TargetRules = { targeting: distance(60), split: { main: 1, pickedWithin: 5 } };
    const verdicts = targetVerdicts(wizard, all, ['goblin'], rules, on);

    // The orc is 55 ft from the caster but next to the goblin
    expect(verdicts.get('orc')).toMatchObject({ eligible: true, distance: 55 });
    expect(verdicts.get('zombie')?.reason).toBe('15 ft from the main target (5 ft)');
    // The main target is still measured from the caster
    expect(targetVerdicts(wizard, all, [], rules, board([token('wizard', 0), token('goblin', 13)])).get('goblin')?.reason)
      .toBe('Out of range (65 ft)');
  });

  it("measures each of Chaos Bolt's leaps from the creature before it (XGE p.151)", () => {
    const on = board([token('wizard', 0), token('goblin', 10), token('orc', 15), token('zombie', 22)]);
    const rules: TargetRules = { targeting: distance(120), split: { main: 1, pickedWithin: 30, chain: true } };

    expect(targetVerdicts(wizard, all, ['goblin', 'orc'], rules, on).get('zombie')?.reason)
      .toBe('35 ft from the last target (30 ft)');
    expect(targetVerdicts(wizard, all, ['goblin'], rules, on).get('orc')?.reason).toBeNull();
  });

  it("doesn't measure Hail of Thorns' picks, whose attack target isn't chosen here", () => {
    const on = board([token('wizard', 0), token('goblin', 30)]);
    expect(targetVerdicts(wizard, all, [], { targeting: distance(5), split: { main: 0, pickedWithin: 5 } }, on)
      .get('goblin')?.reason).toBeNull();
  });

  it("leaves an area spell's creatures to phase 4", () => {
    const fireball: Targeting = { ...distance(150), area: { shape: 'SPHERE', origin: 'POINT', sizeFeet: 20 } };
    expect(targetVerdicts(wizard, all, [], { targeting: fireball }, board([token('wizard', 0), token('goblin', 39)]))
      .get('goblin')?.reason).toBeNull();
  });

  it('is one pass over the participants, each measured once', () => {
    const crowd = Array.from({ length: 500 }, (_, i) => makeMockParticipant(`p${i}`, `P${i}`, 'MONSTER'));
    const on = board(crowd.map((p, i) => token(p.id, i % 40, Math.floor(i / 40))));
    const started = performance.now();
    const verdicts = targetVerdicts(crowd[0], crowd, [], { targeting: distance(60) }, on);
    expect(verdicts.size).toBe(500);
    // A wide margin, so a loaded CI runner doesn't fail it; a quadratic pass over 500 would still be far slower
    expect(performance.now() - started).toBeLessThan(1000);
  });
});

describe('canPick (D246)', () => {
  const refused = { eligible: false, reason: 'Dead', distance: null };

  it("lets a player choose only the eligible, and take back what's chosen", () => {
    expect(canPick({ eligible: true, reason: null, distance: null }, false, false)).toBe(true);
    expect(canPick(refused, false, false)).toBe(false);
    expect(canPick(refused, false, true)).toBe(true);
  });

  it('lets the DM choose anyone, as an override', () => {
    expect(canPick(refused, true, false)).toBe(true);
  });
});

describe('listed', () => {
  it('lists the caster first and everyone else in order, or only the caster for a Self spell', () => {
    expect(listed(wizard, [fighter, wizard, goblin], {}).map(p => p.id)).toEqual(['wizard', 'fighter', 'goblin']);
    expect(listed(wizard, all, { self: false }).map(p => p.id)).toEqual(['fighter', 'goblin', 'orc', 'zombie']);
    expect(listed(wizard, all, { selfOnly: true }).map(p => p.id)).toEqual(['wizard']);
  });
});

describe('distanceBetween', () => {
  it('measures from the nearest squares of a Large creature, and is null off the map', () => {
    const on = board([token('wizard', 0), token('goblin', 1, 1, 'LARGE')]);
    expect(distanceBetween(on, 'wizard', 'goblin')).toBe(5);
    expect(distanceBetween(on, 'wizard', 'orc')).toBeNull();
    expect(distanceBetween(null, 'wizard', 'goblin')).toBeNull();
  });
});

describe('the map\'s "Needs a map" rules (D246, phase 5)', () => {
  const sphere = (feet: number): Targeting => ({ ...distance(60), area: { shape: 'SPHERE', origin: 'POINT', sizeFeet: feet } });

  it('reads a split spell with an area as a burst over every creature, and one without as a choice', () => {
    expect(burstsOverEvery(sphere(5))).toBe(true);
    expect(burstsOverEvery(distance(5))).toBe(false);
    expect(burstsOverEvery(null)).toBe(false);
  });

  it("finds Ice Knife's burst: every creature within 5 ft of the main target, the caster too, not the dead", () => {
    const on = board([token('wizard', 9), token('goblin', 10), token('orc', 11, 1), token('zombie', 13), token('fighter', 30)]);
    const dead = { ...fighter, lifeState: 'DEAD' as const };
    expect(burstAround(on, all, ['goblin'], 5).map(p => p.id)).toEqual(['wizard', 'orc']);
    expect(burstAround(on, [wizard, dead, goblin, orc, zombie], ['goblin'], 10).map(p => p.id))
      .toEqual(['wizard', 'orc']);
    expect(burstAround(on, all, ['goblin'], 15).map(p => p.id)).toEqual(['wizard', 'orc', 'zombie']);
  });

  it('finds no burst with no map or the main target off it', () => {
    expect(burstAround(null, all, ['goblin'], 5)).toEqual([]);
    expect(burstAround(board([token('orc', 1)]), all, ['goblin'], 5)).toEqual([]);
  });

  it('counts a Large creature from its nearest square', () => {
    const on = board([token('goblin', 10), token('orc', 12, 0, 'LARGE'), token('zombie', 11, 0, 'LARGE')]);
    expect(burstAround(on, all, ['goblin'], 5).map(p => p.id)).toEqual(['zombie']);
  });

  it("refuses a player's pick on the map for Hail of Thorns, which the map finds when it hits, and lets the DM override", () => {
    const on = board([token('wizard', 0), token('goblin', 10)]);
    const verdicts = targetVerdicts(wizard, all, [],
      { self: false, split: { main: 0, pickedWithin: 5, every: true } }, on);
    expect(verdicts.get('goblin')?.reason).toBe(ON_THE_MAP);
    expect(verdicts.get('orc')?.reason).toBeNull();
    expect(canPick(verdicts.get('goblin'), false, false)).toBe(false);
    expect(canPick(verdicts.get('goblin'), true, false)).toBe(true);
    // without every, as before, nothing is measured
    expect(targetVerdicts(wizard, all, [], { split: { main: 0, pickedWithin: 5 } }, on).get('goblin')?.reason).toBeNull();
  });

  it("chooses Frightful Presence's hostile creatures within its range, leaving out allies, the immune and the unplaced", () => {
    const dragon = makeMockParticipant('dragon', 'Adult Red Dragon', 'MONSTER', {
      allegiance: 'monsters', activeEffects: [makeMockSpellEffect("Adult Red Dragon's Frightful Presence (immunity)",
        { affectedIds: ['fighter'] })],
    });
    const cleric = makeMockParticipant('cleric', 'Cleric', 'PLAYER', { allegiance: 'party' });
    const everyone = [dragon, wizard, fighter, cleric, goblin];
    const on = board([token('dragon', 0), token('wizard', 24), token('fighter', 2), token('goblin', 1), token('cleric', 25)]);
    const immune = (p: typeof wizard) => immuneAfterSave(dragon, 'Frightful Presence', p);
    expect(chosenWithin(dragon, everyone, on, 120, immune)).toEqual(['wizard']);
    expect(chosenWithin(dragon, everyone, on, 125, immune)).toEqual(['wizard', 'cleric']);
    expect(chosenWithin(dragon, everyone, on, 120)).toEqual(['wizard', 'fighter']);
    expect(chosenWithin(dragon, everyone, board([token('wizard', 1)]), 120)).toEqual([]);
    expect(chosenWithin(dragon, everyone, null, 120)).toEqual([]);
  });

  it("finds the Hail of Thorns or Lightning Arrow waiting on the attacker's next ranged attack", () => {
    const ranger = makeMockParticipant('ranger', 'Ranger', 'PLAYER', { activeEffects: [makeMockSpellEffect('Lightning Arrow')] });
    expect(riderBurst(ranger)).toEqual({ spell: 'Lightning Arrow', feet: 10, onHit: false });
    expect(riderBurst({ ...ranger, activeEffects: [makeMockSpellEffect('Hail of Thorns')] }))
      .toEqual({ spell: 'Hail of Thorns', feet: 5, onHit: true });
    expect(riderBurst(wizard)).toBeNull();
  });
});
