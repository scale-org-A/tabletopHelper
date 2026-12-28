import type { CreatureType } from '../types/map';
import credits from '../assets/token-icons/credits.json';

/**
 * The default tokens' icons (D246): one for each class's default token and each of the fourteen creature types, and a
 * plain one for anything else. They are game-icons.net's, under CC BY 3.0, white on transparent, and credited on the
 * Credits page from credits.json.
 */
const ICONS = import.meta.glob<string>('../assets/token-icons/*.svg', { eager: true, query: '?url', import: 'default' });

function icon(file: string): string {
  return ICONS[`../assets/token-icons/${file}`];
}

const CLASSES = new Set([
  'artificer', 'barbarian', 'bard', 'cleric', 'druid', 'fighter', 'monk', 'paladin', 'ranger', 'rogue', 'sorcerer',
  'warlock', 'wizard',
]);

export const FALLBACK_ICON = icon('fallback.svg');

/** A class's icon, by its name (as "Wizard" or "Wizard / Fighter"), or the plain icon for one without. */
export function classIconUrl(className: string | null | undefined): string {
  const key = className?.split('/')[0].trim().toLowerCase();
  return key && CLASSES.has(key) ? icon(`class-${key}.svg`) : FALLBACK_ICON;
}

/** A creature type's icon, or the plain icon for a creature of none of the fourteen. */
export function creatureIconUrl(type: CreatureType | null | undefined): string {
  return type ? icon(`type-${type.toLowerCase()}.svg`) ?? FALLBACK_ICON : FALLBACK_ICON;
}

/** One icon's credit, as the CC BY 3.0 licence asks: its title, its author and its page on game-icons.net. */
export interface IconCredit {
  file: string;
  icon: string;
  title: string;
  author: string;
  authorSlug: string;
  url: string;
}

export const ICON_CREDITS: readonly IconCredit[] = credits;
