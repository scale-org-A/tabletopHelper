import { skipToken, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { mapLibraryApi, monsterImageApi } from '../api/mapApi';
import type { SavedMap, SaveMapRequest } from '../types/map';
import { queryKeys } from './keys';

/**
 * The bestiary monsters in the encounter, once each, with their pictures in its campaign (D246); the DM's only.
 * `monsterIds` are the monsters there now, so the list loads again when one joins or leaves; none fetches nothing.
 */
export function useMonsterImages(encounterId: string, monsterIds: string[]) {
  const monsters = [...new Set(monsterIds)].sort().join(',');
  return useQuery({
    queryKey: queryKeys.maps.monsterImagesFor(encounterId, monsters),
    queryFn: monsters ? async () => (await monsterImageApi.forEncounter(encounterId)).data : skipToken,
  });
}

/**
 * Sets or replaces a monster's picture in the campaign, or removes it with `image: null`; every token of that monster
 * there shows the change, which the map's own messages bring (D246).
 */
export function useChangeMonsterImage(encounterId: string, campaignId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ monsterId, image }: { monsterId: string; image: Blob | null }) => {
      if (image) await monsterImageApi.set(campaignId, monsterId, image);
      else await monsterImageApi.clear(campaignId, monsterId);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: queryKeys.maps.monsterImages(encounterId) }),
  });
}

/** The campaign's map library by name (D246); its DM's only. Nothing is fetched without a campaign. */
export function useMapLibrary(campaignId: string | undefined) {
  return useQuery({
    queryKey: queryKeys.maps.library(campaignId ?? ''),
    queryFn: campaignId ? async () => (await mapLibraryApi.list(campaignId)).data : skipToken,
  });
}

/** Saves, renames or deletes a map in the campaign's library, then loads the library again. */
export function useMapLibraryChange(campaignId: string) {
  const queryClient = useQueryClient();
  const settled = () => queryClient.invalidateQueries({ queryKey: queryKeys.maps.library(campaignId) });
  return {
    save: useMutation({
      mutationFn: async (request: SaveMapRequest): Promise<SavedMap> =>
        (await mapLibraryApi.save(campaignId, request)).data,
      onSettled: settled,
    }),
    rename: useMutation({
      mutationFn: async ({ id, name }: { id: string; name: string }): Promise<SavedMap> =>
        (await mapLibraryApi.rename(campaignId, id, name)).data,
      onSettled: settled,
    }),
    remove: useMutation({
      mutationFn: async (id: string) => { await mapLibraryApi.remove(campaignId, id); },
      onSettled: settled,
    }),
  };
}
