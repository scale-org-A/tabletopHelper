import type { CombatLogEntry, CombatLogUpdate } from '../types/combat';

/**
 * The log after a combat log message (D246): the whole log it carries when `from` is 0, the copy held with its
 * entries appended when the copy holds exactly `from` entries, and null when the copy is missing or a different
 * length, which means a message was missed and the log must load again.
 */
export function applyLogUpdate(held: CombatLogEntry[] | undefined, update: CombatLogUpdate): CombatLogEntry[] | null {
  if (update.from === 0) return update.entries;
  if (held === undefined || held.length !== update.from) return null;
  // An empty append keeps the held array itself, so nothing that reads the log renders again
  return update.entries.length === 0 ? held : [...held, ...update.entries];
}
