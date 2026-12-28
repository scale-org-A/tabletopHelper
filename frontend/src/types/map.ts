import type { Schemas } from '../api/schema';

/** An encounter's Battle Map as the user's view sees it (D246). */
export type BattleMap = Omit<Schemas['BattleMapResponse'], 'tokens'> & { tokens: MapToken[] };

/**
 * A participant's token on the Battle Map: its anchor cell, size and, for a Tiny creature, quarter; and what it is drawn
 * with (D246): a player character's token image or else its main class, another creature's type.
 */
export type MapToken = Schemas['MapTokenResponse'];

/** The 2014 Monster Manual's fourteen creature types, each with its own token icon (D246). */
export type CreatureType = NonNullable<MapToken['creatureType']>;

/** Opens or changes a Battle Map; DM only. */
export type MapSettings = Schemas['MapSettingsRequest'];

export type GridType = BattleMap['gridType'];
export type DiagonalRule = BattleMap['diagonalRule'];
export type CoverageRule = BattleMap['coverageRule'];
export type CreatureSize = MapToken['size'];

/** An uploaded image, served at its content-hash URL. */
export type ImageAsset = Schemas['ImageResponse'];

/**
 * A message on a Battle Map topic (D246). It goes only over the WebSocket, so it isn't in the OpenAPI spec and is
 * written here by hand, after the backend's MapMessage. A topic's messages arrive in the order the changes were made.
 * `version` counts the map's changes and is on the DM's topic only, since on the players' it would count hidden
 * changes too (D245). DRAG positions are a token's centre in cells from the grid's offset and are never saved.
 */
export type MapMessage =
  | { type: 'MAP'; map: BattleMap }
  | { type: 'TOKEN'; token: MapToken; moveId?: string }
  | { type: 'TOKEN_REMOVED'; participantId: string; version?: number }
  | { type: 'DRAG'; participantId: string; x: number; y: number };

/** A bestiary monster's picture in one campaign, which every token of that monster there shows (D246); the DM's only. */
export type MonsterImage = Schemas['MonsterImageResponse'];

/** A map in the campaign's map library: a Battle Map's setup under a name, without tokens (D246); the DM's only. */
export type SavedMap = Schemas['SavedMapResponse'];

/** Saves a map's setup to the campaign's map library under a name unique there whatever its case (D246). */
export type SaveMapRequest = Schemas['SaveMapRequest'];
