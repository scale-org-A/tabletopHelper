import type { EncounterStatus } from '../types/encounter';

/**
 * The line under an encounter's name on both session pages. Only a fight that has started has a round; a Paused
 * fight keeps its round, since each page already says it is paused, and a Completed one says when it ended.
 */
export function roundLine(status: EncounterStatus, roundNumber: number): string {
  switch (status) {
    case 'PREPARING': return "The fight hasn't started yet";
    case 'COMPLETED': return `Ended in round ${roundNumber}`;
    default: return `Round ${roundNumber}`;
  }
}

/**
 * Whether the turn order has a turn under way: while the fight is Active or Paused. Before the start and after the end
 * no creature's turn is marked, whatever the stored turn index says.
 */
export function turnsUnderway(status: EncounterStatus): boolean {
  return status === 'ACTIVE' || status === 'PAUSED';
}
