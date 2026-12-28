import type { PlayerCharacter } from '../types/character';

/**
 * A character's main class (D246), whose icon and colour its default token shows: the class it has the most levels in,
 * and of two with as many, the one it took first, as the server works it out for the Battle Map. A character with no
 * class entries has the class it was created with.
 */
export function mainClass(character: Pick<PlayerCharacter, 'multiclassEntries' | 'className' | 'characterClass'>): string | null {
  let main: { className?: string | null; level: number } | null = null;
  // In the order they were taken, so a later class must have more levels to take its place
  for (const entry of character.multiclassEntries ?? []) {
    if (entry.className && (main === null || entry.level > main.level)) main = entry;
  }
  return main?.className ?? character.className ?? character.characterClass ?? null;
}
