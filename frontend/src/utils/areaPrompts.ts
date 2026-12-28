// The DM's Battle Map prompts in words (D246, phase 5).
import type { AreaPrompt } from '../types/encounter';

type AuraEffect = NonNullable<AreaPrompt['effect']>;

export const SPELL_TRIGGERS: readonly string[] = ['ENTER', 'START_OF_TURN', 'END_OF_TURN'];

function list(names: string[]): string {
  if (names.length <= 1) return names[0] ?? 'nobody';
  return `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`;
}

/**
 * A creature's turn starting or ending somewhere, as the log names any creature, a player character included: "Oren
 * Vale's turn started in", or for several "Goblin and Orc ended a turn in".
 */
function turnIn(prompt: AreaPrompt, creatures: string, verb: 'started' | 'ended'): string {
  return prompt.creatureIds.length === 1 ? `${creatures}'s turn ${verb} in` : `${creatures} ${verb} a turn in`;
}

/** What reached whom, in a line: "Goblin's turn started in Moonbeam (Mira)". */
export function promptLine(prompt: AreaPrompt, names: ReadonlyMap<string, string>): string {
  const source = names.get(prompt.sourceId) ?? 'A hidden creature';
  const creatures = list(prompt.creatureIds.map(id => names.get(id) ?? 'a creature'));
  if (prompt.kind === 'SPELL_AREA') {
    const where = `${prompt.name} (${source})`;
    const moved = prompt.uses && prompt.uses > 1 ? `, ${prompt.uses * 5} ft` : '';
    if (prompt.moment === 'ENTER') return `${creatures} entered ${where}${moved}`;
    if (prompt.moment === 'START_OF_TURN') return `${turnIn(prompt, creatures, 'started')} ${where}`;
    return `${turnIn(prompt, creatures, 'ended')} ${where}`;
  }
  if (prompt.kind === 'DEATH') return `${source} died: ${prompt.name} reaches ${creatures}`;
  if (prompt.kind === 'TOUCH') return `${creatures} hit ${source} in melee: ${prompt.name}`;
  if (prompt.moment === 'SOURCE_TURN_START') return `${source}'s ${prompt.name} at the start of its turn: ${creatures}`;
  if (prompt.moment === 'END_OF_TURN') return `${turnIn(prompt, creatures, 'ended')} ${source}'s ${prompt.name}`;
  return `${turnIn(prompt, creatures, 'started')} ${source}'s ${prompt.name}`;
}

/** What one click applies for an aura, a death or a touch: "DC 10 CON save; 3d6 fire, half on a save; poisoned". */
export function effectLine(effect: AuraEffect): string {
  const parts: string[] = [];
  if (effect.saveAbility && effect.saveDc != null) parts.push(`DC ${effect.saveDc} ${effect.saveAbility} save`);
  if (effect.damageDice) {
    parts.push(`${effect.damageDice}${effect.damageType ? ` ${effect.damageType.toLowerCase()}` : ''}`
      + (effect.halfOnSave ? ', half on a save' : ''));
  }
  if (effect.conditions.length > 0) {
    parts.push(effect.conditions.map(c => c.toLowerCase()).join(', ')
      + (effect.untilNextTurnStart ? ' until the start of its next turn' : ''));
  }
  return parts.join('; ');
}
