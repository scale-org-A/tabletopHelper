import { describe, expect, it } from 'vitest';
import { tokenFace } from './tokenFace';
import { classIconUrl, creatureIconUrl, FALLBACK_ICON, ICON_CREDITS } from './tokenIcons';
import type { MapToken } from '../types/map';
import type { EncounterParticipant } from '../types/encounter';

// Every icon by its file, as Vite serves it (small ones inline), to check each name finds its own
const FILES = import.meta.glob<string>('../assets/token-icons/*.svg', { eager: true, query: '?url', import: 'default' });
const file = (name: string) => FILES[`../assets/token-icons/${name}.svg`];

const token = (look: Partial<MapToken> = {}): MapToken =>
  ({ participantId: 'p1', x: 0, y: 0, size: 'MEDIUM', ...look }) as MapToken;
const participant = (fields: Partial<EncounterParticipant>): EncounterParticipant =>
  ({ id: 'p1', displayName: 'Aria', participantType: 'PLAYER', ...fields }) as EncounterParticipant;

describe('token icons', () => {
  it('has an icon for each class, the Artificer included, and the plain icon for anything else', () => {
    for (const name of ['Barbarian', 'Bard', 'Cleric', 'Druid', 'Fighter', 'Monk', 'Paladin', 'Ranger', 'Rogue',
      'Sorcerer', 'Warlock', 'Wizard', 'Artificer']) {
      expect(classIconUrl(name)).toBe(file(`class-${name.toLowerCase()}`));
    }
    expect(new Set(Object.values(FILES)).size).toBe(28);
    expect(classIconUrl('Wizard / Fighter')).toBe(file('class-wizard'));
    expect(classIconUrl('Mystic')).toBe(FALLBACK_ICON);
    expect(classIconUrl(null)).toBe(FALLBACK_ICON);
  });

  it('has an icon for each of the fourteen creature types, and the plain icon for none', () => {
    for (const type of ['ABERRATION', 'BEAST', 'CELESTIAL', 'CONSTRUCT', 'DRAGON', 'ELEMENTAL', 'FEY', 'FIEND', 'GIANT',
      'HUMANOID', 'MONSTROSITY', 'OOZE', 'PLANT', 'UNDEAD'] as const) {
      expect(creatureIconUrl(type)).toBe(file(`type-${type.toLowerCase()}`));
    }
    expect(creatureIconUrl(null)).toBe(FALLBACK_ICON);
    expect(FALLBACK_ICON).toBe(file('fallback'));
  });

  it('credits every icon file, with its author and its page on game-icons.net', () => {
    expect(ICON_CREDITS).toHaveLength(28);
    for (const credit of ICON_CREDITS) {
      expect(credit.author).not.toBe('');
      expect(credit.url).toMatch(/^https:\/\/game-icons\.net\/1x1\/[a-z-]+\/[a-z0-9-]+\.html$/);
    }
  });
});

describe('tokenFace', () => {
  it("shows a character's token image, with its class colour behind", () => {
    const face = tokenFace(token({ imageUrl: '/api/images/abc', characterClass: 'Wizard' }), participant({}));
    expect(face.imageUrl).toBe('/api/images/abc');
    expect(face.fill).toBe('var(--color-cls-wizard)');
  });

  it("shows a character without one its main class's icon on its colour", () => {
    const face = tokenFace(token({ characterClass: 'Rogue' }), participant({ characterClass: 'Fighter' }));
    expect(face.imageUrl).toBeNull();
    expect(face.iconUrl).toBe(file('class-rogue'));
    expect(face.fill).toBe('var(--color-cls-rogue)');
  });

  it("shows a monster its creature type's icon on the monster colour, and a companion on the party's", () => {
    const goblin = tokenFace(token({ creatureType: 'HUMANOID' }), participant({ participantType: 'MONSTER' }));
    expect(goblin.iconUrl).toBe(file('type-humanoid'));
    expect(goblin.fill).toBe('var(--color-monster)');
    const wolf = tokenFace(token({ creatureType: 'BEAST' }),
      participant({ participantType: 'COMPANION', controlledByUserId: 'u1' }));
    expect(wolf.iconUrl).toBe(file('type-beast'));
    expect(wolf.fill).toBe('var(--color-buff)');
    expect(tokenFace(token(), participant({ participantType: 'MONSTER' })).iconUrl).toBe(FALLBACK_ICON);
    expect(goblin.imageUrl).toBeNull();
  });

  it("shows a monster the DM's picture for it, with its type's icon kept while the picture loads", () => {
    const goblin = tokenFace(token({ creatureType: 'HUMANOID', imageUrl: '/api/images/goblin' }),
      participant({ participantType: 'MONSTER' }));
    expect(goblin.imageUrl).toBe('/api/images/goblin');
    expect(goblin.iconUrl).toBe(file('type-humanoid'));
    expect(goblin.fill).toBe('var(--color-monster)');
  });
});
