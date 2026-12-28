package com.tabletophelper.campaign;

import java.util.UUID;

/**
 * A player left the campaign or the DM removed them (D245). Published inside the transaction that deletes the
 * membership; {@link MemberSocketCloser} acts on it once that commits.
 */
public record CampaignMemberRemoved(UUID campaignId, UUID userId) {
}
