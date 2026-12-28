package com.tabletophelper.campaign;

import java.util.UUID;

/**
 * What a player leaving a campaign does to their characters (D245). The character module implements it, so the
 * campaign module depends on nothing there (D151).
 */
public interface CampaignCharacters {

    /**
     * Takes every character the user has in the campaign out of it; the characters are kept, in no campaign. Each
     * character's row is locked first, so a command on it finishes before or waits.
     */
    void unlinkPlayer(UUID campaignId, UUID userId);
}
