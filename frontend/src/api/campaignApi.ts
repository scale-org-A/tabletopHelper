import api from './axiosConfig';
import type { Campaign, CampaignCreateRequest, CampaignJoinRequest, CampaignSettingsRequest } from '../types/campaign';

export const campaignApi = {
  create(data: CampaignCreateRequest) {
    return api.post<Campaign>('/campaigns', data);
  },

  join(data: CampaignJoinRequest) {
    return api.post<Campaign>('/campaigns/join', data);
  },

  getAll() {
    return api.get<Campaign[]>('/campaigns');
  },

  getById(id: string) {
    return api.get<Campaign>(`/campaigns/${id}`);
  },

  updateSettings(id: string, data: CampaignSettingsRequest) {
    return api.patch<Campaign>(`/campaigns/${id}/settings`, data);
  },

  /** A player leaves; their characters leave the campaign too, and are kept (D245). */
  leave(id: string) {
    return api.post<void>(`/campaigns/${id}/leave`);
  },

  /** The DM removes a player; answers with the campaign without them (D245). */
  removeMember(id: string, userId: string) {
    return api.delete<Campaign>(`/campaigns/${id}/members/${userId}`);
  },

  /** The DM closes the campaign (D245). */
  close(id: string) {
    return api.post<Campaign>(`/campaigns/${id}/close`);
  },

  /** The DM reopens a closed campaign (D245). */
  reopen(id: string) {
    return api.post<Campaign>(`/campaigns/${id}/reopen`);
  },

  /** The DM deletes the campaign permanently, with its encounters (D245). */
  delete(id: string) {
    return api.delete<void>(`/campaigns/${id}`);
  },
};
