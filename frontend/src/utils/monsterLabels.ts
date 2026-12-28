import type { Monster } from '../types/monster';

type Labelled = Pick<Monster, 'name' | 'challengeRating' | 'source'>;

/**
 * What tells a bestiary monster from another of the same name, as the two Hobgoblin Devastators: its challenge
 * rating, as the bestiary writes it ("1/4"), and its source's abbreviation, as the stat block shows it.
 */
export function monsterDetails(monster: Labelled): string[] {
  return [
    monster.challengeRating ? `CR ${monster.challengeRating}` : null,
    monster.source || null,
  ].filter((part): part is string => part != null);
}

/** The monster's name with its details, for an accessible name that is unique in a list of search results. */
export function monsterLabel(monster: Labelled): string {
  const details = monsterDetails(monster);
  return details.length > 0 ? `${monster.name} (${details.join(', ')})` : monster.name;
}
