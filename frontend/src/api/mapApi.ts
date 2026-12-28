import api from './axiosConfig';
import type {
  BattleMap, ImageAsset, MapSettings, MapToken, MonsterImage, SavedMap, SaveMapRequest,
} from '../types/map';

export interface PlaceTokenRequest {
  x: number;
  y: number;
  quarter?: number;
  /** Any ID the client chooses, echoed on the token's map message so it knows its own move came back. */
  moveId?: string;
}

/** An encounter's Battle Map (D246). */
export const mapApi = {
  /** The map as the user's view sees it, or null when the DM hasn't opened one (204). */
  async get(encounterId: string): Promise<BattleMap | null> {
    const response = await api.get<BattleMap | ''>(`/encounters/${encounterId}/map`);
    return response.status === 204 || !response.data ? null : response.data;
  },

  /** Opens the map or changes it; DM only. Tokens that no longer fit come off it. */
  open(encounterId: string, settings: MapSettings) {
    return api.put<BattleMap>(`/encounters/${encounterId}/map`, settings);
  },

  placeToken(encounterId: string, participantId: string, request: PlaceTokenRequest) {
    return api.put<MapToken>(`/encounters/${encounterId}/map/tokens/${participantId}`, request);
  },

  /** Takes a token off the map; DM only. */
  removeToken(encounterId: string, participantId: string) {
    return api.delete(`/encounters/${encounterId}/map/tokens/${participantId}`);
  },
};

/** Images uploaded for maps, kept once per content and served at their hash (D246). */
export const imageApi = {
  /** Uploads a PNG, JPEG or WebP of at most 15 MB; the server shrinks it to 4,096 px. DM only. */
  upload(file: File) {
    const form = new FormData();
    form.append('file', file);
    // multipart, not the instance's JSON default, which would turn the form into JSON
    return api.post<ImageAsset>('/images', form, { headers: { 'Content-Type': 'multipart/form-data' } });
  },

  /**
   * An image as a blob URL. Images need the user's token, which an <img> or canvas can't send, so they are fetched
   * signed in; the browser caches them privately for a year, since a hash's content never changes. The caller revokes
   * the URL when done with it.
   */
  async objectUrl(url: string): Promise<string> {
    // The server gives the image's whole path, /api included, and this client adds /api itself
    const response = await api.get<Blob>(url.replace(/^\/api/, ''), { responseType: 'blob' });
    return URL.createObjectURL(response.data);
  },
};

/**
 * The DM's pictures for bestiary monsters in a campaign, which every token of that monster there shows (D246). A
 * picture is a token image: cropped to a circle and shrunk to 256 px in the browser (map/tokenCrop.ts).
 */
export const monsterImageApi = {
  /** The bestiary monsters in the encounter, once each, with their pictures in its campaign. */
  forEncounter(encounterId: string) {
    return api.get<MonsterImage[]>(`/encounters/${encounterId}/map/monster-images`);
  },

  /** Sets or replaces the monster's picture in the campaign: a cropped WebP or PNG of at most 256 px. */
  set(campaignId: string, monsterId: string, image: Blob) {
    const form = new FormData();
    form.append('file', new File([image], image.type === 'image/png' ? 'token.png' : 'token.webp', { type: image.type }));
    // multipart, not the instance's JSON default, which would turn the form into JSON
    return api.put<MonsterImage>(`/campaigns/${campaignId}/monster-images/${monsterId}`, form,
      { headers: { 'Content-Type': 'multipart/form-data' } });
  },

  /** Removes the monster's picture, so its tokens show its creature type's icon again. */
  clear(campaignId: string, monsterId: string) {
    return api.delete(`/campaigns/${campaignId}/monster-images/${monsterId}`);
  },
};

/** A campaign's map library: Battle Map setups its DM saved by name (D246). */
export const mapLibraryApi = {
  list(campaignId: string) {
    return api.get<SavedMap[]>(`/campaigns/${campaignId}/map-library`);
  },

  save(campaignId: string, request: SaveMapRequest) {
    return api.post<SavedMap>(`/campaigns/${campaignId}/map-library`, request);
  },

  rename(campaignId: string, savedMapId: string, name: string) {
    return api.patch<SavedMap>(`/campaigns/${campaignId}/map-library/${savedMapId}`, { name });
  },

  remove(campaignId: string, savedMapId: string) {
    return api.delete(`/campaigns/${campaignId}/map-library/${savedMapId}`);
  },
};
