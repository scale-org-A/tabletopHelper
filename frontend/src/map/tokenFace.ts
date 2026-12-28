import type { MapToken } from '../types/map';
import type { EncounterParticipant } from '../types/encounter';
import { getClassColour, getMonsterColour } from '../utils/classColours';
import { classIconUrl, creatureIconUrl } from './tokenIcons';

/** The fill of a creature on the party's side that isn't a player character, such as a companion or a summon. */
const ALLY_COLOUR = 'var(--color-buff)';

/** What a token shows (D246): an uploaded image, or an icon over a filled circle; both have the fill behind them. */
export interface TokenFace {
  /** A player character's token image or a monster's picture, drawn clipped to the circle; null for an icon. */
  imageUrl: string | null;
  /** The icon drawn over the fill when there is no image, or while it loads. */
  iconUrl: string;
  /** The circle's colour, as a theme colour the canvas resolves. */
  fill: string;
}

/**
 * A token's face: a player character's token image, or else its main class's icon on that class's colour; any other
 * creature's picture, which the DM sets for a bestiary monster in the campaign, or else its type icon, on the monster
 * colour, or the party's colour for one a player controls, so the sides still read apart as they did before tokens
 * had icons.
 */
export function tokenFace(token: MapToken, participant: EncounterParticipant): TokenFace {
  if (participant.participantType === 'PLAYER') {
    const className = token.characterClass ?? participant.characterClass;
    return { imageUrl: token.imageUrl ?? null, iconUrl: classIconUrl(className), fill: getClassColour(className) };
  }
  return {
    imageUrl: token.imageUrl ?? null,
    iconUrl: creatureIconUrl(token.creatureType),
    fill: participant.controlledByUserId ? ALLY_COLOUR : getMonsterColour(),
  };
}
